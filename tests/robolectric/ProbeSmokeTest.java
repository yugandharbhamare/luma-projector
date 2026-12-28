package dev.luma.probe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowToast;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import dev.luma.core.Video;

/** Android 13 framework code on a desktop JVM. This is simulated and says nothing about the projector. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w960dp-h540dp-land-xhdpi")
public class ProbeSmokeTest {
    private final Application app = RuntimeEnvironment.getApplication();

    /** Statics outlive each test's Application, so the singleton is rebuilt for every test. */
    @Before
    public void forgetProjector() throws Exception {
        java.lang.reflect.Field instance = Projector.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void screenRenders() throws Exception {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        View root = activity.getWindow().getDecorView();
        Bitmap image = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(image));
        try (OutputStream out = new FileOutputStream("build/robolectric/screen.png")) {
            image.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        assertEquals(1920, image.getWidth());
    }

    @Test
    public void screenOpensWithFirstButtonFocused() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        List<Button> buttons = buttons(activity.getWindow().getDecorView());
        assertEquals(24, buttons.size());
        assertTrue(buttons.get(0).isFocused());
        assertTrue("text is at least 28 px at 1080p", buttons.get(0).getTextSize() >= 28);
    }

    @Test
    public void everyButtonRunsWithoutPermissions() {
        for (int i = 0; i < 24; i++) {
            if (i == 4) {
                continue; // The receiver has its own test.
            }
            ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
            buttons(controller.get().getWindow().getDecorView()).get(i).performClick();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(50));
            controller.pause().stop().destroy();
        }
        assertFalse(Journal.recent().isEmpty());
    }

    @Test
    public void hiddenSettingsAreOpenedByTheirStandardNames() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        String[] expected = {Settings.ACTION_SETTINGS, Settings.ACTION_DEVICE_INFO_SETTINGS,
                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Intent.ACTION_DELETE};
        for (int i = 0; i < expected.length; i++) {
            shadowOf(app).clearNextStartedActivities();
            buttons(activity.getWindow().getDecorView()).get(15 + i).performClick();
            assertEquals(expected[i], shadowOf(app).getNextStartedActivity().getAction());
        }
    }

    @Test
    public void missingSettingsScreensAreReportedNotCrashes() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        shadowOf(app).checkActivities(true);
        for (int i : new int[] {5, 9, 11, 13, 14, 15, 16, 17, 18, 19}) {
            ShadowToast.reset();
            buttons(activity.getWindow().getDecorView()).get(i).performClick();
            assertEquals("This projector doesn't offer that screen", ShadowToast.getTextOfLatestToast());
        }
        assertTrue(Journal.recent().contains("settings_missing"));
    }

    @Test
    public void receiverLogsMemoryEveryMinute() {
        ServiceController<ReceiverService> service = Robolectric.buildService(ReceiverService.class).create();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        service.destroy();
        assertTrue(Journal.recent().contains("ram_available_mb"));
    }

    @Test
    public void openVideoTargetsYouTubeOnly() {
        Projector projector = Projector.get(app);
        projector.setYouTubeId("AAAAAAAAAAA");
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        shadowOf(app).clearNextStartedActivities();
        buttons(controller.get().getWindow().getDecorView()).get(2).performClick();
        Intent sent = shadowOf(app).getNextStartedActivity();
        assertNotNull(sent);
        assertEquals("https://www.youtube.com/watch?v=AAAAAAAAAAA", sent.getDataString());
        assertTrue(Projector.YOUTUBE_PACKAGES.contains(sent.getPackage()));
    }

    @Test
    public void shippedVideoIdIsUsable() throws Exception {
        try (InputStream in = app.getAssets().open("videos.json")) {
            Video video = Video.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)).get("sample-part-6");
            assertTrue(video.playable());
        }
    }

    @Test
    public void reportHasNoNetworkOrSerialFields() throws Exception {
        String report = DeviceReport.create(app).toString().toLowerCase(java.util.Locale.ROOT);
        for (String banned : new String[] {"serial", "ssid", "mac_address", "android_id", "192.168."}) {
            assertFalse(banned, report.contains(banned));
        }
    }

    @Test
    public void receiverNeedsTheCodeAndAnswersCommands() throws Exception {
        TestServer server = new TestServer(app);
        server.start();
        try {
            String status = "{\"request_id\":\"status-01\",\"command\":\"get_status\",\"args\":{}}";
            assertEquals(200, send("GET / HTTP/1.1\r\nConnection: close\r\n\r\n").code);
            assertEquals(403, send("GET /report HTTP/1.1\r\n\r\n").code);
            assertEquals(403, post("wrong", null, status).code);
            assertEquals(403, post(TestServer.code(app), "https://evil.example", status).code);
            Reply reply = post(TestServer.code(app), null, status);
            assertEquals(200, reply.code);
            assertEquals("accepted", new JSONObject(reply.body).getString("state"));
            assertFalse(new String(Journal.all(app), StandardCharsets.UTF_8).contains(TestServer.code(app)));
        } finally {
            server.close();
        }
    }

    @Test
    public void oneConnectionServesSeveralRequestsWithoutBlockingOthers() throws Exception {
        TestServer server = new TestServer(app);
        server.start();
        try (java.net.Socket open = new java.net.Socket("127.0.0.1", TestServer.PORT)) {
            open.setSoTimeout(2000);
            byte[] ping = "GET /ping-keep HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < 3; i++) {
                open.getOutputStream().write(ping);
                byte[] reply = new byte[1000];
                String text = new String(reply, 0, open.getInputStream().read(reply), StandardCharsets.UTF_8);
                assertTrue(text, text.contains("{\"fast_wifi\":false,\"wifi\":{\"frequency_mhz\":"));
                assertTrue(send("GET / HTTP/1.1\r\nConnection: close\r\n\r\n").body.contains("Luma Probe is here"));
            }
            assertEquals(200, send("GET /ping-close HTTP/1.1\r\n\r\n").code);
            server.close();
            assertEquals("closing the receiver drops open connections", -1, open.getInputStream().read());
        } finally {
            server.close();
        }
    }

    @Test
    public void streamKeepsSendingAndStopsWithTheReceiver() throws Exception {
        TestServer server = new TestServer(app);
        server.start();
        try (java.net.Socket open = new java.net.Socket("127.0.0.1", TestServer.PORT)) {
            open.setSoTimeout(3000);
            open.getOutputStream().write("GET /stream HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            java.io.InputStream in = open.getInputStream();
            int dots = 0;
            while (dots < 3) {
                int next = in.read();
                assertTrue(next >= 0);
                dots += next == '.' ? 1 : 0;
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
            }
            server.close();
        } finally {
            server.close();
        }
    }

    @Test
    public void fastWifiFollowsTheReceiver() {
        ServiceController<ReceiverService> service = Robolectric.buildService(ReceiverService.class).create();
        ReceiverService.toggleFastWifi(app);
        assertTrue(ReceiverService.fastWifi);
        ReceiverService.toggleFastWifi(app);
        assertFalse(ReceiverService.fastWifi);
        ReceiverService.toggleFastWifi(app);
        service.destroy();
        assertFalse(ReceiverService.fastWifi);
    }

    @Test
    public void bootStartsReceiverOnlyWhenItWasOn() {
        Intent boot = new Intent(Intent.ACTION_BOOT_COMPLETED);
        Projector.get(app).prefs().edit().putBoolean("receiver", false).apply();
        new BootReceiver().onReceive(app, boot);
        assertNull(shadowOf(app).getNextStartedService());
        Projector.get(app).prefs().edit().putBoolean("receiver", true).apply();
        new BootReceiver().onReceive(app, boot);
        assertNotNull(shadowOf(app).getNextStartedService());
    }

    @Test
    public void arrowKeyAccessBringsTheReceiverBackOnlyWhenItWasOn() {
        Projector.get(app).prefs().edit().putBoolean("receiver", false).apply();
        ReceiverService.restore(app, "navigation_access");
        assertNull(shadowOf(app).getNextStartedService());
        Projector.get(app).prefs().edit().putBoolean("receiver", true).apply();
        ReceiverService.restore(app, "navigation_access");
        assertNotNull(shadowOf(app).getNextStartedService());
    }

    @Test
    public void homeTestRegistersAHomeApp() throws Exception {
        assertEquals(0, homeFound());
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        Button home = buttons(activity.getWindow().getDecorView()).get(12);
        home.performClick();
        assertEquals(1, homeFound());
        home.performClick();
        assertEquals(0, homeFound());
    }

    @Test
    public void lumaCoversOnlyTheStockHomeAndOnlyWhenAsked() {
        android.content.pm.ResolveInfo stock = new android.content.pm.ResolveInfo();
        stock.activityInfo = new android.content.pm.ActivityInfo();
        stock.activityInfo.packageName = "stock.home";
        stock.activityInfo.name = "stock.home.Main";
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), stock);
        NavigationAccess service = Robolectric.buildService(NavigationAccess.class).create().get();
        assertFalse("off by default", opens(service, "stock.home"));
        NavigationAccess.setCoversHome(app, true);
        assertTrue(opens(service, "stock.home"));
        assertFalse(opens(service, "com.example.other"));
        NavigationAccess.stockHomeAskedAt = android.os.SystemClock.elapsedRealtime();
        assertFalse("button 24 lets the stock Home open", opens(service, "stock.home"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10));
        assertFalse("and show its own panels", opens(service, "stock.home", "stock.home.Panel"));
        assertTrue("until the owner comes back to it", opens(service, "stock.home"));
        // After a restart Android may name a placeholder at first. The remembered Home still counts.
        stock.activityInfo.packageName = "android.placeholder";
        assertTrue(opens(service, "stock.home"));
        NavigationAccess.setCoversHome(app, false);
        assertFalse(opens(service, "stock.home"));
    }

    private boolean opens(NavigationAccess service, String from) {
        return opens(service, from, "stock.home.Main");
    }

    private boolean opens(NavigationAccess service, String from, String window) {
        shadowOf(app).clearNextStartedActivities();
        android.view.accessibility.AccessibilityEvent event = android.view.accessibility.AccessibilityEvent.obtain(
                android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        event.setPackageName(from);
        event.setClassName(window);
        service.onAccessibilityEvent(event);
        return shadowOf(app).getNextStartedActivity() != null;
    }

    private int homeFound() throws Exception {
        return DeviceReport.create(app).getJSONObject("home_test").getJSONArray("found_as_home_in_own_package").length();
    }

    private static final class Reply {
        int code;
        String body = "";
    }

    private static Reply post(String code, String origin, String body) throws Exception {
        return send("POST /command HTTP/1.1\r\nAuthorization: Bearer " + code + "\r\n"
                + (origin == null ? "" : "Origin: " + origin + "\r\n")
                + "Content-Length: " + body.length() + "\r\n\r\n" + body);
    }

    /** Commands run on the main thread, so the request has to come from another one. */
    private static Reply send(String request) throws Exception {
        CompletableFuture<Reply> result = CompletableFuture.supplyAsync(() -> {
            try (java.net.Socket socket = new java.net.Socket("127.0.0.1", TestServer.PORT)) {
                socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
                String all = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                Reply reply = new Reply();
                reply.code = Integer.parseInt(all.split(" ")[1]);
                reply.body = all.substring(all.indexOf("\r\n\r\n") + 4);
                return reply;
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        while (!result.isDone()) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        return result.get();
    }

    private static List<Button> buttons(View root) {
        List<Button> found = new ArrayList<>();
        if (root instanceof Button) {
            found.add((Button) root);
        } else if (root instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
                found.addAll(buttons(((ViewGroup) root).getChildAt(i)));
            }
        }
        return found;
    }
}
