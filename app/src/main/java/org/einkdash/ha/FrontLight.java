package org.einkdash.ha;

import android.app.Activity;
import android.content.ContentResolver;
import android.provider.Settings;
import android.view.WindowManager;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/**
 * Switches the front light between "low" and "off".
 *
 * E-ink tablets don't share one standard front-light API, so this uses every route an app
 * without root has, from most to least common:
 *  1. Android's system brightness (Settings.System.SCREEN_BRIGHTNESS, needs WRITE_SETTINGS);
 *     e-ink firmwares (Onyx included) drive the front light from it, and it persists after the app closes.
 *  2. This window's brightness, which takes effect immediately while the app is in front.
 *  3. The light's driver file in /sys, but only where the firmware lets apps write it.
 * Whether 0 means fully off depends on the firmware: stock Android keeps a minimum glow.
 */
final class FrontLight {
    private static final String[] SYS_DIRS = {"/sys/class/backlight", "/sys/class/leds"};

    private FrontLight() {}

    /** True if the light currently looks off (system brightness 0). */
    static boolean isOff(Activity a) {
        try {
            return Settings.System.getInt(a.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) == 0;
        } catch (Settings.SettingNotFoundException e) {
            return false;
        }
    }

    /** Low level as 1..255 from a percentage (0 = the lowest non-zero step). */
    /** Percent to 1..255. Not raised to Android's slider minimum, so levels below it can be tried. */
    static int lowValue(int percent) {
        return Math.max(1, Math.min(255, Math.round(percent * 255 / 100f)));
    }

    /**
     * Turns the light off, or on at the low level. Returns null when the system setting was changed,
     * or a short explanation when only this app's window could be changed.
     */
    static String set(Activity a, boolean off, int lowPercent) {
        int value = off ? 0 : lowValue(lowPercent);
        // Window first, setting second: changing the window's brightness can make newer Android
        // versions re-save the old level, which would undo a setting written just before.
        boolean canWrite = canWriteSystem(a);
        WindowManager.LayoutParams lp = a.getWindow().getAttributes();
        if (off) {
            lp.screenBrightness = 0f;
        } else if (canWrite) {
            // Follow the system level set below. (A window value like 1/255 would be rounded DOWN to 0
            // by Android 4.2's window manager, keeping the light off while the app is open.)
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        } else {
            // System setting not writable: the window is all we have. Round up so it can't become 0.
            lp.screenBrightness = Math.min(1f, (value + 1) / 255f);
        }
        a.getWindow().setAttributes(lp);
        boolean system = writeSystem(a, value);
        boolean sysfs = writeSysfs(value);
        if (system || sysfs) return null;
        return "This tablet doesn't let apps change the front light; it only changes while this app is open.";
    }

    /** The value set() writes for this state. */
    static int target(boolean off, int lowPercent) { return off ? 0 : lowValue(lowPercent); }

    /** Current system brightness, or -1. */
    static int systemValue(Activity a) {
        try {
            return Settings.System.getInt(a.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
        } catch (Settings.SettingNotFoundException e) {
            return -1;
        }
    }

    static boolean writeSystem(Activity a, int value) {
        try {
            ContentResolver cr = a.getContentResolver();
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            return Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value);
        } catch (SecurityException e) {
            return false; // no WRITE_SETTINGS on this device
        }
    }

    private static boolean canWriteSystem(Activity a) {
        return a.checkCallingOrSelfPermission(android.Manifest.permission.WRITE_SETTINGS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Lets the window follow the system brightness again (e.g. after the user changes it elsewhere). */
    static void followSystem(Activity a) {
        WindowManager.LayoutParams lp = a.getWindow().getAttributes();
        if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            a.getWindow().setAttributes(lp);
        }
    }

    /** Writes the value to any writable backlight/front-light brightness file. */
    private static boolean writeSysfs(int value) {
        boolean any = false;
        for (String dir : SYS_DIRS) {
            File[] lights = new File(dir).listFiles();
            if (lights == null) continue;
            for (File light : lights) {
                String n = light.getName().toLowerCase(java.util.Locale.US);
                if (!(n.contains("backlight") || n.contains("light") || n.contains("bl") || n.contains("frontlight"))) continue;
                File f = new File(light, "brightness");
                if (!f.canWrite()) continue;
                try {
                    FileWriter w = new FileWriter(f);
                    try {
                        w.write(String.valueOf(value));
                    } finally {
                        w.close();
                    }
                    any = true;
                } catch (IOException ignored) {
                    // Not allowed after all.
                }
            }
        }
        return any;
    }
}
