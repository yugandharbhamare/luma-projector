package dev.luma.probe;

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
 * Sends arrows, OK, Back and Home. It cannot read window content. It hears nothing, unless the owner turns on
 * button 23: then Android tells it when the stock Home comes to the front, and nothing about any other app.
 */
public final class NavigationAccess extends AccessibilityService {
    private static final long STARTUP_MS = 3 * 60_000;
    private static volatile NavigationAccess connected;
    private static final long SETTLE_MS = 3000;
    /** When the owner asked for the stock Home with button 24, or 0. The next return to it opens Luma. */
    static volatile long stockHomeAskedAt;
    static volatile long stockHomeSeenAt;

    static boolean ready() {
        return connected != null;
    }

    static boolean send(String action) {
        NavigationAccess service = connected;
        int code = code(action);
        return service != null && code != 0 && service.performGlobalAction(code);
    }

    private static int code(String action) {
        switch (action) {
            case "back": return GLOBAL_ACTION_BACK;
            case "home": return GLOBAL_ACTION_HOME;
            default: break;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return 0;
        }
        switch (action) {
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
        Journal.add(this, "navigation_access_connected");
        // Android connects this about 40 s after startup, well before it announces BOOT_COMPLETED.
        ReceiverService.restore(this, "navigation_access");
        listenForHome();
        // At startup the stock Home is already showing by now, so its arrival was missed.
        if (coversHome(this) && SystemClock.elapsedRealtime() < STARTUP_MS) {
            openOverHome("startup");
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        connected = null;
        Journal.add(this, "navigation_access_disconnected");
        return super.onUnbind(intent);
    }

    static boolean coversHome(Context context) {
        return Projector.get(context).prefs().getBoolean("cover_home", false);
    }

    static void setCoversHome(Context context, boolean on) {
        // Remembered now, because just after startup Android may name a placeholder as the Home app.
        ComponentName home = findStockHome(context);
        Projector.get(context).prefs().edit().putBoolean("cover_home", on)
                .putString("stock_home", home == null ? null : home.flattenToString()).apply();
        stockHomeAskedAt = 0;
        Journal.add(context, "cover_home", "on", on, "ready", connected != null);
        if (connected != null) {
            connected.listenForHome();
        }
    }

    private static ComponentName stockHome(Context context) {
        String saved = Projector.get(context).prefs().getString("stock_home", null);
        return saved == null ? findStockHome(context) : ComponentName.unflattenFromString(saved);
    }

    private static ComponentName findStockHome(Context context) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo found = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        return found == null ? null : new ComponentName(found.activityInfo.packageName, found.activityInfo.name);
    }

    private void listenForHome() {
        AccessibilityServiceInfo info = getServiceInfo();
        ComponentName home = stockHome(this);
        if (info == null || home == null) {
            return;
        }
        if (coversHome(this) && SystemClock.elapsedRealtime() > STARTUP_MS) {
            // An update from a version that did not remember the stock Home. Android names the real one by now.
            Projector.get(this).prefs().edit().putString("stock_home", home.flattenToString()).apply();
        }
        info.eventTypes = coversHome(this) ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED : 0;
        info.packageNames = new String[] {home.getPackageName()};
        setServiceInfo(info);
        Journal.add(this, "home_listening", "on", info.eventTypes != 0, "home", home.flattenToShortString(),
                "android_says", String.valueOf(findStockHome(this)));
    }

    private void openOverHome(String reason) {
        stockHomeSeenAt = SystemClock.elapsedRealtime();
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Journal.add(this, "home_covered", "reason", reason);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        ComponentName home = stockHome(this);
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || !coversHome(this)
                || home == null || !home.getPackageName().contentEquals(String.valueOf(event.getPackageName()))) {
            return;
        }
        if (stockHomeAskedAt != 0) {
            boolean mainScreen = home.getClassName().contentEquals(String.valueOf(event.getClassName()));
            boolean justOpened = SystemClock.elapsedRealtime() - stockHomeAskedAt < SETTLE_MS;
            if (justOpened || !mainScreen) {
                Journal.add(this, "home_left_alone", "just_opened", justOpened, "window", event.getClassName());
                return;
            }
        }
        openOverHome("stock_home_shown");
    }

    @Override
    public void onInterrupt() { }
}
