package dev.luma.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.UUID;

import dev.luma.core.CommandRouter;
import dev.luma.core.Video;

/** One plain test screen. It is disposable and does not preview the Luma design. */
public final class MainActivity extends Activity {
    private static final long HEAD_START_MS = 20_000;
    private static final int HOME_ROLE_REQUEST = 1;
    private static final String[] NAVIGATION_TEST = {"down", "right", "up", "left", "ok", "back", "home"};

    /** Outlives the activity so a timed test still runs after switching to another app. */
    private static final Handler timer = new Handler(Looper.getMainLooper());

    private final Handler refresher = new Handler(Looper.getMainLooper());
    private Projector projector;
    private LinearLayout buttons;
    private TextView status;
    private TextView journal;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        projector = Projector.get(this);
        setContentView(createLayout());
        Journal.add(this, "screen_created", "opened_as_home", openedAsHome(getIntent()));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Journal.add(this, "screen_reopened", "opened_as_home", openedAsHome(intent));
    }

    private static boolean openedAsHome(Intent intent) {
        return intent != null && intent.hasCategory(Intent.CATEGORY_HOME);
    }

    @Override
    protected void onResume() {
        super.onResume();
        projector.foreground = true;
        Journal.add(this, "screen_visible");
        NavigationAccess.stockHomeAskedAt = 0;
        if (NavigationAccess.stockHomeSeenAt != 0) {
            Journal.add(this, "home_cover_time",
                    "ms", SystemClock.elapsedRealtime() - NavigationAccess.stockHomeSeenAt);
            NavigationAccess.stockHomeSeenAt = 0;
        }
        refresh();
    }

    @Override
    protected void onPause() {
        projector.foreground = false;
        refresher.removeCallbacksAndMessages(null);
        Journal.add(this, "screen_hidden");
        super.onPause();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            Journal.add(this, "key", "name", KeyEvent.keyCodeToString(event.getKeyCode()));
        }
        return super.dispatchKeyEvent(event);
    }

    private View createLayout() {
        int margin = px(54);
        LinearLayout root = new LinearLayout(this);
        root.setPadding(px(96), margin, px(96), margin);

        buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.VERTICAL);
        ScrollView left = new ScrollView(this);
        left.addView(buttons);
        root.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 5));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(px(48), 0, 0, 0);
        status = text(30, Color.WHITE);
        journal = text(28, 0xFFB8C4D0);
        journal.setGravity(Gravity.BOTTOM);
        right.addView(status);
        right.addView(journal, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(right, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 7));

        button("1  Record device report", v -> Journal.add(this, "device_report", "report", DeviceReport.create(this)));
        button("2  Set video ID", v -> askForVideo());
        button("3  Open video now", v -> run("play_video", args("saved_id", Projector.VIDEO_ID)));
        button("4  Open video in 20 s (switch apps)", v -> later("play_video", args("saved_id", Projector.VIDEO_ID)));
        button("5  Receiver on or off", v -> toggleReceiver());
        button("6  Allow playback status", v -> open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false));
        button("7  Read playback in 20 s", v -> later("get_status", new JSONObject()));
        button("8  Pause in 20 s, resume 5 s later", v -> pauseAndResumeLater());
        button("9  Jump to 1:00 in 20 s", v -> later("media_control", seekArgs()));
        button("10  Allow arrow keys", v -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS, false));
        button("11  Send test keys in 20 s", v -> navigateLater());
        button("12  Allow opening over other apps", v -> open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true));
        button("13  Home test on or off", v -> toggleHome());
        button("14  Choose Home app", v -> open(Settings.ACTION_HOME_SETTINGS, false));
        button("15  App info", v -> open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true));
        button("16  Android Settings", v -> open(Settings.ACTION_SETTINGS, false));
        button("17  About (Build number)", v -> open(Settings.ACTION_DEVICE_INFO_SETTINGS, false));
        button("18  Developer options", v -> open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, false));
        button("19  Uninstall this probe", v -> open(Intent.ACTION_DELETE, true));
        button("20  Wi-Fi IP settings", v -> open(Settings.ACTION_WIFI_IP_SETTINGS, false));
        button("21  Low-delay Wi-Fi on or off", v -> ReceiverService.toggleFastWifi(this));
        button("22  Ask to be the Home app", v -> askToBeHome());
        button("23  Open Luma over Home, on or off",
                v -> NavigationAccess.setCoversHome(this, !NavigationAccess.coversHome(this)));
        button("24  Go to the projector's own Home", v -> openStockHome());
        buttons.getChildAt(0).requestFocus();
        return root;
    }

    private void refresh() {
        Video video = projector.video();
        String receiver = "off";
        if (ReceiverService.running) {
            receiver = "on, " + address() + ":" + TestServer.PORT + ", code " + TestServer.code(this)
                    + "\nName: " + ReceiverService.nameStatus
                    + "    Low-delay Wi-Fi: " + (ReceiverService.fastWifi ? "on" : "off")
                    + "\nWi-Fi: " + wifi();
        }
        status.setText("Video: " + (video.playable() ? video.youtubeId : "not set")
                + "\nReceiver: " + receiver
                + "\nPlayback status: " + allowed(MediaAccess.granted(this))
                + "    Arrow keys: " + allowed(NavigationAccess.ready())
                + "\nOver other apps: " + allowed(Settings.canDrawOverlays(this))
                + "    Home test: " + (homeEnabled() ? "on" : "off")
                + "    Over Home: " + (NavigationAccess.coversHome(this) ? "on" : "off") + "\n");
        journal.setText(Journal.recent());
        refresher.postDelayed(this::refresh, 1000);
    }

    private static String allowed(boolean value) {
        return value ? "allowed" : "not allowed";
    }

    private void run(String command, JSONObject args) {
        send(projector, getApplicationContext(), command, args);
    }

    private static void send(Projector projector, android.content.Context context, String command, JSONObject args) {
        try {
            JSONObject request = new JSONObject()
                    .put("request_id", UUID.randomUUID().toString())
                    .put("command", command)
                    .put("args", args)
                    .put("expires_at", System.currentTimeMillis() + 5000);
            JSONObject reply = projector.router.handle(CommandRouter.Route.LOCAL, request.toString());
            Journal.add(context, "test_reply", "command", command, "reply", reply);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void later(String command, JSONObject args) {
        later(HEAD_START_MS, command, args);
        Journal.add(this, "scheduled", "command", command, "in_ms", HEAD_START_MS);
    }

    private void later(long delayMs, String command, JSONObject args) {
        Projector target = projector;
        android.content.Context context = getApplicationContext();
        timer.postDelayed(() -> send(target, context, command, args), delayMs);
    }

    private void pauseAndResumeLater() {
        later("media_control", args("action", "pause"));
        later(HEAD_START_MS + 2000, "get_status", new JSONObject());
        later(HEAD_START_MS + 5000, "media_control", args("action", "resume"));
        later(HEAD_START_MS + 7000, "get_status", new JSONObject());
    }

    private void navigateLater() {
        for (int i = 0; i < NAVIGATION_TEST.length; i++) {
            later(HEAD_START_MS + i * 3000L, "navigate", args("action", NAVIGATION_TEST[i]));
        }
        Journal.add(this, "scheduled", "command", "navigate", "in_ms", HEAD_START_MS);
    }

    private void toggleReceiver() {
        if (ReceiverService.running) {
            ReceiverService.stop(this);
        } else {
            ReceiverService.start(this);
        }
    }

    private void toggleHome() {
        boolean enable = !homeEnabled();
        getPackageManager().setComponentEnabledSetting(homeAlias(),
                enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        Journal.add(this, "home_test", "on", enable);
    }

    private void openStockHome() {
        NavigationAccess.stockHomeAskedAt = SystemClock.elapsedRealtime();
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Android's own question. It lists every app that Android accepts as Home. */
    private void askToBeHome() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles == null || !roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
            Journal.add(this, "home_role", "result", "not available");
            return;
        }
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), HOME_ROLE_REQUEST);
        Journal.add(this, "home_role", "result", "asked");
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == HOME_ROLE_REQUEST) {
            Journal.add(this, "home_role", "result", result == RESULT_OK ? "granted" : "not granted");
        }
    }

    private boolean homeEnabled() {
        return getPackageManager().getComponentEnabledSetting(homeAlias())
                == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    private ComponentName homeAlias() {
        return new ComponentName(getPackageName(), "dev.luma.probe.HomeAlias");
    }

    private void open(String settings, boolean forThisApp) {
        Intent intent = new Intent(settings);
        if (forThisApp) {
            intent.setData(Uri.fromParts("package", getPackageName(), null));
        }
        try {
            startActivity(intent);
            Journal.add(this, "settings_opened", "screen", settings);
        } catch (ActivityNotFoundException | SecurityException e) {
            // Vendors remove some screens and lock others. Both are findings, not crashes.
            Journal.add(this, "settings_missing", "screen", settings, "error", e.getClass().getSimpleName());
            Toast.makeText(this, "This projector doesn't offer that screen", Toast.LENGTH_LONG).show();
        }
    }

    private void askForVideo() {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHint("The 11 characters after v= in the video link");
        new AlertDialog.Builder(this)
                .setTitle("Video ID")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialog, which) -> {
                    String id = input.getText().toString().trim();
                    if (Video.isYouTubeId(id)) {
                        projector.setYouTubeId(id);
                        Journal.add(this, "video_set", "youtube_id", id);
                    } else {
                        Journal.add(this, "video_rejected", "length", id.length());
                    }
                })
                .show();
    }

    private static JSONObject args(String key, String value) {
        try {
            return new JSONObject().put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject seekArgs() {
        try {
            return args("action", "seek").put("position_ms", 60_000);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private String wifi() {
        JSONObject wifi = DeviceReport.wifi(this);
        return wifi.optInt("frequency_mhz") + " MHz, " + wifi.optInt("speed_mbps") + " Mbps, "
                + wifi.optInt("signal_dbm") + " dBm";
    }

    private static String address() {
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            return "address unknown";
        }
        return "no network";
    }

    private void button(String label, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(30));
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setPadding(px(28), px(18), px(28), px(18));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, box(0xFF24476F, 0xFFF2B872));
        background.addState(new int[0], box(0xFF18212C, 0xFF18212C));
        button.setBackground(background);
        button.setOnClickListener(action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = px(12);
        buttons.addView(button, params);
    }

    private GradientDrawable box(int fill, int outline) {
        GradientDrawable box = new GradientDrawable();
        box.setColor(fill);
        box.setCornerRadius(px(12));
        box.setStroke(px(4), outline);
        return box;
    }

    private TextView text(int size, int color) {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        view.setTextColor(color);
        return view;
    }

    /** Sizes are given for a 1080-pixel-high screen, whatever density the firmware reports. */
    private int px(int at1080) {
        return Math.round(at1080 * getResources().getDisplayMetrics().heightPixels / 1080f);
    }
}
