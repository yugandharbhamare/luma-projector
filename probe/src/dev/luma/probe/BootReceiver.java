package dev.luma.probe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        Journal.add(context, "system_event", "action", action,
                "media_access", MediaAccess.granted(context),
                "overlay_access", android.provider.Settings.canDrawOverlays(context));
        ReceiverService.restore(context, "system_event");
    }
}
