package com.familyguard.app;

import android.app.admin.DeviceAdminReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * Device Admin exists only to block casual uninstall of the controlled end.
 * It can be deactivated from inside the app after password-unlocked
 * maintenance mode; the system settings path is guarded by the
 * accessibility tamper check.
 */
public class GuardDeviceAdminReceiver extends DeviceAdminReceiver {
    static ComponentName component(Context ctx) {
        return new ComponentName(ctx, GuardDeviceAdminReceiver.class);
    }

    @Override
    public void onEnabled(Context context, Intent intent) {
        Toast.makeText(context, "设备管理员已开启，学伴守护不能被直接卸载",
                Toast.LENGTH_LONG).show();
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Toast.makeText(context, "设备管理员已停用，学伴守护现在可以被卸载",
                Toast.LENGTH_LONG).show();
        // Tell the parent phone right away: uninstall protection is gone.
        try {
            GuardService.publishTamperAlert(context,
                    "设备管理员已被停用，学伴守护现在可以被卸载");
        } catch (Exception ignored) {}
    }

    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        return "停用后学伴守护就可以被卸载。确定要停用吗？";
    }
}
