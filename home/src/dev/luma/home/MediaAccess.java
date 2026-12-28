package dev.luma.home;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;

/** Android ties media session access to a notification listener. This one ignores every notification. */
public final class MediaAccess extends NotificationListenerService {
    static boolean granted(Context context) {
        return context.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(context, MediaAccess.class));
    }
}
