package io.github.zxcv10336.wxarchive;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

public class NotificationAccess {

    public static boolean isGranted(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            if (flat == null || flat.isEmpty()) return false;
            String pkg = c.getPackageName();
            for (String part : flat.split(":")) {
                if (part.contains(pkg)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void openSettings(Context c) {
        try {
            c.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            try {
                c.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
        }
    }
}
