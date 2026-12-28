package dev.luma.probe;

import android.app.ActivityManager;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.MediaDrm;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.hardware.display.DisplayManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.UUID;

/** Facts about the model and firmware. Leaves out serials, Android ID, network names and addresses. */
final class DeviceReport {
    private static final UUID WIDEVINE = new UUID(0xEDEF8BA979D64ACEL, 0xA3C827DCD51D21EDL);

    private DeviceReport() { }

    static JSONObject create(Context context) {
        try {
            return build(context);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The band, speed and signal only. Never the network's name or address. */
    static JSONObject wifi(Context context) {
        WifiInfo info = context.getApplicationContext().getSystemService(WifiManager.class).getConnectionInfo();
        try {
            return new JSONObject().put("frequency_mhz", info.getFrequency())
                    .put("speed_mbps", info.getLinkSpeed()).put("signal_dbm", info.getRssi());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject build(Context context) throws JSONException {
        PackageManager packages = context.getPackageManager();
        JSONObject out = new JSONObject();
        out.put("maker", Build.MANUFACTURER).put("model", Build.MODEL).put("board", Build.BOARD);
        out.put("hardware", Build.HARDWARE).put("firmware", Build.DISPLAY).put("build_type", Build.TYPE);
        out.put("build_tags", Build.TAGS).put("security_patch", Build.VERSION.SECURITY_PATCH);
        out.put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT);
        out.put("abis", new JSONArray(java.util.Arrays.asList(Build.SUPPORTED_ABIS)));

        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ActivityManager activities = context.getSystemService(ActivityManager.class);
        activities.getMemoryInfo(memory);
        out.put("ram_total_mb", memory.totalMem >> 20).put("ram_available_mb", memory.availMem >> 20);
        out.put("low_ram_device", activities.isLowRamDevice());
        StatFs data = new StatFs(Environment.getDataDirectory().getPath());
        out.put("storage_total_mb", data.getTotalBytes() >> 20).put("storage_free_mb", data.getAvailableBytes() >> 20);

        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        Display display = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Display.Mode mode = display.getMode();
        out.put("app_area_px", metrics.widthPixels + "x" + metrics.heightPixels).put("density_dpi", metrics.densityDpi);
        out.put("display_mode", mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight() + "@" + mode.getRefreshRate());

        out.put("android_tv", packages.hasSystemFeature(PackageManager.FEATURE_LEANBACK));
        out.put("widevine", widevineLevel());
        out.put("developer_options", global(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED));
        out.put("usb_debugging", global(context, Settings.Global.ADB_ENABLED));
        out.put("wireless_debugging", global(context, "adb_wifi_enabled"));

        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo current = packages.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        out.put("home_now", current == null ? JSONObject.NULL : name(current));
        out.put("home_choices", names(packages.queryIntentActivities(home, 0)));
        // Tells a Home app that failed to register from one that the firmware filters out.
        ComponentName alias = new ComponentName(context.getPackageName(), "dev.luma.probe.HomeAlias");
        JSONObject homeTest = new JSONObject();
        homeTest.put("setting", packages.getComponentEnabledSetting(alias));
        homeTest.put("found_by_name", packages.resolveActivity(new Intent().setComponent(alias), 0) != null);
        homeTest.put("found_as_home_in_own_package", names(packages.queryIntentActivities(
                new Intent(home).setPackage(context.getPackageName()), 0)));
        RoleManager roles = context.getSystemService(RoleManager.class);
        homeTest.put("role_available", roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME));
        homeTest.put("role_held", roles != null && roles.isRoleHeld(RoleManager.ROLE_HOME));
        out.put("home_test", homeTest);
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        out.put("launchable_apps", names(packages.queryIntentActivities(launcher, 0)));
        Intent television = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        out.put("launchable_tv_apps", names(packages.queryIntentActivities(television, 0)));

        JSONObject versions = new JSONObject();
        for (String app : new String[] {"com.google.android.youtube", "com.google.android.youtube.tv",
                "com.google.android.gms", "com.android.vending", "com.google.android.tv.remote.service"}) {
            versions.put(app, version(packages, app));
        }
        out.put("key_packages", versions);
        out.put("wifi", wifi(context));
        out.put("media_access", MediaAccess.granted(context)).put("navigation_access", NavigationAccess.ready());
        out.put("overlay_access", Settings.canDrawOverlays(context));
        return out;
    }

    private static Object version(PackageManager packages, String app) {
        try {
            PackageInfo info = packages.getPackageInfo(app, 0);
            return info.versionName + (info.applicationInfo.enabled ? "" : " (disabled)");
        } catch (PackageManager.NameNotFoundException e) {
            return JSONObject.NULL;
        }
    }

    private static String widevineLevel() {
        try (MediaDrm drm = new MediaDrm(WIDEVINE)) {
            return drm.getPropertyString("securityLevel");
        } catch (Exception e) {
            // Vendor DRM modules fail in undocumented ways, and none of them should stop the report.
            return "unavailable: " + e.getClass().getSimpleName();
        }
    }

    private static Object global(Context context, String key) {
        try {
            String value = Settings.Global.getString(context.getContentResolver(), key);
            return value == null ? JSONObject.NULL : value;
        } catch (SecurityException e) {
            return "not readable by apps";
        }
    }

    private static String name(ResolveInfo info) {
        return new ComponentName(info.activityInfo.packageName, info.activityInfo.name).flattenToShortString();
    }

    private static JSONArray names(List<ResolveInfo> found) {
        JSONArray out = new JSONArray();
        for (ResolveInfo info : found) {
            out.put(name(info));
        }
        return out;
    }
}
