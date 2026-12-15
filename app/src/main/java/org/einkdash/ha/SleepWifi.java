package org.einkdash.ha;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.provider.Settings;

/**
 * Keeps Wi-Fi up while the tablet sleeps. Held for as long as the dashboard runs, not only while
 * the screen is off: the Fidibook's firmware switches Wi-Fi off (and unloads its driver) whenever
 * the screen is off and no app holds a Wi-Fi lock, despite "Keep Wi-Fi on during sleep: Always".
 * Releasing the lock when the screen came on made it do exactly that on every wake-up, and
 * Wi-Fi then took 5 to 25 s to come back. While the screen is on the lock has no effect.
 */
final class SleepWifi {
    private static WifiManager.WifiLock lock;

    private SleepWifi() {}

    /** Asks Android not to turn Wi-Fi off while the screen is off. */
    static synchronized void hold(Context c) {
        try {
            if (lock == null) {
                WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm == null) return;
                lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, "einkha:sleep-picture");
                lock.setReferenceCounted(false);
            }
            if (!lock.isHeld()) lock.acquire();
        } catch (RuntimeException e) {
            // No Wi-Fi on this device, or not allowed: the update then uses the last values.
        }
    }

    static synchronized void release() {
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (RuntimeException ignored) {}
    }

    static boolean connected(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }

    /**
     * Waits (on a background thread) until there's a connection, at most maxMs. Wi-Fi often needs a
     * few seconds after the processor wakes; if it's still down after a while, ask it to reconnect.
     */
    static boolean await(Context c, long maxMs) {
        long end = System.currentTimeMillis() + maxMs;
        boolean nudged = false;
        while (!connected(c)) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return false;
            if (!nudged && left < maxMs - 5000) {
                nudged = true;
                try {
                    WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (wm != null && wm.isWifiEnabled()) wm.reconnect();
                } catch (RuntimeException ignored) {}
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return connected(c);
            }
        }
        return true;
    }

    /** True if Android is set to turn Wi-Fi off during sleep (Wi-Fi › Advanced › Keep Wi-Fi on during sleep). */
    static boolean turnsOffInSleep(Context c) {
        int policy = Settings.Global.getInt(c.getContentResolver(), Settings.Global.WIFI_SLEEP_POLICY,
                Settings.Global.WIFI_SLEEP_POLICY_NEVER);
        return policy != Settings.Global.WIFI_SLEEP_POLICY_NEVER;
    }
}
