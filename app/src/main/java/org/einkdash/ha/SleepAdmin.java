package org.einkdash.ha;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;

/**
 * Device admin with one policy, "turn the screen off" (force-lock). Apps can't otherwise put the
 * tablet back to sleep after waking it for the once-a-minute sleep picture redraw.
 */
public class SleepAdmin extends DeviceAdminReceiver {
    static ComponentName component(Context c) {
        return new ComponentName(c, SleepAdmin.class);
    }

    static boolean isActive(Context c) {
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isAdminActive(component(c));
    }

    /** Turns the screen off now. False if not allowed. */
    static boolean sleepNow(Context c) {
        if (!isActive(c)) return false;
        try {
            ((DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE)).lockNow();
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    /** Gives the permission back (so the app can be uninstalled normally again). */
    static void remove(Context c) {
        if (!isActive(c)) return;
        ((DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE)).removeActiveAdmin(component(c));
    }
}
