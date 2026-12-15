package org.einkdash.ha;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/**
 * While the screen is off, wakes the CPU once a minute so the dashboard can refresh the sleep
 * picture. With "Update every minute while asleep" the screen is then also woken for a moment
 * (SleepWake) so the firmware draws the new picture.
 */
public class SleepAlarm extends BroadcastReceiver {
    private static final long MINUTE = 60000;
    /**
     * Wake this long before each update's minute: values are fetched first, then drawn as the minute
     * starts. Follows how long fetching actually takes (noteFetch), plus a margin, within 2.5-10 s:
     * every second awake here is battery.
     */
    static final long LEAD_MAX_MS = 10000, LEAD_MIN_MS = 2500;
    private static volatile long leadMs = LEAD_MAX_MS;
    private static double fetchAvgMs = -1;

    /** How long the last wake-up took to get the values (Wi-Fi included). */
    static synchronized void noteFetch(long ms) {
        fetchAvgMs = fetchAvgMs < 0 ? ms : fetchAvgMs * 0.7 + ms * 0.3;
        // The margin covers a slower fetch; a much slower one just draws a little late.
        leadMs = Math.max(LEAD_MIN_MS, Math.min(LEAD_MAX_MS, Math.round(Math.max(fetchAvgMs, ms * 0.8)) + 1500));
    }
    private static PowerManager.WakeLock wakeLock;

    private static long scheduled; // the minute (start time) the pending alarm is for; 0 = none
    private static long current;   // the minute the alarm that just fired was for

    static synchronized void start(Context c) {
        SleepWifi.hold(c); // without it, many tablets drop Wi-Fi as soon as the screen is off
        long now = System.currentTimeMillis();
        long step = new Prefs(c).sleepEveryMinutes() * MINUTE; // Settings › Tablet › update every
        long minute = nextSlot(now, step);
        if (minute <= scheduled) minute = nextSlot(scheduled, step); // each update once
        scheduled = minute;
        long at = Math.max(now + 300, minute - leadMs);     // just after the screen went off: as soon as possible
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = intent(c);
        if (android.os.Build.VERSION.SDK_INT >= 19) {
            // Android 4.4+ batches plain alarms by up to a minute; ask for the exact time (by name,
            // since this app is built against Android 4.2).
            try {
                AlarmManager.class.getMethod("setExact", int.class, long.class, PendingIntent.class)
                        .invoke(am, AlarmManager.RTC_WAKEUP, at, pi);
                return;
            } catch (Exception ignored) {}
        }
        am.set(AlarmManager.RTC_WAKEUP, at, pi); // exact on Android 4.2
    }

    /** The start of the next update after t (wall clock): the next whole multiple of step. */
    static long nextSlot(long t, long step) {
        return (t / step + 1) * step;
    }

    /**
     * When to draw the picture for the alarm that just fired: as its minute starts, so the clock is
     * right for the whole minute. Right away if that minute already began (a late wake-up).
     */
    static synchronized long drawTime(long now) {
        return current > now ? current + 300 : now;
    }

    static void stop(Context c) {
        synchronized (SleepAlarm.class) {
            scheduled = 0;
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(intent(c));
        release();
        // The Wi-Fi lock stays held: the dashboard holds it for as long as the app runs (see SleepWifi).
    }

    private static PendingIntent intent(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, SleepAlarm.class), PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        if (pm.isScreenOn()) return; // awake again: the dashboard keeps the picture fresh itself
        DashboardActivity act = DashboardActivity.current();
        if (act == null) return;     // app closed: stop until the dashboard opens again
        synchronized (SleepAlarm.class) {
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "einkha:sleep-picture");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(60000); // enough to fetch, wait for the minute, draw and save; released when done
        }
        synchronized (SleepAlarm.class) {
            current = scheduled; // the minute this wake-up is for (sleepTick draws when it starts)
        }
        start(c); // next minute
        act.sleepTick();
    }

    /** Called when the refresh is done. */
    static synchronized void release() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }
}
