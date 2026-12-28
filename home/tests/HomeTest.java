package dev.luma.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowPackageManager;

import java.io.FileOutputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Android 13 framework code on a desktop JVM, at the projector's 1280x720. Simulated: it says nothing about speed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w1024dp-h576dp-land-200dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HomeTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private final ShadowPackageManager packages = shadowOf(app.getPackageManager());

    @Before
    public void installApps() throws Exception {
        java.lang.reflect.Field loaded = HomeActivity.class.getDeclaredField("apps");
        loaded.setAccessible(true);
        loaded.set(null, new ArrayList<>());
        HomeAccess.stockHomeAskedAt = 0;
        java.lang.reflect.Field onScreen = HomeActivity.class.getDeclaredField("onScreen");
        onScreen.setAccessible(true);
        onScreen.set(null, null); // An earlier test may have left Phones open.
        Places.source = file -> {
            throw new java.io.IOException("No internet in tests");
        };
        for (Class<?> single : new Class<?>[] {Projector.class, Phones.class}) {
            java.lang.reflect.Field instance = single.getDeclaredField("instance");
            instance.setAccessible(true);
            instance.set(null, null);
        }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        install("stock.home", "Stock", Intent.CATEGORY_HOME, 0);
        install("com.google.android.youtube.tv", "YouTube", Intent.CATEGORY_LEANBACK_LAUNCHER, 0xFFE8E6E3);
        install("com.amazon.amazonvideo.livingroom", "Prime Video", Intent.CATEGORY_LEANBACK_LAUNCHER, 0xFF1B6FA8);
        install("in.startv.hotstar", "Hotstar", Intent.CATEGORY_LEANBACK_LAUNCHER, 0xFF14305F);
        install("com.sonyliv", "Sony LIV", Intent.CATEGORY_LEANBACK_LAUNCHER, 0xFF3A2A66);
        install("app.browser", "Browser", Intent.CATEGORY_LAUNCHER, 0);
        install("app.files", "Files", Intent.CATEGORY_LAUNCHER, 0);
        install("app.gallery", "Gallery with a long name", Intent.CATEGORY_LAUNCHER, 0);
    }

    private void install(String id, String name, String category, int banner) throws Exception {
        ComponentName component = new ComponentName(id, id + ".Main");
        ActivityInfo info = packages.addActivityIfNotPresent(component);
        info.nonLocalizedLabel = name;
        info.exported = true;
        info.banner = banner == 0 ? 0 : 0x7F010001;
        packages.addOrUpdateActivity(info);
        IntentFilter filter = new IntentFilter(Intent.ACTION_MAIN);
        filter.addCategory(category);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        packages.addIntentFilterForActivity(component, filter);
        if (banner != 0) {
            GradientDrawable art = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] {banner, Color.rgb(Color.red(banner) / 2, Color.green(banner) / 2, Color.blue(banner) / 2)});
            packages.addDrawableResolution(id, info.banner, art);
        } else {
            GradientDrawable icon = new GradientDrawable();
            icon.setCornerRadius(20);
            icon.setColor(0xFF000000 | id.hashCode());
            packages.addActivityIcon(component, icon);
        }
    }

    private ActivityController<HomeActivity> open() throws Exception {
        ActivityController<HomeActivity> home = Robolectric.buildActivity(HomeActivity.class).setup();
        settle();
        return home;
    }

    /** Lets the worker thread and the short focus animation finish. */
    private static void settle() throws Exception {
        for (int i = 0; i < 10; i++) {
            Thread.sleep(30);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        }
    }

    private static View focus(HomeActivity home) {
        return home.getWindow().getDecorView().findFocus();
    }

    private static String focusName(HomeActivity home) {
        View focus = focus(home);
        return focus instanceof Tile ? ((Tile) focus).app.name : ((TextView) focus).getText().toString();
    }

    private static void go(HomeActivity home, int direction) {
        View next = focus(home).focusSearch(direction);
        assertNotNull(next);
        next.requestFocus(direction);
    }

    private static void press(HomeActivity home, String text) {
        List<View> all = new ArrayList<>();
        collect(home.getWindow().getDecorView(), all);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i) instanceof android.widget.Button && text.contentEquals(((TextView) all.get(i)).getText())) {
                all.get(i).performClick();
                return;
            }
        }
        throw new AssertionError("no button " + text);
    }

    private static void collect(View view, List<View> into) {
        into.add(view);
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                collect(((ViewGroup) view).getChildAt(i), into);
            }
        }
    }

    private static void picture(HomeActivity home, String name) throws Exception {
        View root = home.getWindow().getDecorView();
        Bitmap image = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(image));
        assertEquals(1280, image.getWidth());
        try (OutputStream out = new FileOutputStream("build/home/" + name + ".png")) {
            image.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    @Test
    public void homeShowsInstalledFavouritesAndMoves() throws Exception {
        HomeActivity home = open().get();
        assertEquals("YouTube", focusName(home));
        picture(home, "home");
        go(home, View.FOCUS_RIGHT);
        assertEquals("Prime Video", focusName(home));
        focus(home).performClick();
        Intent opened = shadowOf(home).getNextStartedActivity();
        assertEquals("com.amazon.amazonvideo.livingroom", opened.getComponent().getPackageName());
        go(home, View.FOCUS_DOWN);
        assertTrue(focus(home) instanceof android.widget.Button);
    }

    @Test
    public void allAppsListsEverythingOnceAndBackReturns() throws Exception {
        HomeActivity home = open().get();
        press(home, "All Apps");
        settle();
        assertEquals("Browser", focusName(home));
        picture(home, "all-apps");
        List<View> views = new ArrayList<>();
        collect(home.getWindow().getDecorView(), views);
        views.removeIf(v -> !(v instanceof Tile) || !v.isShown());
        assertEquals("the stock Home and Luma are left out", 7, views.size());
        home.onBackPressed();
        assertEquals("YouTube", focusName(home));
        home.onBackPressed();
        assertFalse(home.isFinishing());
    }

    @Test
    public void favouritesCanBeMovedRemovedAndAdded() throws Exception {
        HomeActivity home = open().get();
        focus(home).performLongClick();
        settle();
        picture(home, "menu");
        assertEquals("Move right", focusName(home));
        View next = focus(home).focusSearch(View.FOCUS_UP);
        assertFalse("focus stays in the menu", next instanceof Tile);
        press(home, "Move right");
        assertEquals("YouTube", focusName(home));
        assertEquals("[com.amazon.amazonvideo.livingroom, com.google.android.youtube.tv, in.startv.hotstar, com.sonyliv]",
                Apps.favouriteIds(app, new ArrayList<>()).toString());
        focus(home).performLongClick();
        press(home, "Remove from Home");
        assertEquals(3, Apps.favouriteIds(app, new ArrayList<>()).size());
        press(home, "All Apps");
        settle();
        focus(home).performLongClick();
        press(home, "Add to Home");
        assertEquals("Browser", focusName(home));
        home.onBackPressed();
        settle();
        assertTrue(Apps.favouriteIds(app, new ArrayList<>()).contains("app.browser"));
        focus(home).performLongClick();
        home.onBackPressed();
        assertTrue("Back closes the menu", focus(home) instanceof Tile);
    }

    @Test
    public void homeButtonClosesPanels() throws Exception {
        ActivityController<HomeActivity> controller = open();
        press(controller.get(), "All Apps");
        settle();
        focus(controller.get()).performLongClick();
        controller.newIntent(new Intent(app, HomeActivity.class));
        assertEquals("YouTube", focusName(controller.get()));
    }

    @Test
    public void hdmiOpensTheStockHomeAndTheNextHomeReturns() throws Exception {
        HomeActivity home = open().get();
        android.os.SystemClock.setCurrentTimeMillis(10 * 60_000);
        press(home, "HDMI");
        assertEquals("stock.home", shadowOf(home).getNextStartedActivity().getComponent().getPackageName());
        HomeAccess access = Robolectric.setupService(HomeAccess.class);
        assertFalse(opensLuma(access, "stock.home", "stock.home.Main"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10));
        assertFalse("its panels stay", opensLuma(access, "stock.home", "stock.home.Panel"));
        assertTrue(opensLuma(access, "stock.home", "stock.home.Main"));
        assertFalse("other apps are left alone", opensLuma(access, "app.browser", "app.browser.Main"));
    }

    /** A phone, over a real local connection. Returns the status and the text. */
    private static String[] phone(int port, String method, String path, String key, String body, String origin)
            throws Exception {
        java.util.concurrent.FutureTask<String[]> call = new java.util.concurrent.FutureTask<>(() -> {
            try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
                String request = method + " " + path + " HTTP/1.1\r\nHost: luma.local:" + port + "\r\nConnection: close\r\n"
                        + (key == null ? "" : "Authorization: Bearer " + key + "\r\n")
                        + (origin == null ? "" : "Origin: " + origin + "\r\n")
                        + "Content-Length: " + body.length() + "\r\n\r\n" + body;
                socket.getOutputStream().write(request.getBytes("UTF-8"));
                String reply = new String(socket.getInputStream().readAllBytes(), "UTF-8");
                return new String[] {reply.split(" ")[1], reply.substring(reply.indexOf("\r\n\r\n") + 4)};
            }
        });
        new Thread(call).start();
        for (int i = 0; i < 400 && !call.isDone(); i++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200)); // Also moves the simulated clock.
            Thread.sleep(10);
        }
        return call.get(5, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static String codeOnScreen(HomeActivity home) {
        List<View> all = new ArrayList<>();
        collect(home.getWindow().getDecorView(), all);
        for (View view : all) {
            if (view instanceof TextView && ((TextView) view).getText().toString().matches("\\d{3} \\d{3}")) {
                return ((TextView) view).getText().toString();
            }
        }
        return null;
    }

    private static String pair(HomeActivity home, int port, String name) throws Exception {
        String[] reply = phone(port, "POST", "/pair", null,
                "{\"code\":\"" + codeOnScreen(home) + "\",\"name\":\"" + name + "\"}", null);
        assertEquals("200", reply[0]);
        settle();
        return new org.json.JSONObject(reply[1]).getString("key");
    }

    @Test
    public void requestsFromAwayNeedAPairedKeyAndStayFew() throws Exception {
        HomeActivity home = open().get();
        try (PhoneServer server = new PhoneServer(app, 0)) {
            server.start();
            press(home, "Connections");
            settle();
            if (Away.relay(app) == null) { // No relay address in values.xml yet, so the switch must be hidden.
                assertFalse(Away.on(app));
                Away.set(app, true);
                assertFalse("never on without a relay", Away.on(app));
                return;
            }
            assertEquals("wss", Away.relay(app).getScheme());
            assertFalse("off until the owner turns it on", Away.on(app));
            press(home, "Claude and ChatGPT away from home: off");
            settle();
            assertTrue(Away.on(app));
            picture(home, "phones-away");
            press(home, "Claude and ChatGPT away from home: on");
            settle();
            assertFalse(Away.on(app));
            RelayLink.Answer added = server.answerAway("POST", "/pair", "",
                    "{\"code\":\"" + codeOnScreen(home).replace(" ", "") + "\",\"name\":\"Claude (internet)\"}");
            assertEquals(200, added.status);
            String key = new org.json.JSONObject(added.body).getString("key");
            assertEquals(200, server.answerAway("GET", "/state", key, "").status);
            assertEquals(401, server.answerAway("GET", "/state", "wrong", "").status);
            assertEquals(401, server.answerAway("POST", "/do/home", "", "").status);
            assertEquals(200, server.answerAway("POST", "/do/home", key, "").status);
            assertEquals(403, server.answerAway("POST", "/do/photo-next", key, "{}").status);
            Phones.get(app).allow("Claude (internet)", Phones.Right.NAVIGATE, true);
            String home2 = assistant("Claude and ChatGPT");
            Phones.get(app).allow("Claude and ChatGPT", Phones.Right.NAVIGATE, true);
            for (String asks : new String[] {"/do/keys", "/do/point", "/do/ask"}) { // Also with the right switched on.
                assertEquals(asks, 403, server.answerAway("POST", asks, key, "{\"keys\":[\"ok\"]}").status);
                assertEquals(asks, "403", phone(server.port(), "POST", asks, home2, "{\"keys\":[\"ok\"]}", null)[0]);
                assertEquals("403", phone(server.port(), "POST", asks.replace("/do/", "/siri/" + home2 + "/"), null, "{}", null)[0]);
            }
            assertEquals(401, server.answerAway("POST", "/control/status", "wrong", "{}").status);
            assertEquals(404, server.answerAway("POST", "/control/sleep", key, "{}").status);
            assertTrue(new org.json.JSONObject(server.answerAway("POST", "/control/status", key, "{}").body).getBoolean("ok"));
        }
        assertEquals("the projector keeps one key", Away.key(app), Away.key(app));
        assertTrue(Away.key(app).matches("[\\w-]{43}"));
        assertTrue(RelayLink.allowed("POST", "/control/screen"));
        assertTrue(RelayLink.allowed("POST", "/do/watch") && RelayLink.allowed("GET", "/state"));
        for (String path : new String[] {"/do/keys", "/do/point", "/do/ask", "/do/sleep", "/do/wake", "/siri/x/home", "/do/watch/../keys", "/do/photo-next",
                "/control/sleep", "/control/", "/control/keys/x", "/control/watch/../keys"}) {
            assertFalse(path, RelayLink.allowed("POST", path));
        }
        for (String path : new String[] {"/", "/look", "/tiles", "/photo", "/now", "/health"}) {
            assertFalse(path, RelayLink.allowed("GET", path));
        }
    }

    @Test
    public void onePhoneStaysOneEntry() throws Exception {
        // As stored by 0.16, before uses were known. An update must keep these working.
        String old = "key-from-an-older-version";
        String hash = android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                .digest(old.getBytes("UTF-8")), android.util.Base64.NO_WRAP);
        app.getSharedPreferences("phones", 0).edit().putString(hash, "Owner's Iphone").commit();
        Phones phones = Phones.get(app);
        assertEquals(0, phones.list().get(0).usedAt);
        assertTrue(phones.knows(old, "10.0.0.5"));
        assertTrue(phones.list().get(0).usedAt > 0);

        String attempt = "0123456789abcdef";
        String again = phones.pair(phones.openPairing(() -> { }), "iPhone", true, "10.0.0.5", attempt);
        assertEquals("a lost answer is given again", again, phones.pair("gone", "iPhone", true, "10.0.0.5", attempt));
        assertEquals("the same phone, scanned again", 1, phones.list().size());
        assertTrue(phones.knows(old, "10.0.0.5") && phones.knows(again, "10.0.0.5"));

        String other = phones.pair(phones.openPairing(() -> { }), "iPhone", true, "10.0.0.6", "");
        phones.pair(phones.openPairing(() -> { }), "iPhone", true, "10.0.0.7", "");
        phones.pair(phones.openPairing(() -> { }), "Guest", false, "10.0.0.5", "");
        phones.pair(phones.openPairing(() -> { }), "Claude (internet)", false, null, "");
        List<String> names = new ArrayList<>();
        for (Phones.Phone phone : phones.list()) {
            names.add(phone.name);
        }
        java.util.Collections.sort(names);
        assertEquals(java.util.Arrays.asList("Claude (internet)", "Guest", "Owner's Iphone", "iPhone", "iPhone 2"), names);
        for (Phones.Phone phone : phones.list()) {
            if (phone.name.startsWith("Owner")) {
                phones.remove(phone);
            }
        }
        assertFalse("both keys of the phone stop", phones.knows(old, "10.0.0.5") || phones.knows(again, "10.0.0.5"));
        assertTrue(phones.knows(other, "10.0.0.6"));
        assertNull("a removed key is not given again", phones.pair("gone", "iPhone", true, "10.0.0.5", attempt));
    }

    @Test
    public void phonesPairSeparatelyAndCanBeRemoved() throws Exception {
        ActivityController<HomeActivity> controller = open();
        HomeActivity home = controller.get();
        try (PhoneServer server = new PhoneServer(app, 0)) {
            server.start();
            int port = server.port();
            assertEquals("no code on screen", "403", phone(port, "POST", "/pair", null, "{\"code\":\"000000\"}", null)[0]);
            press(home, "Connections");
            settle();
            String first = codeOnScreen(home);
            String owner = pair(home, port, "Owner");
            assertFalse("a used code is replaced", first.equals(codeOnScreen(home)));
            String guest = pair(home, port, "Guest");
            picture(home, "phones");
            for (int i = 0; i < 5; i++) {
                String now = codeOnScreen(home);
                assertEquals("403", phone(port, "POST", "/pair", null, "{\"code\":\"wrong\"}", null)[0]);
                settle();
                assertEquals("five wrong codes change it", i == 4, !now.equals(codeOnScreen(home)));
            }
            assertEquals("200", phone(port, "GET", "/state", owner, "", null)[0]);
            assertEquals("401", phone(port, "GET", "/state", null, "", null)[0]);
            press(home, "Added connections (2)");
            settle();
            picture(home, "phones-added");
            assertNull("no code away from the Phones page", codeOnScreen(home));
            press(home, "Owner");
            press(home, "Remove this phone");
            settle();
            assertEquals("401", phone(port, "POST", "/do/home", owner, "", null)[0]);
            assertEquals("the other phone still works", "200", phone(port, "POST", "/do/home", guest, "", null)[0]);
            home.onBackPressed();
            settle();
            String code = codeOnScreen(home);
            controller.pause().stop();
            assertEquals("hidden code", "403", phone(port, "POST", "/pair", null, "{\"code\":\"" + code + "\"}", null)[0]);
        }
    }

    @Test
    public void pairedPhoneCanOnlyDoWhatLumaAllows() throws Exception {
        HomeActivity home = open().get();
        try (PhoneServer server = new PhoneServer(app, 0)) {
            server.start();
            int port = server.port();
            press(home, "Connections");
            settle();
            String key = pair(home, port, "Owner");
            String ours = "http://luma.local:" + port;
            String page = phone(port, "GET", "/", null, "", null)[1];
            assertTrue(page.contains("<title>Luma</title>") && page.contains("VERSION = '" + app.getString(R.string.version) + "'"));
            org.json.JSONObject state = new org.json.JSONObject(phone(port, "GET", "/state", key, "", null)[1]);
            assertEquals(4, state.getJSONArray("apps").length());
            assertEquals(7, state.getJSONArray("all_apps").length());
            assertTrue(phone(port, "GET", "/icon.png", null, "", null)[1].contains("PNG"));
            String keys = "{\"keys\":[\"down\",\"right\",\"ok\"]}";
            assertTrue("the switch is off", phone(port, "POST", "/do/keys", key, keys, ours)[1].contains("Accessibility"));
            HomeAccess access = Robolectric.setupService(HomeAccess.class);
            java.lang.reflect.Field connected = HomeAccess.class.getDeclaredField("connected");
            connected.setAccessible(true);
            connected.set(null, access);
            assertEquals("", phone(port, "POST", "/do/keys", key, keys, ours)[1]);
            assertEquals("" + java.util.Arrays.asList(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_CENTER), "" + shadowOf(access).getGlobalActionsPerformed());
            String once = "{\"keys\":[\"up\"],\"id\":\"7\"}";
            phone(port, "POST", "/do/keys", key, once, ours);
            phone(port, "POST", "/do/keys", key, once, ours);
            assertEquals("a repeated request presses once", 4, shadowOf(access).getGlobalActionsPerformed().size());
            assertTrue(phone(port, "POST", "/do/keys", key, "{\"keys\":[\"KEYCODE_POWER\"]}", ours)[1].contains("not accept"));
            assertEquals("401", phone(port, "POST", "/do/keys", "wrong", keys, ours)[0]);
            connected.set(null, null);
            assertTrue(phone(port, "POST", "/do/keys", key, "{\"keys\":[\"volume-up\",\"home\"]}", ours)[1].startsWith("Volume "));
            assertEquals("200", phone(port, "GET", "/art/com.google.android.youtube.tv", key, "", null)[0]);
            assertEquals("404", phone(port, "GET", "/art/com.google.android.youtube.tv", null, "", null)[0]);
            assertEquals("Volume 40%", phone(port, "POST", "/do/volume", key, "{\"percent\":40}", ours)[1]);
            assertTrue(phone(port, "POST", "/do/volume", key, "{}", ours)[1].startsWith("Choose"));
            assertEquals("200", phone(port, "GET", "/photo", key, "", null)[0]);
            assertTrue(phone(port, "GET", "/health", key, "", null)[1].startsWith("Luma " + app.getString(R.string.version) + " uses "));
            assertEquals("401", phone(port, "GET", "/health", null, "", null)[0]);
            assertEquals("401", phone(port, "GET", "/photo", null, "", null)[0]);
            assertEquals("404", phone(port, "GET", "/art/app.missing", key, "", null)[0]);
            assertEquals("Sent play or pause.", phone(port, "POST", "/do/play-pause", key, "", ours)[1]);
            for (String never : new String[] {"sleep", "wake"}) { // An older phone page may still ask for these.
                assertEquals("404", phone(port, "POST", "/do/" + never, key, "", ours)[0]);
            }
            assertTrue(phone(port, "POST", "/do/power-menu", key, "", ours)[1].contains("Accessibility"));
            assertTrue(phone(port, "POST", "/do/search", key, "{\"text\":\"arijit singh\",\"app\":\"com.google.android.youtube.tv\"}", ours)[1]
                    .startsWith("Asked YouTube to search for arijit singh"));
            shadowOf(app).clearNextStartedActivities();
            assertEquals("Asked Sony LIV to search for scam 1992.",
                    phone(port, "POST", "/do/search", key, "{\"text\":\"scam 1992\",\"app\":\"com.sonyliv\"}", ours)[1]);
            Intent results = shadowOf(app).getNextStartedActivity();
            assertEquals("sony://search/scam%201992", results.getDataString());
            assertEquals("com.sonyliv", results.getPackage());
            assertTrue(phone(port, "POST", "/do/search", key,
                    "{\"text\":\"a&b/../c\",\"app\":\"com.amazon.amazonvideo.livingroom\"}", ours)[1].contains("Choose your profile"));
            assertEquals("words stay words", "https://app.primevideo.com/search?phrase=a%26b%2F..%2Fc",
                    shadowOf(app).getNextStartedActivity().getDataString());
            assertTrue(phone(port, "POST", "/do/search", key, "{\"text\":\"cricket\",\"app\":\"in.startv.hotstar\"}", ours)[1]
                    .startsWith("To search in "));
            org.junit.Assert.assertNull("never YouTube instead", shadowOf(app).getNextStartedActivity());
            assertEquals("{\"tiles\":[],\"on\":-1}", phone(port, "GET", "/tiles", key, "", null)[1]);
            assertEquals("401", phone(port, "GET", "/tiles", null, "", null)[0]);
            org.json.JSONObject look = new org.json.JSONObject(phone(port, "GET", "/look", key, "", null)[1]);
            assertEquals(0, look.getJSONArray("tiles").length());
            assertEquals(40, look.getInt("volume"));
            assertEquals("401", phone(port, "GET", "/look", null, "", null)[0]);
            String watch = "{\"id\":\"lqiN98z6Dak\"}";
            assertEquals("401", phone(port, "POST", "/do/watch", null, watch, ours)[0]);
            assertTrue(phone(port, "POST", "/do/watch", key, watch, ours)[1].startsWith("Asked YouTube"));
            assertEquals("https://www.youtube.com/watch?v=lqiN98z6Dak", shadowOf(app).getNextStartedActivity().getDataString());
            assertEquals("Already on its way.", phone(port, "POST", "/do/watch", key, watch, ours)[1]);
            assertTrue(phone(port, "POST", "/do/watch", key, "{\"id\":\"lqiN98z6Da&\"}", ours)[1].startsWith("That is not"));
            org.junit.Assert.assertNull(shadowOf(app).getNextStartedActivity());
            assertEquals("no", phone(port, "POST", "/do/point", key, "{\"x\":500,\"y\":500}", ours)[1]);
            assertEquals("", new org.json.JSONObject(phone(port, "GET", "/now", key, "", null)[1]).getString("front"));
            assertEquals("401", phone(port, "GET", "/now", null, "", null)[0]);
            assertTrue(phone(port, "POST", "/do/volume-up", key, "", ours)[1].startsWith("Volume "));
            assertEquals("403", phone(port, "POST", "/do/pause", key, "", "http://evil.example")[0]);
            assertEquals("200", phone(port, "POST", "/do/pause", key, "", ours)[0]);
            assertEquals("GET never acts", "404", phone(port, "GET", "/siri/" + key + "/home", null, "", null)[0]);
            assertEquals("404", phone(port, "POST", "/do/shell", key, "", null)[0]);
            assertEquals("401", phone(port, "POST", "/siri/nonsense/home", null, "", null)[0]);

            shadowOf(app).clearNextStartedActivities();
            String[] played = phone(port, "POST", "/siri/" + key + "/play/sample-part-6", null, "", null);
            assertEquals("Asked YouTube to open Sample Film Part 6. Playback unconfirmed.", played[1]);
            Intent video = shadowOf(app).getNextStartedActivity();
            assertEquals("https://www.youtube.com/watch?v=lqiN98z6Dak", video.getDataString());
            assertEquals("com.google.android.youtube.tv", video.getPackage());

            String asked = phone(port, "POST", "/siri/" + key + "/ask", null, "{\"text\":\"Play sample film part three\"}", null)[1];
            assertEquals("Asked YouTube to open Sample Film Part 3. Playback unconfirmed.", asked);
            assertEquals("https://www.youtube.com/watch?v=eRsGyueVLvQ",
                    shadowOf(app).getNextStartedActivity().getDataString());
            String[] searched = phone(port, "POST", "/siri/" + key + "/ask", null,
                    "{\"text\":\"Play tum hi ho & more\"}", null);
            assertEquals("Asked YouTube to search for tum hi ho more. Choose a video with the arrows.", searched[1]);
            Intent search = shadowOf(app).getNextStartedActivity();
            assertEquals("https://www.youtube.com/results?search_query=tum%20hi%20ho%20more", search.getDataString());
            assertEquals("com.google.android.youtube.tv", search.getPackage());
            phone(port, "POST", "/do/search", key, "{\"text\":\"a&list=x#y\"}", ours);
            assertEquals("typed words stay one search", "a&list=x#y",
                    shadowOf(app).getNextStartedActivity().getData().getQueryParameter("search_query"));
            assertEquals("I didn't hear anything.", phone(port, "POST", "/siri/" + key + "/ask", null, "", null)[1]);

            assertEquals("200", phone(port, "POST", "/do/open/com.sonyliv", key, "", null)[0]);
            assertEquals("com.sonyliv", shadowOf(app).getNextStartedActivity().getComponent().getPackageName());
            assertEquals("That app is not installed.", phone(port, "POST", "/do/open/app.missing", key, "", null)[1]);
        }
    }

    @Test
    public void oneConnectionCarriesSeveralRequests() throws Exception {
        try (PhoneServer server = new PhoneServer(app, 0); java.net.Socket socket = new java.net.Socket()) {
            server.start();
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", server.port()));
            socket.setSoTimeout(3000);
            String request = "POST /do/home HTTP/1.1\r\nHost: luma.local\r\nContent-Length: 4\r\n\r\nGET ";
            for (int i = 0; i < 3; i++) {
                socket.getOutputStream().write(request.getBytes("UTF-8"));
                byte[] reply = new byte[2048];
                String text = new String(reply, 0, socket.getInputStream().read(reply), "UTF-8");
                assertTrue(text, text.startsWith("HTTP/1.1 401") && text.contains("Connection: keep-alive"));
            }
        }
    }

    /** Stands in for YouTube: no session at first, and it ignores some requests. */
    private static final class FakeYouTube implements dev.luma.core.Device {
        int looks, sent, missingLooks, ignored;
        String state = "playing";

        @Override public boolean isForeground() { return false; }
        @Override public boolean openYouTube(String id) { return true; }
        @Override public boolean canNavigate() { return false; }
        @Override public boolean navigate(String action) { return false; }

        @Override
        public Media media() {
            return ++looks <= missingLooks ? null : new Media(state, null, null, new java.util.HashSet<>(
                    java.util.Arrays.asList(state.equals("playing") ? "pause" : "resume")), 0);
        }

        @Override
        public boolean mediaControl(String action, long position) {
            if (++sent > ignored) {
                state = action.equals("pause") ? "paused" : "playing";
            }
            return true;
        }
    }

    @Test
    public void pauseAndResumeAreCheckedAndSentAgain() {
        FakeYouTube tube = new FakeYouTube();
        assertEquals("Paused.", Remote.control(tube, "pause"));
        assertEquals("already paused, so nothing is sent", "Paused.", Remote.control(tube, "pause"));
        assertEquals(1, tube.sent);
        assertEquals("Playing.", Remote.control(tube, "resume"));

        FakeYouTube slow = new FakeYouTube();
        slow.missingLooks = 5;
        slow.ignored = 1;
        assertEquals("Paused.", Remote.control(slow, "pause"));
        assertEquals(2, slow.sent);

        FakeYouTube deaf = new FakeYouTube();
        deaf.ignored = 99;
        assertEquals("Asked YouTube to pause, but it did not confirm.", Remote.control(deaf, "pause"));
        FakeYouTube closed = new FakeYouTube();
        closed.missingLooks = 9999;
        assertEquals("YouTube is not playing anything.", Remote.control(closed, "pause"));
    }

    /** A player that answers jumps the way real ones do, well or badly. */
    private static final class FakePlayer implements Seeker.Source {
        String app = "com.google.android.youtube.tv", state = "playing";
        long at = 60_000, length = 1_800_000, reported = android.os.SystemClock.elapsedRealtime();
        boolean canSeek = true, returns, advert;
        int asked, ignored;

        @Override
        public Seeker.Player player(String front) {
            long since = android.os.SystemClock.elapsedRealtime() - reported;
            if (returns && asked > 0 && since > 300) {
                at = 60_000;
            }
            return app == null ? null : new Seeker.Player(app, state, at < 0 ? at : at + (state.equals("playing") ? since : 0), length, canSeek, reported);
        }

        @Override
        public void seek(String to, long positionMs) {
            assertEquals(app, to);
            if (++asked > ignored) {
                at = positionMs + 2000; // The nearest picture it can start from.
                reported = android.os.SystemClock.elapsedRealtime();
                length = advert ? 15_000 : length;
            }
        }
    }

    private static org.json.JSONObject seek(FakePlayer player, String args) throws Exception {
        return new Seeker(player, app -> "YouTube").seek(new org.json.JSONObject(args), player.app);
    }

    @Test
    public void jumpsToATimeAndChecksWhereItLanded() throws Exception {
        android.os.SystemClock.sleep(1000);
        FakePlayer player = new FakePlayer();
        org.json.JSONObject reply = seek(player, "{\"position_ms\":720000}");
        assertEquals("confirmed", reply.getString("status"));
        assertEquals("YouTube is now at 12:02.", reply.getString("message"));
        assertEquals(1, player.asked);
        assertEquals("30:00", reply.getJSONObject("after").getString("duration"));
        reply = seek(player, "{\"by_ms\":-300000}");
        assertTrue(reply.toString(), reply.getJSONObject("after").getLong("position_seconds") / 10 == 42);
        assertEquals("before the start is the start", "0:00", seek(player, "{\"by_ms\":-3000000}").getJSONObject("data").getString("asked_for"));

        // Past the end nothing is sent, because the app would go on to another video.
        int sent = player.asked;
        for (String bad : new String[] {"{\"position_ms\":1800000}", "{\"by_ms\":1800000}", "{\"position_ms\":-1}", "{}",
                "{\"position_ms\":1,\"by_ms\":1}", "{\"position_ms\":\"12\"}"}) {
            assertEquals(bad, "invalid_value", code(seek(player, bad)));
        }
        assertEquals(sent, player.asked);

        FakePlayer slow = new FakePlayer();
        slow.ignored = 1;
        assertEquals("the same time once more", "confirmed", seek(slow, "{\"position_ms\":720000}").getString("status"));
        assertEquals(2, slow.asked);
        FakePlayer deaf = new FakePlayer();
        deaf.ignored = 99;
        assertEquals("sent_unconfirmed", seek(deaf, "{\"position_ms\":720000}").getString("status"));
        assertEquals(2, deaf.asked);
        FakePlayer back = new FakePlayer();
        back.returns = true;
        assertEquals("it named the time but went back", "sent_unconfirmed", seek(back, "{\"position_ms\":720000}").getString("status"));
        FakePlayer advert = new FakePlayer();
        advert.advert = true;
        reply = seek(advert, "{\"position_ms\":720000}");
        assertTrue(reply.getString("message").contains("advertisement"));
        assertEquals("not again in another video", 1, advert.asked);

        FakePlayer fixed = new FakePlayer();
        fixed.canSeek = false;
        assertEquals("unsupported_by_app", code(seek(fixed, "{\"position_ms\":720000}")));
        assertEquals("no small skips instead", 0, fixed.asked);
        FakePlayer live = new FakePlayer();
        live.length = Seeker.UNKNOWN;
        live.at = Seeker.UNKNOWN;
        assertEquals("position_unknown", code(seek(live, "{\"by_ms\":60000}")));
        assertFalse(new Seeker(live, app -> "x").context("").getJSONObject("data").has("duration"));
        FakePlayer none = new FakePlayer();
        none.app = null;
        assertEquals("not_found", code(seek(none, "{\"position_ms\":1}")));
        none.app = "x";
        none.state = "stopped";
        assertEquals("not_found", code(new Seeker(none, app -> "x").context("x")));
        assertEquals("1:02:05", Seeker.time(3_725_000));

        String key = assistant("Claude (internet)");
        assertEquals("permission_missing", code(ask(new Control(app, new Remote(app)), "seek", "{\"position_ms\":1}", key)));
        assertTrue(RelayLink.allowed("POST", "/control/seek") && RelayLink.allowed("POST", "/control/player"));
    }

    private static String find(String name, int width, int height, String licence) {
        return "{\"title\":\"File:" + name + "\",\"imageinfo\":[{\"width\":" + width + ",\"height\":" + height
                + ",\"mime\":\"image/jpeg\",\"extmetadata\":{\"LicenseShortName\":{\"value\":\"" + licence
                + "\"},\"Artist\":{\"value\":\"<a href='//x'>Uoaei1</a>\"}}}]}";
    }

    @Test
    public void aNewPlaceComesEveryHalfHourAndOldOnesWorkOffline() throws Exception {
        List<String> asked = new ArrayList<>();
        boolean[] offline = {false};
        Places.source = address -> {
            asked.add(address);
            if (offline[0]) {
                throw new java.io.IOException("offline");
            }
            if (address.contains("api.php")) {
                return ("{\"query\":{\"pages\":[" + find("Tall.jpg", 3000, 4000, "CC BY-SA 4.0") + ","
                        + find("Not free.jpg", 6000, 4000, "Fair use") + ","
                        + find("Mallnitz Seebachtal 01.jpg", 5809, 3873, "CC BY-SA 4.0") + "]}}").getBytes("UTF-8");
            }
            try (java.io.InputStream in = app.getResources().openRawResource(R.drawable.landscape)) {
                return in.readAllBytes();
            }
        };
        assertTrue(Places.due(app));
        assertTrue(Places.next(app, 1280, 720));
        assertEquals("a checked one first", "Mount Fuji, Japan", Places.current(app).getString("name"));
        assertTrue("half an hour has not passed", !Places.due(app));
        Apps.prefs(app).edit().putLong("place_at", 0).apply();
        assertTrue(Places.due(app));
        Places.keep(app, true);
        assertTrue("a kept photo stays", !Places.due(app));
        Places.keep(app, false);
        assertTrue(Places.next(app, 1280, 720));
        assertEquals("then a new find", "Mallnitz Seebachtal", Places.current(app).getString("name"));
        assertEquals("Photo: Uoaei1, CC BY-SA 4.0", Places.current(app).getString("credit"));
        offline[0] = true;
        assertTrue("offline, an earlier place returns", Places.next(app, 1280, 720));
        assertEquals("Mount Fuji, Japan", Places.current(app).getString("name"));
        Bitmap busy = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888);
        busy.eraseColor(0xFF203040);
        assertTrue(Places.calm(busy));
        busy.eraseColor(0xFFF0F0F0);
        assertTrue("too bright for white text", !Places.calm(busy));
        assertEquals("Padar Island, Komodo National Park, Indonesia",
                Places.title("Padar Island, Komodo National Park, Indonesia, 20250822 0929 2659.jpg"));
        Bitmap photo = Places.photo(app, 1280, 720);
        assertEquals(1408, photo.getWidth());
        assertEquals(792, photo.getHeight());
        HomeActivity home = open().get();
        picture(home, "place");
    }

    @Test
    public void aSlowProjectorGetsAStillPhoto() throws Exception {
        HomeActivity home = open().get();
        HomeActivity.slowness = HomeActivity.frames = HomeActivity.slowFrames = 0;
        for (int i = 0; i < 400; i++) {
            home.countFrame(i % 20 == 0 ? 90_000_000L : 8_000_000L);
        }
        assertEquals("5% slow is fine", 0, HomeActivity.slowness);
        for (int i = 0; i < 300; i++) {
            home.countFrame(90_000_000L);
        }
        assertEquals("fewer frames first", 1, HomeActivity.slowness);
        for (int i = 0; i < 400; i++) {
            home.countFrame(120_000_000L);
        }
        assertEquals("then a still photo", 2, HomeActivity.slowness);
        HomeActivity.slowness = 0;
    }

    private static android.view.accessibility.AccessibilityNodeInfo node(android.view.accessibility.AccessibilityNodeInfo parent,
            String text, boolean box, List<String> done) {
        android.view.accessibility.AccessibilityNodeInfo node = android.view.accessibility.AccessibilityNodeInfo.obtain();
        node.setPackageName("in.startv.hotstar");
        node.setVisibleToUser(true);
        node.setEditable(box);
        node.setClickable(!box);
        if (box) {
            node.setHintText(text);
        } else {
            node.setText(text);
        }
        shadowOf(node).setOnPerformActionListener((action, args) -> {
            done.add(action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT
                    ? "=" + args.getCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)
                    : action == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK ? text : "");
            return true;
        });
        if (parent != null) {
            shadowOf(parent).addChild(node);
        }
        return node;
    }

    @Test
    public void searchTypesOnlyOnSearchPages() {
        String app = "in.startv.hotstar";
        List<String> done = new ArrayList<>();
        android.view.accessibility.AccessibilityNodeInfo page = node(null, "", false, done);
        node(page, "Search movies and shows", true, done);
        assertEquals(SearchBox.Result.TYPED, SearchBox.type(page, app, "cricket"));
        assertTrue(done.toString(), done.contains("=cricket"));

        done.clear();
        assertEquals("another app is in front", SearchBox.Result.NO_BOX, SearchBox.type(page, "com.sonyliv", "cricket"));
        android.view.accessibility.AccessibilityNodeInfo signIn = node(null, "", false, done);
        node(signIn, "Search", false, done);
        node(signIn, "Enter your mobile number", true, done);
        assertEquals(SearchBox.Result.PRIVATE, SearchBox.type(signIn, app, "cricket"));
        android.view.accessibility.AccessibilityNodeInfo comment = node(null, "", false, done);
        node(comment, "Write a comment", true, done);
        assertEquals(SearchBox.Result.NO_BOX, SearchBox.type(comment, app, "cricket"));
        assertEquals("nothing was touched", 0, done.size());

        android.view.accessibility.AccessibilityNodeInfo keyboard = node(null, "Search", false, done);
        for (char letter = 'A'; letter <= 'Z'; letter++) {
            node(keyboard, String.valueOf(letter), false, done);
        }
        node(keyboard, "SPACE", false, done);
        assertEquals(SearchBox.Result.TYPED, SearchBox.type(keyboard, app, "Ab c"));
        assertEquals("[A, B, SPACE, C]", done.toString());
        done.clear();
        assertEquals("no half words", SearchBox.Result.NO_BOX, SearchBox.type(keyboard, app, "part 6"));
        assertEquals(0, done.size());

        // Many TV apps put a plain letter inside each button.
        done.clear();
        android.view.accessibility.AccessibilityNodeInfo nested = node(null, "Search", false, done);
        nested.setClickable(false);
        for (char letter = 'A'; letter <= 'Z'; letter++) {
            android.view.accessibility.AccessibilityNodeInfo button = node(nested, "", false, done);
            shadowOf(button).setOnPerformActionListener((action, args) -> done.add("key"));
            node(button, String.valueOf(letter), false, done).setClickable(false);
        }
        assertEquals(SearchBox.Result.TYPED, SearchBox.type(nested, app, "abc"));
        assertEquals("[key, key, key]", done.toString());
        done.clear();

        android.view.inputmethod.EditorInfo box = new android.view.inputmethod.EditorInfo();
        box.packageName = app;
        box.inputType = android.text.InputType.TYPE_CLASS_TEXT;
        assertEquals("not a search box", SearchBox.Result.NO_BOX, SearchBox.check(box, app));
        box.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH;
        assertEquals(SearchBox.Result.TYPED, SearchBox.check(box, app));
        assertEquals("another app", SearchBox.Result.NO_BOX, SearchBox.check(box, "com.sonyliv"));
        box.inputType |= android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;
        assertEquals(SearchBox.Result.PRIVATE, SearchBox.check(box, app));

        android.view.accessibility.AccessibilityNodeInfo start = node(null, "", false, done);
        node(start, "Search, 2 of 6", false, done);
        assertTrue(SearchBox.openSearch(start, app));
        assertEquals("[Search, 2 of 6]", done.toString());
    }

    @Test
    public void tapsAreDoneInOrder() throws Exception {
        KeyOrder order = new KeyOrder("a");
        List<String> done = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.function.LongFunction<Thread> tap = n -> new Thread(() -> order.inTurn(n, 1000, () -> {
            done.add("" + n);
            return "";
        }));
        Thread third = tap.apply(3), second = tap.apply(2), first = tap.apply(1);
        third.start();
        second.start();
        while (third.getState() != Thread.State.TIMED_WAITING || second.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(5);
        }
        first.start();
        for (Thread thread : new Thread[] {first, second, third}) {
            thread.join(5000);
        }
        assertEquals("[1, 2, 3]", done.toString());
        org.junit.Assert.assertNull("a repeated request", order.inTurn(2, 1000, () -> "again"));
        assertEquals("held up by the Wi-Fi", "late", order.inTurn(4, 1000 - KeyOrder.LATE_MS - 60_000, () -> "pressed"));
    }

    @Test
    public void aPlaceOnThePhonePicksATile() throws Exception {
        List<String> done = new ArrayList<>();
        android.view.accessibility.AccessibilityNodeInfo page = node(null, "", false, done);
        int[][] places = {{0, 0, 1280, 720}, {40, 300, 1240, 480}, {40, 300, 340, 480}, {360, 300, 660, 480}, {0, 0, 10, 10}};
        List<android.view.accessibility.AccessibilityNodeInfo> all = new ArrayList<>();
        for (int[] at : places) {
            android.view.accessibility.AccessibilityNodeInfo tile = node(page, "Private title", false, done);
            tile.setBoundsInScreen(new android.graphics.Rect(at[0], at[1], at[2], at[3]));
            tile.setFocusable(true);
            tile.setEnabled(true);
            all.add(tile);
        }
        all.get(3).setFocused(true);
        Tiles tiles = new Tiles(page, new android.graphics.Rect(), 1280, 720);
        assertEquals("no whole screen, no row, no specks, no words",
                "{\"tiles\":[[31,416,265,666],[281,416,515,666]],\"on\":1}", tiles.json().toString());
        android.graphics.Rect found = new android.graphics.Rect();
        tiles.at(100, 500).getBoundsInScreen(found);
        assertEquals(40, found.left);
        tiles.at(950, 900).getBoundsInScreen(found);
        assertEquals("the nearest one", 360, found.left);
        org.junit.Assert.assertNull(new Tiles(null, new android.graphics.Rect(), 1280, 720).at(1, 1));
        all.get(3).setFocused(false);
        // The app says only that a picture inside the first tile is selected.
        tiles = new Tiles(page, new android.graphics.Rect(50, 310, 330, 420), 1280, 720);
        assertTrue(tiles.json().toString().endsWith("\"on\":0}"));
        org.junit.Assert.assertNull("no menu between them", tiles.pastMenu(all.get(3)));
        android.view.accessibility.AccessibilityNodeInfo menu = node(page, "", false, done);
        menu.setBoundsInScreen(new android.graphics.Rect(10, 135, 87, 175));
        assertEquals("left", tiles.pastMenu(menu));
        assertEquals("right", new Tiles(page, new android.graphics.Rect(10, 135, 87, 175), 1280, 720).pastMenu(all.get(3)));
        assertEquals("an open menu is wider", "right",
                new Tiles(page, new android.graphics.Rect(10, 135, 300, 175), 1280, 720).pastMenu(all.get(3)));
    }

    /** A projector whose screen answers keys at once. */
    @org.robolectric.annotation.Implements(android.accessibilityservice.AccessibilityService.class)
    public static class Screen extends org.robolectric.shadows.ShadowAccessibilityService {
        static java.util.function.IntConsumer onKey = key -> { };

        @Override
        @org.robolectric.annotation.Implementation
        protected boolean performGlobalAction(int action) {
            onKey.accept(action);
            return super.performGlobalAction(action);
        }
    }

    /** The real one asks the app over a connection that a test does not have. */
    @org.robolectric.annotation.Implements(android.view.accessibility.AccessibilityNodeInfo.class)
    public static class Node extends org.robolectric.shadows.ShadowAccessibilityNodeInfo {
        @org.robolectric.annotation.RealObject private android.view.accessibility.AccessibilityNodeInfo real;

        @org.robolectric.annotation.Implementation
        protected android.view.accessibility.AccessibilityNodeInfo findFocus(int kind) {
            for (android.view.accessibility.AccessibilityNodeInfo node : SearchBox.visible(real)) {
                if (node.isFocused()) {
                    return node;
                }
            }
            return null;
        }
    }

    private static void connect(Class<?> type, Object service) throws Exception {
        java.lang.reflect.Field connected = type.getDeclaredField("connected");
        connected.setAccessible(true);
        connected.set(null, service);
    }

    private static android.view.accessibility.AccessibilityNodeInfo pageOf(String app) {
        android.view.accessibility.AccessibilityNodeInfo page = node(null, "", false, new ArrayList<>());
        page.setPackageName(app);
        page.setBoundsInScreen(new android.graphics.Rect(0, 0, 1280, 720));
        return page;
    }

    /** A list of rows in one place on screen, so only the words tell that it scrolled. */
    private static android.view.accessibility.AccessibilityNodeInfo rowOf(String app, int row) {
        android.view.accessibility.AccessibilityNodeInfo page = pageOf(app), item = node(page, "Row " + row, false, new ArrayList<>());
        item.setPackageName(app);
        item.setBoundsInScreen(new android.graphics.Rect(40, 300, 640, 360));
        item.setFocused(true);
        return page;
    }

    private static org.json.JSONObject ask(Control control, String name, String args, String key) throws Exception {
        org.json.JSONObject reply = control.run(name, new org.json.JSONObject(args), key, true);
        assertEquals(reply.toString(), reply.getString("status").equals("confirmed"), reply.getBoolean("ok"));
        assertTrue(reply.has("message") && reply.has("request_id") && reply.has("took_ms"));
        return reply;
    }

    private static String code(org.json.JSONObject reply) throws Exception {
        return reply.getJSONObject("error").getString("code");
    }

    private String assistant(String name) {
        Phones phones = Phones.get(app);
        return phones.pair(phones.openPairing(() -> { }), name, false, null, "");
    }

    @Test
    @Config(shadows = {Screen.class, Node.class})
    public void assistantsNeedEachRightAndRepliesAreChecked() throws Exception {
        String claude = assistant("Claude (internet)"), other = assistant("Claude (internet)"), phone = assistant("Guest");
        Phones phones = Phones.get(app);
        assertEquals("Claude (internet) 2", phones.name(other));
        Control control = new Control(app, new Remote(app));
        HomeAccess access = Robolectric.setupService(HomeAccess.class);
        ScreenAccess looks = Robolectric.setupService(ScreenAccess.class);
        List<Integer> pressed = new ArrayList<>();
        int[] row = {0};
        Screen.onKey = key -> {
            pressed.add(key);
            row[0] += key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN && row[0] < 7 ? 1 : 0;
            shadowOf(looks).setRootInActiveWindow(rowOf("com.sonyliv", row[0]));
        };
        try {
            connect(HomeAccess.class, access);
            connect(ScreenAccess.class, looks);
            shadowOf(looks).setRootInActiveWindow(rowOf("com.sonyliv", 0));

            // Nothing new works until the owner switches it on, and only for that assistant.
            String down = "{\"keys\":[\"down\",\"down\",\"right\",\"ok\"]}";
            for (String[] each : new String[][] {{"keys", down}, {"scroll", "{\"direction\":\"down\"}"}, {"type", "{\"text\":\"a\"}"},
                    {"wallpaper", "{\"source\":\"next\"}"}}) {
                assertEquals("not_allowed_for_this_assistant", code(ask(control, each[0], each[1], claude)));
            }
            assertEquals(0, pressed.size());
            phones.allow("Claude (internet)", Phones.Right.NAVIGATE, true);
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "keys", down, other)));
            assertFalse("a phone's name gets nothing over the internet", phones.may(phone, true, Phones.Right.NAVIGATE));
            assertTrue("a phone at home works as before", phones.may(phone, false, Phones.Right.NAVIGATE));
            assertFalse("an assistant at home needs the right too", phones.may(other, false, Phones.Right.NAVIGATE));
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "wallpaper", "{\"source\":\"next\"}", claude)));

            // In order, once each, also when the same request comes again.
            String once = down.replace("{\"keys", "{\"request_id\":\"request-1\",\"keys");
            org.json.JSONObject reply = ask(control, "keys", once, claude);
            assertEquals("confirmed", reply.getString("status"));
            assertEquals(4, reply.getJSONObject("data").getInt("pressed"));
            assertEquals("Sony LIV", reply.getJSONObject("after").getString("open_app"));
            assertEquals(reply.toString(), ask(control, "keys", once, claude).toString());
            assertEquals(java.util.Arrays.asList(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT,
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_CENTER), pressed);
            assertEquals("invalid_value", code(ask(control, "keys", "{\"keys\":[\"down\",\"KEYCODE_POWER\"]}", claude)));
            assertEquals("a bad list presses nothing", 4, pressed.size());

            org.json.JSONObject scrolled = ask(control, "scroll", "{\"direction\":\"down\",\"steps\":20}", claude);
            assertTrue(scrolled.getJSONObject("data").getBoolean("reached_end"));
            assertEquals("rows 2 to 7", 5, scrolled.getJSONObject("data").getInt("moved"));
            assertFalse("the words stay on the projector", scrolled.toString().contains("Row"));

            // An app that shows nothing gets the keys, but Luma does not claim that they worked.
            Screen.onKey = key -> pressed.add(key);
            shadowOf(looks).setRootInActiveWindow(pageOf("com.google.android.youtube.tv"));
            assertEquals("sent_unconfirmed", ask(control, "keys", down, claude).getString("status"));
            assertTrue(ask(control, "scroll", "{\"direction\":\"up\"}", claude).getJSONObject("data").isNull("reached_end"));

            // The power menu: only Back and Home.
            pressed.clear();
            for (String system : new String[] {"android", "com.android.systemui"}) {
                shadowOf(looks).setRootInActiveWindow(rowOf(system, 0));
                assertEquals("power_menu_open", code(ask(control, "keys", "{\"keys\":[\"ok\"]}", claude)));
                assertEquals("power_menu_open", code(ask(control, "scroll", "{\"direction\":\"up\"}", claude)));
                assertEquals("power_menu_open", code(ask(control, "type", "{\"text\":\"a\"}", claude)));
            }
            assertEquals(0, pressed.size());
            shadowOf(looks).setRootInActiveWindow(rowOf("com.sonyliv", 0));
            assertEquals("needs_user", ask(control, "power-menu", "{}", other).getString("status"));
            assertEquals(java.util.Arrays.asList(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG), pressed);
            shadowOf(looks).setRootInActiveWindow(rowOf("maker.powermenu", 0));
            android.os.SystemClock.sleep(5000);
            assertEquals("an unknown menu", "power_menu_open", code(ask(control, "keys", "{\"keys\":[\"ok\"]}", claude)));
            assertEquals("back closes it", 1, ask(control, "keys", "{\"keys\":[\"back\"]}", claude).getJSONObject("data").getInt("pressed"));
            assertEquals(0, HomeAccess.powerMenuAt);
            ask(control, "power-menu", "{}", other);
            shadowOf(looks).setRootInActiveWindow(rowOf("com.sonyliv", 0));
            assertEquals("not shown yet", "power_menu_open", code(ask(control, "keys", "{\"keys\":[\"ok\"]}", claude)));
            android.os.SystemClock.sleep(2000);
            assertFalse("an ordinary app is back", ask(control, "keys", "{\"keys\":[\"ok\"]}", claude).has("error"));

            // OK that costs money, erases or weakens something stays with the owner. Arrows still work.
            pressed.clear();
            String[][] pages = { // App, selected item, another item, how many more, whether OK is refused.
                {"com.sonyliv", "Row 1", "Subscribe", "20", ""}, {"com.sonyliv", "Subscribe now", "Row 1", "20", "no"},
                {"com.sonyliv", "Yes", "Rent this film for ₹99?", "1", "no"}, {"com.sonyliv", "Play", "Episode 1", "1", ""},
                {"com.android.tv.settings", "Row 1", "Developer options", "20", "no"}, {"com.android.tv.settings", "Reset", "", "20", "no"},
                {"com.android.tv.settings", "Luma", "Accessibility", "20", "no"}, {"com.android.tv.settings", "Sleep", "Display", "3", ""},
                {"in.startv.hotstar", "Continue", "Enter your mobile number", "1", "no"}};
            for (String[] each : pages) {
                android.view.accessibility.AccessibilityNodeInfo page = pageOf(each[0]);
                android.view.accessibility.AccessibilityNodeInfo chosen = node(page, each[1], false, new ArrayList<>());
                chosen.setBoundsInScreen(new android.graphics.Rect(40, 300, 640, 360));
                chosen.setFocused(true);
                node(page, each[2], false, new ArrayList<>());
                for (int i = 0; i < Integer.parseInt(each[3]); i++) {
                    node(page, "Item " + i, false, new ArrayList<>());
                }
                shadowOf(looks).setRootInActiveWindow(page);
                org.json.JSONObject answer = ask(control, "keys", "{\"keys\":[\"down\",\"ok\"]}", claude);
                assertEquals(each[1] + " / " + each[2], each[4].isEmpty() ? 2 : 1, answer.getJSONObject("data").getInt("pressed"));
                assertEquals(each[1], !each[4].isEmpty(), answer.has("error"));
            }

            // Installing and permissions stay with the owner. So does a screen that Luma cannot see.
            pressed.clear();
            shadowOf(looks).setRootInActiveWindow(rowOf("com.google.android.packageinstaller", 0));
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "keys", "{\"keys\":[\"ok\"]}", claude)));
            shadowOf(looks).setRootInActiveWindow(null);
            assertEquals("busy", code(ask(control, "keys", "{\"keys\":[\"ok\"]}", claude)));
            connect(ScreenAccess.class, null);
            assertEquals("permission_missing", code(ask(control, "keys", "{\"keys\":[\"ok\"]}", claude)));
            assertEquals(0, pressed.size());

            assertEquals(null, control.run("sleep", new org.json.JSONObject(), claude, true));
            assertEquals(null, control.run("keys/../sleep", new org.json.JSONObject(), claude, true));
            phones.remove(phones.list().stream().filter(each -> each.name.equals("Claude (internet)")).findFirst().get());
            assertFalse("a new pairing starts without rights", phones.may(assistant("Claude (internet)"), true, Phones.Right.NAVIGATE));
        } finally {
            Screen.onKey = key -> { };
            connect(HomeAccess.class, null);
            connect(ScreenAccess.class, null);
            HomeAccess.powerMenuAt = 0;
        }
    }

    @Test
    @Config(shadows = {Screen.class, Node.class})
    public void assistantsTypeOnlyIntoOrdinaryFields() throws Exception {
        String claude = assistant("ChatGPT (internet)");
        Phones.get(app).allow("ChatGPT (internet)", Phones.Right.NAVIGATE, true);
        Control control = new Control(app, new Remote(app));
        ScreenAccess looks = Robolectric.setupService(ScreenAccess.class);
        String type = "{\"text\":\"sample\",\"submit\":true}";
        try {
            connect(ScreenAccess.class, looks);
            List<String> typed = new ArrayList<>();
            android.view.accessibility.AccessibilityNodeInfo page = pageOf("app.files"), name = node(page, "Folder name", true, typed);
            name.setPackageName("app.files");
            name.setFocused(true);
            shadowOf(looks).setRootInActiveWindow(page);
            org.json.JSONObject reply = ask(control, "type", type, claude);
            assertEquals(reply.toString(), "[=sample]", typed.toString());
            assertFalse("not repeated in the reply", reply.toString().contains("sample"));
            assertFalse(reply.getJSONObject("data").getBoolean("submitted"));

            typed.clear();
            name.setPassword(true);
            assertEquals("private_field", code(ask(control, "type", type, claude)));
            name.setPassword(false);
            name.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            assertEquals("private_field", code(ask(control, "type", type, claude)));
            name.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            name.setHintText("Card number");
            assertEquals("private_field", code(ask(control, "type", type, claude)));
            shadowOf(looks).setRootInActiveWindow(rowOf("app.files", 1));
            assertEquals("not_found", code(ask(control, "type", type, claude)));
            assertEquals("invalid_value", code(ask(control, "type", "{\"text\":\"" + "a".repeat(201) + "\"}", claude)));
            assertEquals(0, typed.size());

            android.view.inputmethod.EditorInfo box = new android.view.inputmethod.EditorInfo();
            box.packageName = "app.files";
            box.inputType = android.text.InputType.TYPE_CLASS_TEXT;
            assertEquals(SearchBox.Result.TYPED, SearchBox.checkField(box, "app.files"));
            assertEquals(SearchBox.Result.NO_BOX, SearchBox.checkField(box, "com.sonyliv"));
            box.inputType = android.text.InputType.TYPE_CLASS_PHONE;
            assertEquals(SearchBox.Result.PRIVATE, SearchBox.checkField(box, "app.files"));
            box.inputType = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
            assertEquals(SearchBox.Result.PRIVATE, SearchBox.checkField(box, "app.files"));
        } finally {
            connect(ScreenAccess.class, null);
        }
    }

    @Test
    public void assistantsChangeTheWallpaperSafely() throws Exception {
        String key = assistant("Claude and ChatGPT");
        Phones.get(app).allow("Claude and ChatGPT", Phones.Right.HOME, true);
        Control control = new Control(app, new Remote(app));
        List<String> asked = new ArrayList<>();
        byte[] picture;
        try (java.io.InputStream in = app.getResources().openRawResource(R.drawable.landscape)) {
            picture = in.readAllBytes();
        }
        Places.source = address -> {
            if (!address.contains("wikimedia.org")) { // Home of an earlier test may still look for its next place.
                asked.add(address);
            }
            return address.contains("page") ? "<html>".getBytes("UTF-8") : picture;
        };
        Places.lookup = host -> new java.net.InetAddress[] {java.net.InetAddress.getByName(
                host.equals("inside.example") ? "192.168.1.1" : host.equals("carrier.example") ? "100.64.0.9" : host.equals("v6.example") ? "fd00::1"
                : host.equals("self.example") ? "127.0.0.1" : host.matches("[\\d.]+") ? host : "93.184.216.34")};
        assertTrue(ask(control, "wallpaper", "{\"source\":\"next\",\"keep\":true}", key).getBoolean("ok"));
        String first = Places.name(app);
        assertTrue(Places.kept(app) && !Places.due(app));
        asked.clear();
        for (String bad : new String[] {"http://photos.example/a.jpg", "https://inside.example/a.jpg", "https://self.example/a.jpg",
                "https://carrier.example/a.jpg", "https://v6.example/a.jpg", "https://192.168.1.1/a.jpg", "https://169.254.1.1/a.jpg",
                "https://user:secret@photos.example/a.jpg", "file:///sdcard/a.jpg", "photos", "", "https://"}) {
            assertEquals(bad, "invalid_value", code(ask(control, "wallpaper", "{\"source\":\"url\",\"url\":\"" + bad + "\"}", key)));
        }
        assertEquals("nothing was asked for", "[]", asked.toString());
        assertEquals("invalid_value", code(ask(control, "wallpaper", "{\"source\":\"url\",\"url\":\"https://photos.example/page\"}", key)));
        assertEquals("the old photo stays", first, Places.name(app));
        org.json.JSONObject web = ask(control, "wallpaper",
                "{\"source\":\"url\",\"url\":\"https://photos.example/Om_Parvat.jpg?token=secret\",\"keep\":false}", key);
        assertEquals("Om Parvat", web.getJSONObject("after").getString("name"));
        assertFalse("the address is not stored", Apps.prefs(app).getAll().toString().contains("secret"));
        assertEquals(1408, Places.photo(app, 1280, 720).getWidth());
        assertFalse(Places.kept(app));
        String earlier = Places.name(app);
        java.io.ByteArrayOutputStream changed = new java.io.ByteArrayOutputStream();
        Bitmap plain = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        plain.eraseColor(0xFF203040);
        plain.compress(Bitmap.CompressFormat.JPEG, 80, changed);
        Places.Source before = Places.source;
        Places.source = address -> changed.toByteArray();
        ask(control, "wallpaper", "{\"source\":\"url\",\"url\":\"https://photos.example/Om_Parvat.jpg?token=secret\"}", key);
        assertFalse("a changed picture at the same address is new", earlier.equals(Places.name(app)));
        Places.source = before;
        org.json.JSONObject status = ask(control, "status", "{}", key).getJSONObject("data");
        assertEquals(3, status.getJSONObject("wallpaper").getJSONArray("saved").length());
        String id = status.getJSONObject("wallpaper").getJSONArray("saved").getJSONObject(2).getString("photo_id");
        assertTrue(ask(control, "wallpaper", "{\"source\":\"saved\",\"photo_id\":\"" + id + "\"}", key).getBoolean("ok"));
        assertEquals(first, Places.name(app));
        assertEquals("not_found", code(ask(control, "wallpaper", "{\"source\":\"saved\",\"photo_id\":\"../x\"}", key)));
        assertTrue(ask(control, "wallpaper", "{\"source\":\"current\",\"keep\":true}", key).getBoolean("ok"));
        assertTrue(Places.kept(app));
    }

    @Test
    public void assistantsGetTheWholePicture() throws Exception {
        String key = assistant("Claude (internet)");
        Control control = new Control(app, new Remote(app));
        org.json.JSONObject status = ask(control, "status", "{}", key).getJSONObject("data");
        assertEquals("[\"view\",\"play\"]", status.getJSONArray("rights").toString());
        for (String field : new String[] {"open_app", "playback", "volume_percent", "muted", "sound_output", "inputs", "active_input",
                "casting", "wifi", "connected_devices", "wallpaper", "power_menu_open", "apps"}) {
            assertTrue(field, status.has(field));
        }
        org.json.JSONArray all = ask(control, "capabilities", "{}", key).getJSONObject("data").getJSONArray("capabilities");
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject each = all.getJSONObject(i);
            assertTrue(each.toString(), each.getString("status").equals("available") ? each.has("tool") : each.has("reason"));
        }
        assertEquals(4, ask(control, "capabilities", "{\"area\":\"power\"}", key).getJSONObject("data").getJSONArray("capabilities").length());
        org.json.JSONObject volume = ask(control, "volume", "{\"percent\":40}", key);
        assertEquals("confirmed", volume.getString("status"));
        assertEquals(40, volume.getJSONObject("after").getInt("volume_percent"));
        assertEquals("invalid_value", code(ask(control, "volume", "{\"percent\":400}", key)));
        assertEquals("unsupported", ask(control, "sound", "{\"output_id\":\"x\"}", key).getString("status"));
        shadowOf(app.getSystemService(android.media.AudioManager.class)).setIsStreamMute(android.media.AudioManager.STREAM_MUSIC, true);
        assertEquals("confirmed", ask(control, "sound", "{\"muted\":true}", key).getString("status"));
        assertEquals("app_not_installed", code(ask(control, "open", "{\"target\":\"app.missing\"}", key)));
        shadowOf(app).clearNextStartedActivities();
        assertEquals("sent_unconfirmed", ask(control, "open", "{\"target\":\"com.sonyliv\"}", key).getString("status"));
        assertEquals("com.sonyliv", shadowOf(app).getNextStartedActivity().getComponent().getPackageName());
        for (String inside : new String[] {"bluetooth", "display", "brightness", "inputs"}) { // These have no page that opens.
            while (shadowOf(app).getNextStartedActivity() != null) { }
            assertTrue(ask(control, "open", "{\"target\":\"" + inside + "\"}", key).getString("message").contains(inside + " there"));
            assertEquals(android.provider.Settings.ACTION_SETTINGS, shadowOf(app).getNextStartedActivity().getAction());
        }
        ask(control, "open", "{\"target\":\"sound\"}", key);
        assertEquals("com.android.tv.settings", shadowOf(app).getNextStartedActivity().getComponent().getPackageName());
        ask(control, "open", "{\"target\":\"focus\"}", key);
        Intent page = shadowOf(app).getNextStartedActivity();
        assertEquals("jixin.intent.action.FOCUS_SETTINGS com.jixin.settings5", page.getAction() + " " + page.getPackage());
        String watch = "{\"id\":\"lqiN98z6Dak\",\"request_id\":\"same-request\"}";
        assertEquals("sent_unconfirmed", ask(control, "watch", watch, key).getString("status"));
        assertEquals("sent_unconfirmed", ask(control, "watch", watch, key).getString("status"));
        assertNotNull(shadowOf(app).getNextStartedActivity());
        assertNull("the same request opens it once", shadowOf(app).getNextStartedActivity());
        assertEquals("not_found", code(ask(control, "watch", "{\"id\":\"nonsense\"}", key)));
        assertEquals("sent_unconfirmed", ask(control, "search", "{\"app\":\"com.sonyliv\",\"text\":\"scam 1992\"}", key).getString("status"));
    }

    private static android.view.accessibility.AccessibilityNodeInfo add(android.view.accessibility.AccessibilityNodeInfo parent,
            String kind, String text, int left, int top, int right, int bottom) {
        android.view.accessibility.AccessibilityNodeInfo node = node(parent, text, false, new ArrayList<>());
        node.setClassName(kind);
        node.setClickable(false);
        node.setEnabled(true);
        node.setBoundsInScreen(new android.graphics.Rect(left, top, right, bottom));
        return node;
    }

    private static android.view.accessibility.AccessibilityNodeInfo row(android.view.accessibility.AccessibilityNodeInfo list,
            String title, String more, int left, int top) {
        android.view.accessibility.AccessibilityNodeInfo row = add(list, "android.widget.LinearLayout", "", left, top, left + 400, top + 80);
        row.setFocusable(true);
        row.setClickable(true);
        add(row, "android.widget.TextView", title, left + 10, top + 5, left + 300, top + 40);
        if (more != null) {
            add(row, "android.widget.TextView", more, left + 10, top + 42, left + 300, top + 75);
        }
        return row;
    }

    /** The nodes of the last recorded screen. The tree itself only hands out copies. */
    private static final List<android.view.accessibility.AccessibilityNodeInfo> recorded = new ArrayList<>();

    /**
     * A screen as this projector reported it on 27 December 2026, with rows left out. One line for each node, indented by
     * depth: class, view id, text, description, bounds and flags.
     */
    private static android.view.accessibility.AccessibilityNodeInfo screen(String name, String app) throws Exception {
        List<android.view.accessibility.AccessibilityNodeInfo> path = new ArrayList<>();
        recorded.clear();
        for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get("home/tests/screens/" + name + ".txt"))) {
            int depth = line.length() - line.stripLeading().length();
            String[] part = line.trim().split("\\|", -1), at = part[4].split("\\D+");
            android.view.accessibility.AccessibilityNodeInfo node = add(depth == 0 ? null : path.get(depth - 1), "android.view." + part[0],
                    part[2], Integer.parseInt(at[1]), Integer.parseInt(at[2]), Integer.parseInt(at[3]), Integer.parseInt(at[4]));
            node.setPackageName(app);
            node.setViewIdResourceName(part[1].isEmpty() ? null : app + ":id/" + part[1]);
            node.setContentDescription(part[3].isEmpty() ? null : part[3]);
            node.setClickable(part[5].contains("c"));
            node.setFocusable(part[5].contains("f"));
            node.setFocused(part[5].contains("F"));
            node.setScrollable(part[5].contains("s"));
            node.setCheckable(part[5].contains("k"));
            node.setChecked(part[5].contains("K"));
            path.subList(depth, path.size()).clear();
            path.add(node);
            recorded.add(node);
        }
        return path.get(0);
    }

    private static String labels(ScreenReader page) throws Exception {
        StringBuilder labels = new StringBuilder();
        org.json.JSONArray options = page.options();
        for (int i = 0; i < options.length(); i++) {
            labels.append(i == 0 ? "" : ", ").append(options.getJSONObject(i).get("label"));
        }
        return labels.toString();
    }

    @Test
    public void theProjectorsOwnScreensAreRead() throws Exception {
        ScreenReader page = new ScreenReader(screen("settings", "com.jixin.settings5"), 1280, 720);
        assertEquals("the names under the tiles", "Network, Bluetooth, Input Source, Google Account, Projection Mode, Focus And Trapezoid, "
                + "Manual Keystone Correction, Screen Zoom, Language, Reset", labels(page));
        org.json.JSONObject focused = page.focused();
        assertEquals("Manual Keystone Correction", focused.getString("label"));
        assertEquals("[2,3]", "[" + focused.getInt("row") + "," + focused.getInt("column") + "]");
        assertEquals("display", focused.getString("in"));
        assertTrue(page.lists().toString().contains("\"label\":\"System Configurations\""));
        org.json.JSONObject named = page.about("Settings");
        assertEquals("Settings", named.getString("screen"));
        assertEquals("the page has no title of its own", "window_title", named.getString("screen_name_from"));
        assertEquals("high", named.getString("confidence"));

        // The long name of the selected tile has moved over its neighbour's, which Android then leaves out.
        page = new ScreenReader(screen("settings-moved", "com.jixin.settings5"), 1280, 720);
        assertEquals("Manual Keystone Correction", page.focused().getString("label"));
        assertTrue(labels(page), labels(page).contains("Projection Mode, null, Manual Keystone Correction, Screen Zoom"));
        assertTrue(page.lacksNames());

        android.view.accessibility.AccessibilityNodeInfo about = pageOf("com.jixin.settings5");
        row(about, "Serial Number", "AB12CD34", 40, 100);
        assertFalse(new ScreenReader(about, 1280, 720).options().toString().contains("AB12"));

        page = new ScreenReader(screen("focus", "com.jixin.settings5"), 1280, 720);
        assertEquals("Automatic Focus, Auto Keystone", labels(page));
        assertEquals("Focus And Trapezoid", page.about(null).getString("screen"));
        assertFalse("the app does not say whether it is on", page.options().toString().contains("checked"));

        page = new ScreenReader(screen("bluetooth", "com.jixin.btspeaker"), 1280, 720);
        assertEquals("Device Scan, Speaker", labels(page));
        assertEquals("Connected", page.options().getJSONObject(1).getString("detail"));
        assertEquals("Bluetooth", page.about(null).getString("screen"));

        page = new ScreenReader(screen("wifi", "com.android.tv.settings"), 1280, 720);
        assertEquals("Wi-Fi, Home network,Connected,Wifi three bars.,Secure network", labels(page));
        assertEquals("Network & Internet", page.about(null).getString("screen"));
        assertTrue(page.focused().getBoolean("checked"));
        assertFalse("the row already says it all", page.options().getJSONObject(1).has("detail"));

        // Sony LIV names only the selected film. The others are pictures.
        page = new ScreenReader(screen("sonyliv", "com.sonyliv"), 1280, 720);
        assertEquals("Play Now, Indian Idol - Legends Return, Play Now, null, null", labels(page));
        assertEquals("medium", page.about(null).getString("confidence"));
        assertEquals("[\"Some items have no name.\",\"Several items have the same name.\"]", page.about(null).getJSONArray("limits").toString());
        assertEquals("trending-in-india-today", page.elements().getJSONObject(4).getString("in"));

        assertTrue(new ScreenReader(screen("youtube", "com.google.android.youtube.tv"), 1280, 720).saysNothing());
        for (String each : new String[] {"settings", "focus", "bluetooth", "wifi", "sonyliv", "youtube"}) {
            assertFalse(each, SearchBox.asksPrivate(screen(each, "x")));
        }
    }

    @Test
    @Config(shadows = {Screen.class, Node.class})
    public void anAssistantReadsTheScreenOnlyWhenAllowed() throws Exception {
        String claude = assistant("Claude (internet)"), phone = assistant("Guest");
        Control control = new Control(app, new Remote(app));
        ScreenAccess looks = Robolectric.setupService(ScreenAccess.class);
        try {
            android.view.accessibility.AccessibilityNodeInfo page = pageOf("com.jixin.settings5");
            android.view.accessibility.AccessibilityNodeInfo title = add(page, "android.widget.TextView", "Projection", 40, 20, 400, 80);
            title.setViewIdResourceName("com.jixin.settings5:id/decor_title");
            android.view.accessibility.AccessibilityNodeInfo list = add(page, "androidx.recyclerview.widget.RecyclerView", "", 0, 100, 1280, 700);
            list.setFocusable(true);
            list.setScrollable(true);
            list.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            row(list, "Zoom", "100%", 40, 300);
            android.view.accessibility.AccessibilityNodeInfo auto = row(list, "Auto Keystone", null, 40, 110);
            android.view.accessibility.AccessibilityNodeInfo tick = add(auto, "android.widget.Switch", "", 380, 120, 430, 180);
            tick.setClickable(true);
            tick.setCheckable(true);
            tick.setChecked(true);
            android.view.accessibility.AccessibilityNodeInfo manual = row(list, "Manual Keystone", null, 500, 112);
            row(list, "Account", "someone@example.com, +91 98765 43210, 2019-2024", 500, 300).setEnabled(false);

            connect(ScreenAccess.class, looks);
            shadowOf(looks).setRootInActiveWindow(page);
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "screen", "{}", claude)));
            assertEquals("a phone never gets the words", "not_allowed_for_this_assistant",
                    code(control.run("screen", new org.json.JSONObject(), phone, false)));
            Phones.get(app).allow("Claude (internet)", Phones.Right.SEE, true);

            org.json.JSONObject reply = ask(control, "screen", "{}", claude), data = reply.getJSONObject("data");
            assertEquals("confirmed", reply.getString("status"));
            assertEquals("Projection", data.getString("screen"));
            assertTrue("nothing is selected, and Luma says so", data.isNull("focused"));
            assertEquals("low", data.getString("confidence"));
            assertEquals("focus_unknown", code(ask(control, "screen", "{\"part\":\"focused\"}", claude)));

            manual.setFocused(true);
            data = ask(control, "screen", "{}", claude).getJSONObject("data");
            assertEquals("Manual Keystone", data.getString("focused"));
            assertEquals("high", data.getString("confidence"));
            assertFalse(data.has("dialog"));
            org.json.JSONArray all = data.getJSONArray("elements");
            assertEquals("the list and the switch are no choices of their own", 4, all.length());
            assertEquals("{\"number\":1,\"id\":\"auto-keystone\",\"label\":\"Auto Keystone\",\"checked\":true,\"row\":1,\"column\":1,"
                    + "\"bounds\":[40,110,440,190],\"kind\":\"switch\",\"in\":\"projection\",\"actions\":[\"click\",\"focus\"]}", all.get(0).toString());
            assertTrue(all.getJSONObject(1).getBoolean("focused"));
            assertEquals(2, all.getJSONObject(1).getInt("column"));
            assertEquals("Zoom 100%", all.getJSONObject(2).getString("label") + " " + all.getJSONObject(2).getString("detail"));
            assertFalse(all.getJSONObject(3).getBoolean("enabled"));
            assertEquals("[email removed], [number removed], 2019-2024", all.getJSONObject(3).getString("detail"));
            assertTrue(data.getJSONArray("lists").getJSONObject(0).getBoolean("more_after"));
            assertFalse(data.getJSONArray("lists").getJSONObject(0).getBoolean("more_before"));

            data = ask(control, "screen", "{\"part\":\"options\"}", claude).getJSONObject("data");
            assertEquals("{\"number\":2,\"id\":\"manual-keystone\",\"label\":\"Manual Keystone\",\"focused\":true}",
                    data.getJSONArray("options").get(1).toString());
            assertFalse(data.has("elements"));
            assertEquals("Manual Keystone", ask(control, "screen", "{\"part\":\"focused\"}", claude).getJSONObject("data")
                    .getJSONObject("focused").getString("label"));
            assertEquals("invalid_value", code(ask(control, "screen", "{\"part\":\"tree\"}", claude)));

            // Two selected items, or a whole page that says it is selected, are not an answer.
            auto.setFocused(true);
            assertEquals("focus_unknown", code(ask(control, "screen", "{\"part\":\"focused\"}", claude)));
            auto.setFocused(false);

            // The activity is the last window of this app, and not a menu inside it.
            for (String[] each : new String[][] {{"com.jixin.settings5", "com.jixin.settings5.Main"}, {"com.jixin.settings5", "android.widget.ListView"}}) {
                AccessibilityEvent event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
                event.setPackageName(each[0]);
                event.setClassName(each[1]);
                looks.onAccessibilityEvent(event);
            }
            assertEquals("com.jixin.settings5.Main", ask(control, "screen", "{}", claude).getJSONObject("data").getString("activity"));

            // What was typed stays private, and so do whole pages that ask for something private.
            android.view.accessibility.AccessibilityNodeInfo field = add(page, "android.widget.EditText", "my own words", 40, 500, 440, 560);
            field.setEditable(true);
            field.setFocusable(true);
            field.setHintText("Search");
            reply = ask(control, "screen", "{}", claude);
            assertTrue(reply.toString().contains("\"Search\"") && reply.toString().contains("text_field"));
            assertFalse(reply.toString().contains("my own words"));
            field.setPassword(true);
            assertEquals("private_page", code(ask(control, "screen", "{}", claude)));
            assertFalse(ask(control, "screen", "{}", claude).toString().contains("Keystone"));
            field.setPassword(false);
            field.setHintText("Email");
            assertEquals("private_page", code(ask(control, "screen", "{}", claude)));
            android.view.accessibility.AccessibilityNodeInfo pad = pageOf("com.sonyliv");
            add(pad, "android.widget.TextView", "Enter your 4-digit PIN", 40, 20, 400, 80);
            row(pad, "1", null, 40, 300);
            shadowOf(looks).setRootInActiveWindow(pad);
            assertEquals("private_page", code(ask(control, "screen", "{}", claude)));
            String[][] signIns = {{"Your activation code", "A1B2C3"}, {"Use code ABC123 to sign in"}, {"Go to primevideo.com/mytv and enter: a1b2c3"},
                    {"Scan the QR code to log in"}, {"Sign in", "On your phone, open sonyliv.com/activate", "K7PQ2"}, {"Log in to Hotstar", "Your code", "9XK2"}};
            for (String[] each : signIns) {
                android.view.accessibility.AccessibilityNodeInfo signIn = pageOf("com.sonyliv");
                for (int i = 0; i < each.length; i++) {
                    add(signIn, "android.widget.TextView", each[i], 40, 20 + 60 * i, 900, 70 + 60 * i);
                }
                row(signIn, "Get a new one", null, 40, 500);
                shadowOf(looks).setRootInActiveWindow(signIn);
                reply = ask(control, "screen", "{}", claude);
                assertEquals(each[0], "private_page", code(reply));
                assertFalse(reply.toString().contains(each[each.length - 1]));
            }
            android.view.accessibility.AccessibilityNodeInfo plain = pageOf("com.android.tv.settings"); // Only mentions them.
            for (String each : new String[] {"Accounts & sign in", "Bluetooth", "Open source licences", "Source Code", "Scan for channels", "Go to sleep"}) {
                row(plain, each, null, 40, 100 + plain.getChildCount() * 90);
            }
            shadowOf(looks).setRootInActiveWindow(plain);
            assertEquals("confirmed", ask(control, "screen", "{}", claude).getString("status"));
            shadowOf(looks).setRootInActiveWindow(rowOf("com.android.systemui", 3));
            reply = ask(control, "screen", "{}", claude);
            assertEquals("private_page", code(reply));
            assertFalse(reply.toString().contains("Row 3"));

            // YouTube draws its own screen, and says that everything is one selected item without a name.
            android.view.accessibility.AccessibilityNodeInfo drawn = pageOf("com.google.android.youtube.tv");
            drawn.setFocused(true);
            shadowOf(looks).setRootInActiveWindow(drawn);
            reply = ask(control, "screen", "{}", claude);
            assertEquals("unsupported", reply.getString("status"));
            assertEquals("YouTube", reply.getJSONObject("data").getString("app"));
            shadowOf(looks).setRootInActiveWindow(null);
            assertEquals("busy", code(ask(control, "screen", "{}", claude)));

            // A long page keeps the part around the selection.
            android.view.accessibility.AccessibilityNodeInfo many = pageOf("com.sonyliv");
            for (int i = 0; i < 100; i++) {
                row(many, "Film " + i, null, (i % 3) * 420, (i / 3) * 21).setFocused(i == 90);
            }
            shadowOf(looks).setRootInActiveWindow(many);
            data = ask(control, "screen", "{\"part\":\"options\"}", claude).getJSONObject("data");
            assertEquals(60, data.getJSONArray("options").length());
            assertEquals("Film 90", data.getString("focused"));
            assertTrue(data.getJSONArray("limits").toString().contains("more items"));

            // Luma's own page with the codes.
            HomeActivity home = open().get();
            press(home, "Connections");
            settle();
            shadowOf(looks).setRootInActiveWindow(rowOf(app.getPackageName(), 1));
            assertEquals("private_page", code(ask(control, "screen", "{}", claude)));

            connect(ScreenAccess.class, null);
            assertEquals("permission_missing", code(ask(control, "screen", "{}", claude)));
            Phones.get(app).remove(Phones.get(app).list().stream().filter(each -> each.name.equals("Claude (internet)")).findFirst().get());
            assertFalse(Phones.get(app).allowed("Claude (internet)", Phones.Right.SEE));
        } finally {
            connect(ScreenAccess.class, null);
        }
    }

    /** The projector's settings as recorded, which follow the arrows and open pages like the real ones. */
    private final class Menus {
        final ScreenAccess looks;
        final List<Integer> pressed = new ArrayList<>();
        final java.util.Map<String, String> opens = new java.util.HashMap<>();
        boolean followsFocus;
        android.view.accessibility.AccessibilityNodeInfo page;
        String shown;

        Menus(ScreenAccess looks) {
            this.looks = looks;
            opens.put("Focus And Trapezoid", "focus");
        }

        void show(String name) throws Exception {
            shown = name;
            recorded.clear();
            page = name.equals("drawn") ? pageOf("com.jixin.settings5") : screen(name, "com.jixin.settings5");
            for (android.view.accessibility.AccessibilityNodeInfo node : recorded) {
                shadowOf(node).setOnPerformActionListener((action, args) -> {
                    if (followsFocus && action == android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS) {
                        select(node);
                    }
                    return true;
                });
            }
            shadowOf(looks).setRootInActiveWindow(page);
        }

        void select(android.view.accessibility.AccessibilityNodeInfo chosen) {
            for (android.view.accessibility.AccessibilityNodeInfo node : recorded) {
                node.setFocused(node == chosen);
            }
        }

        String selected() throws Exception {
            org.json.JSONObject focused = new ScreenReader(page, 1280, 720).focused();
            return focused == null ? "" : focused.getString("label");
        }

        void key(int key) {
            pressed.add(key);
            try {
                if (key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_CENTER) {
                    String next = opens.get(selected());
                    if (next != null && next.equals("switch")) {
                        recorded.stream().filter(node -> node.isCheckable()).forEach(node -> node.setChecked(!node.isChecked()));
                    } else if (next != null) {
                        show(next);
                    }
                    return;
                }
                android.graphics.Rect from = new android.graphics.Rect(), to = new android.graphics.Rect();
                android.view.accessibility.AccessibilityNodeInfo best = null;
                long near = Long.MAX_VALUE;
                page.findFocus(1).getBoundsInScreen(from);
                for (android.view.accessibility.AccessibilityNodeInfo node : recorded) {
                    node.getBoundsInScreen(to);
                    int x = to.centerX() - from.centerX(), y = to.centerY() - from.centerY();
                    boolean ahead = key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN ? y > 20
                            : key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_UP ? y < -20
                            : Math.abs(y) <= 20 && (key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT ? x > 0 : x < 0);
                    long far = (long) y * y * 100 + (long) x * x;
                    if (node.isFocusable() && node.isClickable() && ahead && far < near) {
                        near = far;
                        best = node;
                    }
                }
                if (best != null) {
                    select(best);
                }
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        long oks() {
            return pressed.stream().filter(key -> key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_CENTER).count();
        }
    }

    @Test
    @Config(shadows = {Screen.class, Node.class})
    public void anAssistantGoesToASettingByItsName() throws Exception {
        String claude = assistant("Claude (internet)");
        Remote remote = new Remote(app);
        Control control = new Control(app, remote);
        ScreenAccess looks = Robolectric.setupService(ScreenAccess.class);
        Menus menus = new Menus(looks);
        Screen.onKey = menus::key;
        try {
            connect(HomeAccess.class, Robolectric.setupService(HomeAccess.class));
            connect(ScreenAccess.class, looks);
            menus.show("settings");

            // It moves and tells what is on screen, so it needs both rights.
            String zoom = "{\"path\":[\"Screen Zoom\"],\"press\":false}";
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "go", zoom, claude)));
            Phones.get(app).allow("Claude (internet)", Phones.Right.NAVIGATE, true);
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "go", zoom, claude)));
            assertEquals("not_allowed_for_this_assistant", code(ask(control, "verify", "{\"screen\":\"x\"}", claude)));
            Phones.get(app).allow("Claude (internet)", Phones.Right.SEE, true);
            assertEquals(0, menus.pressed.size());

            // Only selecting, by arrows when the app does not follow, and at once when it does.
            org.json.JSONObject reply = ask(control, "go", zoom, claude);
            assertEquals(reply.toString(), "confirmed", reply.getString("status"));
            assertEquals("Screen Zoom", menus.selected());
            assertEquals("[\"Screen Zoom\"]", reply.getJSONObject("data").getJSONArray("chosen").toString());
            assertEquals("one step to the right", 1, menus.pressed.size());
            assertEquals("confirmed", ask(control, "go", "{\"path\":[\"language\"],\"press\":false}", claude).getString("status"));
            assertEquals("Language", menus.selected());
            assertEquals(0, menus.oks());
            menus.followsFocus = true;
            menus.pressed.clear();
            assertEquals("confirmed", ask(control, "go", "{\"path\":[\"input source\"],\"press\":false}", claude).getString("status"));
            assertEquals("Input Source", menus.selected());
            assertEquals("no arrows needed", 0, menus.pressed.size());

            // Through a menu, OK once for each name. Reset on the same page no longer blocks its neighbours.
            menus.opens.put("Auto Keystone", "drawn");
            reply = ask(control, "go", "{\"path\":[\"Focus and Trapezoid\",\"Auto Keystone\"]}", claude);
            assertEquals(reply.toString(), "confirmed", reply.getString("status"));
            assertEquals("[\"Focus And Trapezoid\",\"Auto Keystone\"]", reply.getJSONObject("data").getJSONArray("chosen").toString());
            assertTrue(reply.getString("message").contains("cannot read it"));
            assertEquals(2, menus.oks());
            menus.show("settings");
            menus.opens.put("Manual Keystone Correction", "drawn");
            menus.pressed.clear();
            String keystone = "{\"path\":[\"manual keystone\"],\"request_id\":\"same-request\"}";
            assertTrue(ask(control, "go", keystone, claude).getBoolean("ok"));
            assertEquals("drawn", menus.shown);
            ask(control, "go", keystone, claude);
            assertEquals("the same request presses OK once", 1, menus.oks());

            // Sensitive rows stay with the owner, and are selected at most.
            menus.pressed.clear();
            for (String owner : new String[] {"Reset", "Google Account", "Input Source", "Language"}) {
                menus.show("settings");
                reply = ask(control, "go", "{\"path\":[\"" + owner + "\"]}", claude);
                assertEquals(owner, "not_allowed_for_this_assistant", code(reply));
                assertEquals(owner, menus.selected());
                assertEquals("settings", menus.shown);
            }
            menus.show("wifi");
            assertEquals("Wi-Fi off cuts the connection", "not_allowed_for_this_assistant", code(ask(control, "go", "{\"path\":[\"Wi-Fi\"]}", claude)));
            assertEquals("so does another network", "not_allowed_for_this_assistant", code(ask(control, "go", "{\"path\":[\"Home network\"]}", claude)));
            assertEquals(0, menus.oks());

            // OK without any effect is not a success, and is not pressed again.
            menus.show("settings");
            reply = ask(control, "go", "{\"path\":[\"Bluetooth\"]}", claude);
            assertEquals("sent_unconfirmed", reply.getString("status"));
            assertEquals("not_opened", code(ask(control, "go", "{\"path\":[\"Bluetooth\",\"Speaker\"]}", claude)));
            assertEquals(2, menus.oks());

            // Not there, several, a number, and a place that Luma cannot read.
            menus.pressed.clear();
            reply = ask(control, "go", "{\"path\":[\"Brightness\"]}", claude);
            assertEquals("not_found", code(reply));
            assertTrue("it ends", menus.pressed.size() < 12);
            reply = ask(control, "go", "{\"path\":[\"o\"]}", claude);
            assertEquals("no part of a word", "not_found", code(reply));
            menus.show("sonyliv");
            reply = ask(control, "go", "{\"path\":[\"Play Now\"]}", claude);
            assertEquals("ambiguous", code(reply));
            assertEquals("[\"#1 Play Now\",\"#3 Play Now\"]", reply.getJSONObject("data").getJSONArray("matches").toString());
            assertTrue(ask(control, "go", "{\"path\":[\"#3\"],\"press\":false}", claude).getBoolean("ok"));
            assertEquals("Play Now", menus.selected());
            menus.show("drawn");
            assertEquals("unsupported_by_app", code(ask(control, "go", zoom, claude)));
            for (String bad : new String[] {"{}", "{\"path\":[]}", "{\"path\":[\" \"]}", "{\"path\":[1,2,3,4,5,6,7]}"}) {
                assertEquals("invalid_value", code(ask(control, "go", bad, claude)));
            }

            // Further down a list, and in one that goes round for ever.
            int[] at = {4, 0};
            boolean[] round = {false};
            Screen.onKey = key -> {
                at[1]++;
                at[0] += key == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN ? 1 : -1;
                at[0] = round[0] ? Math.floorMod(at[0], 8) : Math.max(0, Math.min(7, at[0]));
                shadowOf(looks).setRootInActiveWindow(rowOf("com.sonyliv", at[0]));
            };
            shadowOf(looks).setRootInActiveWindow(rowOf("com.sonyliv", 4));
            assertTrue(ask(control, "go", "{\"path\":[\"Row 6\"],\"press\":false}", claude).getBoolean("ok"));
            assertEquals(2, at[1]);
            assertTrue("above", ask(control, "go", "{\"path\":[\"Row 2\"],\"press\":false}", claude).getBoolean("ok"));
            assertEquals(2, at[0]);
            round[0] = true;
            at[1] = 0;
            assertEquals("not_found", code(ask(control, "go", "{\"path\":[\"Row 9\"]}", claude)));
            assertTrue("once round each way", at[1] <= 18);

            // Settings opened from another settings page is confirmed by its class, because the app stays the same.
            ComponentName sound = new ComponentName("com.android.tv.settings", "com.android.tv.settings.device.displaysound.DisplaySoundActivity");
            packages.addActivityIfNotPresent(sound);
            shadowOf(looks).setRootInActiveWindow(screen("wifi", "com.android.tv.settings"));
            assertEquals("sent_unconfirmed", ask(control, "open", "{\"target\":\"sound\"}", claude).getString("status"));
            assertEquals("not_opened", code(ask(control, "go", "{\"start\":\"sound\",\"path\":[\"Wi-Fi\"]}", claude)));
            AccessibilityEvent opened = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            opened.setPackageName(sound.getPackageName());
            opened.setClassName(sound.getClassName());
            looks.onAccessibilityEvent(opened);
            reply = ask(control, "open", "{\"target\":\"sound\"}", claude);
            assertEquals("The projector opened its sound settings.", reply.getString("message"));

            // A key from a phone ends the walk, and so does Stop.
            menus.followsFocus = false;
            menus.show("settings");
            Screen.onKey = key -> {
                menus.key(key);
                remote.presses++;
            };
            assertEquals("interrupted", code(ask(control, "go", "{\"path\":[\"Reset\"]}", claude)));
            menus.show("settings");
            org.json.JSONObject[] stopped = {null};
            Screen.onKey = key -> {
                menus.key(key);
                try {
                    stopped[0] = control.run("stop", new org.json.JSONObject(), claude, true);
                } catch (org.json.JSONException e) {
                    throw new AssertionError(e);
                }
            };
            assertEquals("stopped", code(ask(control, "go", "{\"path\":[\"Reset\"]}", claude)));
            assertNotNull(stopped[0]);
            Screen.onKey = menus::key;
            assertTrue("the next one runs again", ask(control, "go", zoom, claude).getBoolean("ok"));

            // A switch says what it became.
            menus.show("focus");
            menus.followsFocus = true;
            for (android.view.accessibility.AccessibilityNodeInfo node : recorded) {
                node.setCheckable(node.getText().toString().equals("Auto Keystone"));
            }
            menus.opens.put("Auto Keystone", "switch");
            reply = ask(control, "go", "{\"path\":[\"Auto Keystone\"]}", claude);
            assertEquals("Auto Keystone is now on.", reply.getString("message"));

            // Checking without pressing.
            menus.pressed.clear();
            assertTrue(ask(control, "verify", "{\"screen\":\"focus and trapezoid\",\"focused\":\"Auto Keystone\",\"option\":\"Automatic Focus\"}", claude).getBoolean("ok"));
            reply = ask(control, "verify", "{\"screen\":\"Bluetooth\",\"focused\":\"Auto Keystone\"}", claude);
            assertEquals("[\"screen\"]", reply.getJSONObject("data").getJSONArray("not_as_expected").toString());
            assertEquals("invalid_value", code(ask(control, "verify", "{}", claude)));
            assertEquals(0, menus.pressed.size());
        } finally {
            Screen.onKey = key -> { };
            connect(HomeAccess.class, null);
            connect(ScreenAccess.class, null);
        }
    }

    @Test
    public void okInSettingsIsJudgedByTheSelectedRow() throws Exception {
        String[][] pages = { // Title, selected row, another row, whether OK stays with the owner.
            {"Settings", "Display", "Reset", ""}, {"Reset", "Display", "Sound", "no"}, {"Settings", "Factory reset", "Display", "no"},
            {"Erase all data?", "Cancel", "Continue", "no"}, {"Settings", "Yes", "Erase", "no"}, {"Settings", "OK", "Sound", ""},
            {"Are you sure?", "Yes", "No", "no"}, {"Settings", "", "Reset", "no"}, {"Settings", "Accounts & sign in", "Sound", "no"},
            {"About", "Android TV OS build", "Status", "no"}, {"Settings", "Developer options", "Sound", "no"},
            {"Settings", "Power off", "Sound", "no"}, {"Luma", "Permissions", "Open", "no"}, {"Luma", "Open", "Uninstall", ""}};
        for (String[] each : pages) {
            android.view.accessibility.AccessibilityNodeInfo page = pageOf("com.android.tv.settings");
            page.setClickable(false);
            add(page, "android.widget.TextView", each[0], 40, 20, 400, 80);
            android.view.accessibility.AccessibilityNodeInfo chosen = row(page, each[1], null, 40, 200);
            row(page, each[2], null, 40, 300);
            chosen.setFocused(true);
            assertEquals(each[0] + " / " + each[1], !each[3].isEmpty(), SearchBox.needsOwner(page, chosen, new ScreenReader(page, 1280, 720)));
        }
        java.util.Locale before = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(new java.util.Locale("hi", "IN"));
            android.view.accessibility.AccessibilityNodeInfo page = screen("settings", "com.jixin.settings5");
            assertTrue("the risky words are English", SearchBox.needsOwner(page, null, new ScreenReader(page, 1280, 720)));
        } finally {
            java.util.Locale.setDefault(before);
        }
    }

    @Test
    public void theOwnerSwitchesRightsOnUnderPhones() throws Exception {
        assistant("Claude (internet)");
        assistant("Guest");
        HomeActivity home = open().get();
        press(home, "Connections");
        settle();
        press(home, "Added connections (2)");
        settle();
        assertTrue("an assistant with arrows cannot choose here", HomeActivity.showsPhones());
        press(home, "Claude (internet)");
        settle();
        picture(home, "assistant-rights");
        press(home, "Arrows and typing: off");
        assertTrue(Phones.get(app).allowed("Claude (internet)", Phones.Right.NAVIGATE));
        assertFalse(Phones.get(app).allowed("Claude (internet)", Phones.Right.HOME));
        assertFalse("each switch is its own", Phones.get(app).allowed("Claude (internet)", Phones.Right.SEE));
        press(home, "Reading the screen: off");
        assertTrue(Phones.get(app).allowed("Claude (internet)", Phones.Right.SEE));
        press(home, "Wallpaper: off");
        assertTrue(Phones.get(app).allowed("Claude (internet)", Phones.Right.HOME));
        press(home, "Arrows and typing: on");
        assertFalse(Phones.get(app).allowed("Claude (internet)", Phones.Right.NAVIGATE));
        press(home, "Keep it");
        press(home, "Guest");
        settle();
        try {
            press(home, "Arrows and typing: off");
            throw new IllegalStateException("a phone has no such switches");
        } catch (AssertionError e) {
            // As it should be.
        }
    }

    /** Stands in for the Luma Mac app. Its replies come from `answers`, one for each command. */
    private static final class FakeMac {
        final java.security.KeyPair pair;
        final java.util.concurrent.BlockingQueue<org.json.JSONObject> commands = new java.util.concurrent.LinkedBlockingQueue<>();
        String id, session = "";
        byte[] key;
        long seq = 1;

        FakeMac() throws Exception {
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
            generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            pair = generator.generateKeyPair();
        }

        String[] add(int port, String code) throws Exception {
            java.util.Base64.Encoder text = java.util.Base64.getEncoder();
            byte[] own = pair.getPublic().getEncoded();
            org.json.JSONObject hello = new org.json.JSONObject(phone(port, "POST", "/mac/hello", null,
                    new org.json.JSONObject().put("public", text.encodeToString(own)).toString(), null)[1]);
            id = hello.getString("id");
            byte[] theirs = java.util.Base64.getDecoder().decode(hello.getString("public"));
            javax.crypto.KeyAgreement agreement = javax.crypto.KeyAgreement.getInstance("ECDH");
            agreement.init(pair.getPrivate());
            agreement.doPhase(java.security.KeyFactory.getInstance("EC")
                    .generatePublic(new java.security.spec.X509EncodedKeySpec(theirs)), true);
            key = MacLink.derive(agreement.generateSecret(), own, theirs);
            return phone(port, "POST", "/mac/pair", null, new org.json.JSONObject().put("id", id).put("name", "Owner's MacBook")
                    .put("proof", MacLink.sign(key, "mac:" + code)).toString(), null);
        }

        org.json.JSONObject message(org.json.JSONObject state, org.json.JSONObject result) throws Exception {
            String text = new org.json.JSONObject().put("seq", ++seq).put("session", session).put("state", state)
                    .put("result", result).toString();
            return new org.json.JSONObject().put("mac", id).put("p", text).put("s", MacLink.sign(key, "mac>" + text));
        }

        /** Asks once and checks the signature. */
        org.json.JSONObject ask(MacLink link, org.json.JSONObject state, org.json.JSONObject result) throws Exception {
            org.json.JSONObject sealed = link.exchange(message(state, result));
            assertEquals(MacLink.sign(key, "luma>" + sealed.getString("p")), sealed.getString("s"));
            org.json.JSONObject answer = new org.json.JSONObject(sealed.getString("p"));
            assertEquals(seq, answer.getLong("seq"));
            session = answer.getString("session");
            return answer;
        }

        /** Waits for one command, answers it, and keeps asking until the test ends. */
        Thread serve(MacLink link, org.json.JSONObject... answers) {
            Thread thread = new Thread(() -> {
                try {
                    org.json.JSONObject state = new org.json.JSONObject("{\"allowed\":true,\"trusted\":true}"), result = null;
                    for (int next = 0; !Thread.currentThread().isInterrupted(); ) {
                        org.json.JSONObject command = ask(link, state, result).optJSONObject("command");
                        result = null;
                        if (command != null) {
                            commands.add(command);
                            result = answers[next++].put("id", command.getString("id"));
                            state.put("casting", result.optString("casting"));
                        }
                    }
                } catch (Exception e) {
                    // The test ended, or fails on what it is missing.
                }
            });
            thread.setDaemon(true);
            thread.start();
            return thread;
        }
    }

    private org.json.JSONObject cast(PhoneServer server, String key, String body) throws Exception {
        java.util.concurrent.FutureTask<String> call = new java.util.concurrent.FutureTask<>(
                () -> server.answerAway("POST", "/control/cast", key, body).body);
        new Thread(call).start();
        while (!call.isDone()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
            Thread.sleep(10);
        }
        return new org.json.JSONObject(call.get());
    }

    @Test
    public void anAllowedAssistantCastsTheMac() throws Exception {
        java.lang.reflect.Field instance = MacLink.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, null);
        HomeActivity home = open().get();
        Thread serving = null;
        try (PhoneServer server = new PhoneServer(app, 0)) {
            server.start();
            String key = assistant("Claude (internet)"), phone = assistant("Guest");
            assertEquals("not_allowed_for_this_assistant", code(cast(server, key, "{\"action\":\"start\"}")));
            Phones.get(app).allow("Claude (internet)", Phones.Right.CAST, true);
            assertFalse("a copied phone key cannot cast", Phones.get(app).may(phone, false, Phones.Right.CAST));
            assertEquals("mac_not_added", code(cast(server, key, "{\"action\":\"start\"}")));

            FakeMac mac = new FakeMac();
            assertEquals("no code on screen", "403", mac.add(server.port(), "000000")[0]);
            press(home, "Connections");
            settle();
            String code = codeOnScreen(home).replace(" ", "");
            assertEquals("wrong code", "403", mac.add(server.port(), code.equals("111111") ? "222222" : "111111")[0]);
            String[] added = mac.add(server.port(), code);
            assertEquals("200", added[0]);
            assertEquals("Luma knows the code too", MacLink.sign(mac.key, "luma:" + code), new org.json.JSONObject(added[1]).getString("proof"));
            assertFalse("the key is never sent", added[1].contains(java.util.Base64.getEncoder().encodeToString(mac.key)));
            assertEquals("a code adds one Mac", "403", new FakeMac().add(server.port(), code)[0]);
            settle();
            press(home, "Added connections (3)");
            settle();
            picture(home, "added-mac");

            MacLink link = MacLink.get(app);
            assertEquals("mac_offline", code(cast(server, key, "{\"action\":\"start\"}")));
            org.json.JSONObject none = new org.json.JSONObject();
            assertFalse("the first answer only gives the session", mac.ask(link, none, null).has("command"));
            org.json.JSONObject old = mac.message(none, null);
            mac.seq += 5;
            org.json.JSONObject forged = mac.message(none, null).put("s", "x");
            assertEquals(null, link.exchange(forged));
            assertEquals("401", phone(server.port(), "POST", "/mac/link", null, forged.toString(), null)[0]);

            serving = mac.serve(link, new org.json.JSONObject().put("casting", "mirror"), new org.json.JSONObject().put("casting", "extend"),
                    new org.json.JSONObject().put("error", "mac_locked").put("message", "The Mac is locked."),
                    new org.json.JSONObject().put("error", "still_connecting").put("message", "Still connecting."), new org.json.JSONObject().put("casting", ""));
            Thread.sleep(200);
            assertEquals("a recording is refused", null, link.exchange(old));
            org.json.JSONObject started = cast(server, key, "{\"action\":\"start\"}");
            assertEquals("Luma Home is in front, so not confirmed", "sent_unconfirmed", started.getString("status"));
            assertEquals("start", mac.commands.take().getString("action"));
            cast(server, key, "{\"action\":\"start\",\"mode\":\"extend\",\"device\":\"owner's macbook\"}");
            assertEquals("extend", mac.commands.take().getString("mode"));
            org.json.JSONObject seen = new org.json.JSONObject(server.answerAway("POST", "/control/status", key, "{}").body)
                    .getJSONObject("data").getJSONObject("casting").getJSONArray("macs").getJSONObject(0);
            assertEquals("Owner's MacBook", seen.getString("device"));
            assertEquals("extend", seen.getString("mode"));
            assertEquals("mac_locked", code(cast(server, key, "{\"action\":\"reconnect\"}")));
            org.json.JSONObject slow = cast(server, key, "{\"action\":\"start\"}");
            assertEquals("may still come up, so not a failure", "sent_unconfirmed", slow.getString("status"));
            assertFalse(slow.getJSONObject("after").getBoolean("casting"));
            org.json.JSONObject stopped = cast(server, key, "{\"action\":\"stop\"}");
            assertEquals("confirmed", stopped.getString("status"));
            assertEquals("mac_display_list", stopped.getString("verified_by"));
            assertEquals("not_found", code(cast(server, key, "{\"action\":\"stop\",\"device\":\"Other\"}")));
            assertEquals("invalid_value", code(cast(server, key, "{\"action\":\"share\"}")));
            assertEquals("nothing on the internet can be a Mac", 404, server.answerAway("POST", "/mac/hello", key, "{}").status);
            assertFalse(RelayLink.allowed("POST", "/mac/link"));

            press(home, "Owner's MacBook");
            settle();
            press(home, "Remove this Mac");
            settle();
            assertTrue(link.list().isEmpty());
            assertEquals(null, link.exchange(mac.message(none, null)));
        } finally {
            if (serving != null) {
                serving.interrupt();
            }
        }
    }

    @Test
    public void sentencesBecomeOneAction() {
        List<Apps.App> apps = new ArrayList<>();
        for (String name : new String[] {"YouTube", "Prime Video", "JioHotstar", "Sony LIV"}) {
            apps.add(new Apps.App(new ComponentName(name.replace(" ", ""), "Main"), name));
        }
        String[][] cases = {
            {"Play my sample film part 6 on YouTube", "play/sample-part-6"}, {"part to", "play/sample-part-2"},
            {"Sample film part number eight.", "play/sample-part-8"}, {"Part 9", "play/sample-final"},
            {"play part one of my sample films", "play/sample-part-1"},
            {"play the final episode", "play/sample-final"}, {"show the complete journey", "play/sample-complete"},
            {"Pause", "pause"}, {"stop the video", "pause"}, {"resume", "resume"}, {"play", "resume"},
            {"play it", "resume"}, {"continue playing", "resume"}, {"Open Prime Video", "open/PrimeVideo"},
            {"open prime", "open/PrimeVideo"}, {"show me hot star", "open/JioHotstar"}, {"hot star", "open/JioHotstar"},
            {"Open YouTube", "open/YouTube"}, {"go home", "home"}, {"volume up", "volume-up"}, {"Turn off the projector", "power-menu"}, {"switch it off", "power-menu"}, {"make it louder", "volume-up"}, {"mute", "mute"},
            {"open settings", "settings"}, {"switch to HDMI", "stock-home"}, {"change the wallpaper", "photo-next"},
            {"Play Arijit Singh songs", "search/arijit singh songs"}, {"play Sample Kher songs", "search/sample kher songs"},
            {"Can you play don't stop believing, please?", "search/dont stop believing"},
            {"search for paneer recipe on YouTube", "search/paneer recipe"}, {"paneer recipe on YouTube", "search/paneer recipe"},
            {"Mirzapur trailer part 2 on YouTube", "search/mirzapur trailer part 2"},
            {"play love in Paris", "search/love in paris"}, {"Arijit Singh ke gaane chalao", "search/arijit singh ke gaane"},
            {"हनुमान चालीसा चलाओ", "search/हनुमान चालीसा"}};
        for (String[] each : cases) {
            assertEquals(each[0], each[1], Phrase.action(each[0], apps));
        }
        for (String unclear : new String[] {"play my sample films", "part 12", "buy a movie",
                "play Mirzapur on Prime Video", "open netflix", "", "delete everything", "turn the projector on", "switch it on"}) {
            assertTrue(unclear, Phrase.action(unclear, apps).startsWith("?"));
        }
    }

    private boolean opensLuma(HomeAccess access, String from, String window) {
        shadowOf(app).clearNextStartedActivities();
        AccessibilityEvent event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        event.setPackageName(from);
        event.setClassName(window);
        access.onAccessibilityEvent(event);
        Intent opened = shadowOf(app).getNextStartedActivity();
        return opened != null && opened.getComponent().getClassName().equals(HomeActivity.class.getName());
    }
}
