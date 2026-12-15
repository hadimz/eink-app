package org.einkdash.ha;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.WindowManager;

/**
 * Boyue firmware only draws the sleep picture when the tablet goes to sleep, so a new picture
 * written while asleep stays unseen. This wakes the tablet for a moment, with the front light
 * off, and puts it straight back to sleep, so the firmware draws the new picture.
 */
final class SleepWake {
    private static final long SETTLE_MS = 400;   // let the "light off" setting reach the power manager
    private static final long AWAKE_MS = 1500;   // awake at least this long, for Boyue's service to run
    private static final long QUIET_MS = 700;    // ...and until its rewrite was undone this long ago
    private static final long MAX_AWAKE_MS = 6000;
    private static final long RESTORE_MS = 800;  // put the light level back once the screen is off

    private static volatile boolean active;
    private static PowerManager.WakeLock screenLock;

    private SleepWake() {}

    /** True while a wake-up of ours is under way (screen on/off events are then ours). */
    static boolean active() { return active; }

    /** Only when the dashboard is the sleep picture, this option is on, and the screen can be turned off again. */
    static boolean wanted(Context c, Prefs p) {
        return p.sleepPicture() && p.sleepWake() && SleepPicture.supported() && SleepAdmin.isActive(c);
    }

    /** Wake, sleep again, then run done. UI thread. lightOff: the user's own light state, restored afterwards. */
    static void cycle(final Activity a, final boolean lightOff, final Runnable done) {
        final PowerManager pm = (PowerManager) a.getSystemService(Context.POWER_SERVICE);
        if (active || pm.isScreenOn()) {
            done.run();
            return;
        }
        active = true;
        final Handler h = new Handler(Looper.getMainLooper());
        // Light off for the wake-up: this window (it is the one in front) and the system level.
        final int saved = FrontLight.systemValue(a);
        darkWindow(a, true);
        if (saved > 0) FrontLight.writeSystem(a, 0);

        final Runnable finish = new Runnable() {
            public void run() {
                if (saved > 0) FrontLight.writeSystem(a, saved);
                restoreWindow(a, lightOff);
                active = false;
                done.run();
            }
        };
        final long[] wokeAt = {0};
        final Runnable sleepAgain = new Runnable() {
            public void run() {
                // Boyue's service rewrites the picture when the screen turns on. Sleep only once that's
                // over and ours is back in place, so the firmware never shows theirs or a half-written one.
                new Thread(new Runnable() {
                    public void run() {
                        while (true) {
                            long now = System.currentTimeMillis();
                            boolean quiet = now - SleepPicture.lastForeignWrite() > QUIET_MS;
                            if (quiet && SleepPicture.ensure()) break;
                            if (now - wokeAt[0] > MAX_AWAKE_MS) {
                                SleepPicture.ensure();
                                break;
                            }
                            try {
                                Thread.sleep(200);
                            } catch (InterruptedException e) {
                                break;
                            }
                        }
                        h.post(new Runnable() {
                            public void run() {
                                SleepAdmin.sleepNow(a);
                                releaseScreen();
                                h.postDelayed(finish, RESTORE_MS);
                            }
                        });
                    }
                }).start();
            }
        };
        h.postDelayed(new Runnable() {
            public void run() {
                if (pm.isScreenOn()) { // the user woke it meanwhile: leave it awake
                    finish.run();
                    return;
                }
                synchronized (SleepWake.class) {
                    screenLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP, "einkha:redraw");
                    screenLock.setReferenceCounted(false);
                    screenLock.acquire(MAX_AWAKE_MS + 3000); // safety timeout
                }
                wokeAt[0] = System.currentTimeMillis();
                h.postDelayed(sleepAgain, AWAKE_MS);
            }
        }, SETTLE_MS);
    }

    private static synchronized void releaseScreen() {
        if (screenLock != null && screenLock.isHeld()) screenLock.release();
        screenLock = null;
    }

    /** Light off for this window, shown above any lock screen so its brightness is the one used. */
    private static void darkWindow(Activity a, boolean dark) {
        if (dark) {
            a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
            WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            lp.screenBrightness = 0f;
            a.getWindow().setAttributes(lp);
        } else {
            FrontLight.followSystem(a);
        }
    }

    private static void restoreWindow(Activity a, boolean lightOff) {
        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        darkWindow(a, lightOff);
    }
}
