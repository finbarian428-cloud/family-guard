package com.familyguard.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Periodic alarm target: revives the guard service if it was killed. */
public class WatchdogReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null
                && "com.familyguard.app.TERMINAL_TICK".equals(
                        intent.getAction())) {
            GuardService.onTerminalAlarm(context);
            return;
        }
        if (Config.isConfigured(context) && Config.serviceEnabled(context)
                && GuardService.instance == null) {
            try {
                GuardService.start(context);
            } catch (Exception ignored) {}
        }
    }
}
