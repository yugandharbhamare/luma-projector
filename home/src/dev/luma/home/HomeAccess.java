package dev.luma.home;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

/**
 * Opens Luma when the projector's own Home appears, because this firmware does not let another app be the Home app.
 * Android reports windows of the stock Home only. The service cannot read what is on screen.
 * It also presses keys for a paired phone. Turning it off in Accessibility settings brings the stock Home back.
 */
public final class HomeAccess extends AccessibilityService {
    private static final long STARTUP_MS = 3 * 60_000;
    private static final long SETTLE_MS = 3000;
    /** When the owner went to the stock Home from Luma, or 0. The next return to it opens Luma. */
    static volatile long stockHomeAskedAt;
    private static volatile HomeAccess connected;
    /** When Luma opened the power menu, or 0 once it is known to be gone. */
    static volatile long powerMenuAt;

    /** Presses one remote key. Returns false when the switch is off or Android refuses. */
    static boolean press(String key) {
        HomeAccess service = connected;
        int action = action(key);
        boolean done = service != null && action != 0 && service.performGlobalAction(action);
        if (done && action == GLOBAL_ACTION_BACK) {
            powerMenuAt = 0; // Back closes it.
        }
        return done;
    }

    /** Android's own menu with Power off. Luma never sleeps or locks the projector: that froze it (0.18). */
    static boolean openPowerMenu() {
        HomeAccess service = connected;
        boolean opened = service != null && service.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
        if (opened) {
            powerMenuAt = SystemClock.elapsedRealtime();
        }
        return opened;
    }

    static boolean canPress() {
        return connected != null;
    }

    private static int action(String key) {
        if (key.equals("back")) {
            return GLOBAL_ACTION_BACK;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return 0;
        }
        switch (key) {
            case "up": return GLOBAL_ACTION_DPAD_UP;
            case "down": return GLOBAL_ACTION_DPAD_DOWN;
            case "left": return GLOBAL_ACTION_DPAD_LEFT;
            case "right": return GLOBAL_ACTION_DPAD_RIGHT;
            case "ok": return GLOBAL_ACTION_DPAD_CENTER;
            default: return 0;
        }
    }

    @Override
    protected void onServiceConnected() {
        connected = this;
        Receiver.startIfPaired(this);
        ComponentName home = stockHome(this);
        AccessibilityServiceInfo info = getServiceInfo();
        if (home == null || info == null) {
            return;
        }
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        info.packageNames = new String[] {home.getPackageName()};
        setServiceInfo(info);
        // At startup the stock Home is already showing by now, so its arrival was missed.
        // An update of Luma ends it, and leaves the stock Home in front.
        String version = getString(R.string.version);
        boolean updated = !version.equals(Apps.prefs(this).getString("ran_version", version));
        Apps.prefs(this).edit().putString("ran_version", version).apply();
        if (SystemClock.elapsedRealtime() < STARTUP_MS || updated) {
            openLuma();
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        ComponentName home = stockHome(this);
        if (home == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || !home.getPackageName().contentEquals(String.valueOf(event.getPackageName()))) {
            return;
        }
        if (stockHomeAskedAt != 0) {
            boolean mainScreen = home.getClassName().contentEquals(String.valueOf(event.getClassName()));
            if (!mainScreen || SystemClock.elapsedRealtime() - stockHomeAskedAt < SETTLE_MS) {
                return;
            }
        }
        openLuma();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        connected = null;
        return super.onUnbind(intent);
    }

    private void openLuma() {
        startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override
    public void onInterrupt() { }

    /** The projector's own Home app. Remembered, because during startup Android may name a placeholder. */
    static ComponentName stockHome(Context context) {
        String saved = Apps.prefs(context).getString("stock_home", null);
        if (saved != null) {
            return ComponentName.unflattenFromString(saved);
        }
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo found = context.getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        if (found == null) {
            return null;
        }
        ComponentName home = new ComponentName(found.activityInfo.packageName, found.activityInfo.name);
        if (SystemClock.elapsedRealtime() > STARTUP_MS) {
            Apps.prefs(context).edit().putString("stock_home", home.flattenToString()).apply();
        }
        return home;
    }

    static boolean openStockHome(Context context) {
        ComponentName home = stockHome(context);
        if (home == null) {
            return false;
        }
        stockHomeAskedAt = SystemClock.elapsedRealtime();
        context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(home)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return true;
    }
}
