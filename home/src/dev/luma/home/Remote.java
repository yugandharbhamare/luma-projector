package dev.luma.home;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.luma.core.Device;

/** What a paired phone may do. It can use the projector like the remote. Text reaches other apps only as a search. */
final class Remote {
    private static final long CONFIRM_MS = 12_000;
    private static final long REPEAT_MS = 3000;
    private static final long CONTROL_MS = 4000;
    private static final long RESEND_MS = 1500;
    private static final long KEY_GAP_MS = 80;
    private static final long SKIP_MS = 10_000;
    private static final int MAX_KEYS = 20;
    private static final long OPEN_MS = 5000;
    private static final String PRIME = "com.amazon.amazonvideo.livingroom";
    /** The words go at the end. Both open the app's own results. */
    private static final Map<String, String> SEARCH_LINKS = Map.of(
            "com.sonyliv", "sony://search/",
            PRIME, "https://app.primevideo.com/search?phrase=");
    private static final java.util.regex.Pattern YOUTUBE_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final int MAX_RUNS = 8;
    private final List<KeyOrder> orders = new ArrayList<>();
    private long pressedAt;
    /** Counts every key, so a walk through menus notices when a phone presses one too. */
    volatile int presses;
    private String lastPress = "";
    static volatile String lastOpened = "";
    private final Context context;
    private String lastAction;
    private long lastAt;

    Remote(Context context) {
        this.context = context;
    }

    /** App names for the phone page. It never says what is playing. */
    JSONObject state() throws JSONException {
        JSONObject place = Places.current(context);
        return new JSONObject().put("version", context.getString(R.string.version)).put("watch", true).put("keys", HomeAccess.canPress())
                .put("apps", names(favourites())).put("all_apps", names(all()))
                .put("place", place == null ? new JSONObject() : place)
                .put("volume", volumePercent())
                .put("screen", ScreenAccess.on())
                .put("kept", Places.kept(context))
                .put("now", now());
    }

    private static JSONArray names(List<Apps.App> apps) throws JSONException {
        JSONArray names = new JSONArray();
        for (Apps.App app : apps) {
            names.put(new JSONObject().put("action", "open/" + app.id()).put("name", app.name).put("video", app.video));
        }
        return names;
    }

    List<Apps.App> all() {
        List<Apps.App> loaded = HomeActivity.apps;
        return loaded.isEmpty() ? Apps.load(context) : loaded;
    }

    private List<Apps.App> favourites() {
        return Apps.favourites(context, all());
    }

    /** Returns a sentence for the phone, or null for an action that does not exist. */
    String run(String action) throws JSONException {
        synchronized (this) {
            // Siri may repeat a request when the first reply is slow. Opening twice would restart the video.
            if (action.startsWith("play/") && action.equals(lastAction) && SystemClock.elapsedRealtime() - lastAt < REPEAT_MS) {
                return "Already on its way.";
            }
            lastAction = action;
            lastAt = SystemClock.elapsedRealtime();
        }
        if (action.startsWith("play/")) {
            return play(action.substring("play/".length()));
        }
        if (action.startsWith("open/")) {
            return open(action.substring("open/".length()));
        }
        switch (action) {
            case "pause":
            case "resume":
                return MediaAccess.granted(context) ? control(Projector.get(context), action)
                        : "On the projector, open Connections and choose Allow pause and resume first.";
            case "home":
                start(new Intent(context, HomeActivity.class));
                return "Went to Luma Home.";
            case "settings":
                lastOpened = action;
                start(new Intent(android.provider.Settings.ACTION_SETTINGS));
                return "Opened Settings.";
            case "photo-next": {
                android.util.DisplayMetrics screen = context.getResources().getDisplayMetrics();
                if (!Places.next(context, screen.widthPixels, screen.heightPixels)) {
                    return context.getString(R.string.photo_none);
                }
                HomeActivity.photoChanged();
                JSONObject place = Places.current(context);
                return place == null ? "Changed the photo." : place.getString("name");
            }
            case "photo-keep":
                Places.keep(context, true);
                return "This photo stays.";
            case "photo-change":
                Places.keep(context, false);
                return "A new place every 30 minutes.";
            case "stock-home":
                lastOpened = action;
                return HomeAccess.openStockHome(context)
                        ? "Opened the projector's own Home. Choose HDMI there with the arrows."
                        : "The projector's own Home was not found.";
            case "power-menu":
                return !HomeAccess.canPress() ? "On the projector, turn on Luma in Accessibility settings first."
                        : HomeAccess.openPowerMenu() ? "Choose Power off with the arrows. Turn it on again with the projector's own remote."
                        : "The projector did not open its power menu. Use its own remote.";
            case "volume-up":
            case "volume-down":
            case "mute":
                return volume(action);
            case "play-pause":
            case "skip-back":
            case "skip-forward":
                return transport(action);
            default: return null;
        }
    }

    /** YouTube says what it is doing, so Luma can confirm it. Other apps get the ordinary media key. */
    private String transport(String action) {
        Projector projector = Projector.get(context);
        boolean toggle = action.equals("play-pause");
        if (!MediaAccess.granted(context) || projector.otherAppHasMedia()) {
            int key = toggle ? KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE : action.equals("skip-back")
                    ? KeyEvent.KEYCODE_MEDIA_REWIND : KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
            AudioManager audio = context.getSystemService(AudioManager.class);
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
            return toggle ? "Sent play or pause." : "Sent skip.";
        }
        Device.Media media = projector.media();
        if (media == null) {
            return "Nothing is playing.";
        }
        if (toggle) {
            return control(projector, media.state.equals("playing") ? "pause" : "resume");
        }
        boolean back = action.equals("skip-back");
        return projector.skip(back ? -SKIP_MS : SKIP_MS) ? back ? "Back 10 seconds." : "Forward 10 seconds."
                : "YouTube does not allow skipping right now.";
    }

    /** Speed and memory, measured by Luma itself. Nothing about what is being watched. */
    String health() {
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        context.getSystemService(android.app.ActivityManager.class).getMemoryInfo(memory);
        int frames = HomeActivity.frames, slow = HomeActivity.slowFrames;
        return "Luma " + context.getString(R.string.version) + " uses " + android.os.Debug.getPss() / 1024 + " MB. "
                + memory.availMem / 1048576 + " MB is free. " + (frames == 0 ? "Home has not been drawn yet."
                : Math.round(100f * slow / frames) + "% of " + frames + " Home frames were slow.")
                + (HomeActivity.slowness == 2 ? " The photo stands still to stay fast."
                : HomeActivity.slowness == 1 ? " The photo moves in fewer frames to stay fast." : "")
                + (ScreenAccess.on() ? " Last search: " + SearchBox.lastLook : " Search in other apps is off.");
    }

    int volumePercent() {
        AudioManager audio = context.getSystemService(AudioManager.class);
        return Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    /** Sets the volume from the phone's slider, 0 to 100. */
    String setVolume(int percent) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio.isVolumeFixed()) {
            return "The projector does not let apps change its volume.";
        }
        if (percent < 0 || percent > 100) {
            return "Choose a volume from 0 to 100.";
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                Math.round(percent / 100f * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), AudioManager.FLAG_SHOW_UI);
        return "Volume " + percent + "%";
    }

    private String volume(String action) {
        int change = action.equals("volume-up") ? AudioManager.ADJUST_RAISE
                : action.equals("volume-down") ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_TOGGLE_MUTE;
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio.isVolumeFixed()) {
            return "The projector does not let apps change its volume.";
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, change, AudioManager.FLAG_SHOW_UI);
        return audio.isStreamMute(AudioManager.STREAM_MUSIC) ? "Muted." : "Volume "
                + audio.getStreamVolume(AudioManager.STREAM_MUSIC) + " of "
                + audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) + ".";
    }

    private KeyOrder order(String run) {
        synchronized (orders) {
            for (KeyOrder order : orders) {
                if (order.run.equals(run)) {
                    return order;
                }
            }
            if (orders.size() >= MAX_RUNS) {
                orders.remove(0);
            }
            KeyOrder order = new KeyOrder(run);
            orders.add(order);
            return order;
        }
    }

    /** Keys or a place from the phone page, in the order of the taps. Requests without a number are done as they come. */
    String inOrder(JSONObject request, java.util.function.Supplier<String> press) {
        String run = request.optString("run");
        long number = request.optLong("n");
        if (run.isEmpty() || run.length() > 20 || number < 1) {
            return press.get();
        }
        String result = order(run).inTurn(number, request.optLong("at"), press);
        return result == null ? "" : result.equals("late") ? "The Wi-Fi was slow, so an old tap was dropped." : result;
    }

    /** Presses several keys in order. The phone collects quick taps, because each reply is slow here. */
    synchronized String press(JSONArray keys, String id) {
        if (keys == null || keys.length() == 0 || keys.length() > MAX_KEYS) {
            return "Nothing to press.";
        }
        // A browser may repeat a request after a lost connection. Those keys were already pressed.
        if (!id.isEmpty() && id.equals(lastPress)) {
            return "";
        }
        lastPress = id;
        String result = "";
        for (int i = 0; i < keys.length(); i++) {
            long gap = pressedAt + KEY_GAP_MS - SystemClock.elapsedRealtime();
            if (gap > 0) {
                SystemClock.sleep(gap);
            }
            pressedAt = SystemClock.elapsedRealtime();
            presses++;
            String key = keys.optString(i);
            if (key.startsWith("volume-") || key.equals("mute")) {
                result = volume(key);
            } else if (key.equals("home")) {
                start(new Intent(context, HomeActivity.class));
            } else if (!HomeAccess.canPress()) {
                return "On the projector, turn on \"Luma: Home button and phone remote\" in Accessibility settings.";
            } else if (!HomeAccess.press(key)) {
                return "The projector did not accept that key.";
            } else {
                ScreenAccess.pressed(key);
            }
        }
        return result;
    }

    /** Turns a spoken sentence into one of the actions above. The words are not stored. */
    String ask(String words) throws JSONException {
        String action = Phrase.action(words, all());
        if (action.startsWith("search/")) {
            return find(words, action.substring("search/".length()));
        }
        return action.startsWith("?") ? action.substring(1) : run(action);
    }

    /** The app in front, or "" on Luma Home. Without permission to look, it is the last one opened from Luma. */
    String front() {
        if (Projector.get(context).foreground) {
            return "";
        }
        String seen = ScreenAccess.appInFront();
        return seen != null ? seen : lastOpened;
    }

    Apps.App installed(String id) {
        for (Apps.App app : all()) {
            if (app.id().equals(id)) {
                return app;
            }
        }
        return null;
    }

    /** A spoken search stays in the open streaming app, unless YouTube is named. */
    private String find(String said, String query) {
        Apps.App app = installed(front());
        return app == null || !app.video || said.toLowerCase(Locale.ROOT).matches(".*\\byou ?tube\\b.*")
                ? search(query) : searchIn(app.id(), query);
    }

    /** Searches inside one app, and never in another one instead. No app means YouTube. */
    String searchIn(String id, String words) {
        String query = words.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        Apps.App app = installed(id);
        if (app == null && !id.isEmpty()) {
            return "That app is not installed.";
        }
        if (app == null || Projector.YOUTUBE_PACKAGES.contains(id) || query.isEmpty() || query.length() > Phrase.MAX_LENGTH) {
            return search(query);
        }
        if (openResults(id, query)) {
            SearchBox.lastLook = id + ", by link";
            lastOpened = id;
            return "Asked " + app.name + " to search for " + query + "."
                    + (id.equals(PRIME) ? " Choose your profile with OK, then go right, past the letters, to the results." : "");
        }
        SearchBox.Result result = ScreenAccess.search(id, query);
        if (result == SearchBox.Result.TYPED) {
            return "Typed it into " + app.name + "'s search.";
        }
        if (result == SearchBox.Result.PRIVATE) {
            return app.name + " asks you to sign in or for other private details. Do that with the projector's remote first.";
        }
        Intent intent = new Intent(Intent.ACTION_SEARCH).setPackage(id).putExtra(android.app.SearchManager.QUERY, query);
        if (context.getPackageManager().resolveActivity(intent, 0) != null) {
            try {
                start(intent);
                return "Asked " + app.name + " to search for " + query + ".";
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                // The app keeps its search to itself.
            }
        }
        if (!ScreenAccess.on()) {
            return "To search in " + app.name + ", open Connections on the projector and choose Allow search in other apps.";
        }
        return app.name + " shows Luma no search box here. Open its search page with the arrows, then search again.";
    }

    /** Opens the app's own results page, for apps that have a link for it. Each link was tried on the projector. */
    private boolean openResults(String id, String query) {
        String link = SEARCH_LINKS.get(id);
        if (link == null) {
            return false;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link + android.net.Uri.encode(query))).setPackage(id);
            start(intent);
            if (!arrives(id)) {
                start(intent); // With little memory left, Android sometimes ends an app while it starts. Seen with Sony LIV.
            }
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            return false; // A later version of the app may drop its link.
        }
    }

    /** Waits a moment for the app to come to the front. True as well when Luma cannot tell. */
    private static boolean arrives(String id) {
        long end = SystemClock.elapsedRealtime() + OPEN_MS;
        while (ScreenAccess.on() && SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(300);
            if (id.equals(ScreenAccess.appInFront())) {
                return true;
            }
        }
        return !ScreenAccess.on() || ScreenAccess.appInFront() == null;
    }

    /** Which app is in front and whether it plays, so the phone can show the right controls. */
    JSONObject now() throws JSONException {
        String front = front();
        return new JSONObject().put("front", front).put("screen", ScreenAccess.on()).put("volume", volumePercent())
                .put("media", front.isEmpty() ? "" : Projector.get(context).stateOf(front));
    }

    /** The same with the places of the tiles, so the phone needs one request instead of two. */
    JSONObject look() throws JSONException {
        JSONObject now = now(), tiles = ScreenAccess.tiles().json();
        return now.put("tiles", tiles.getJSONArray("tiles")).put("on", tiles.getInt("on"));
    }

    /** The app's picture, or null when it is not installed. */
    byte[] picture(String id) {
        for (Apps.App app : all()) {
            if (app.id().equals(id)) {
                return Apps.picture(context, app);
            }
        }
        return null;
    }

    /** Shows YouTube's own results. The words can only ever be a search, never a link. */
    String search(String words) {
        String query = words.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        if (query.isEmpty()) {
            return "Say or type what to search for.";
        }
        if (query.length() > Phrase.MAX_LENGTH) {
            return "That search is too long.";
        }
        lastOpened = Projector.YOUTUBE_PACKAGES.get(0);
        SearchBox.lastLook = lastOpened + ", by link";
        return Projector.get(context).searchYouTube(query)
                ? "Asked YouTube to search for " + query + ". Choose a video with the arrows."
                : "YouTube is not installed on the projector.";
    }

    /** Opens one YouTube video for an assistant that already found it. Only a video's id fits, never a link. */
    String watch(String id) {
        if (!YOUTUBE_ID.matcher(id).matches()) {
            return "That is not a YouTube video.";
        }
        synchronized (this) {
            if (("watch/" + id).equals(lastAction) && SystemClock.elapsedRealtime() - lastAt < REPEAT_MS) {
                return "Already on its way.";
            }
            lastAction = "watch/" + id;
            lastAt = SystemClock.elapsedRealtime();
        }
        lastOpened = Projector.YOUTUBE_PACKAGES.get(0);
        return Projector.get(context).openYouTube(id) ? "Asked YouTube to open the video. Playback unconfirmed."
                : "YouTube is not installed on the projector.";
    }

    private String play(String id) throws JSONException {
        Projector projector = Projector.get(context);
        lastOpened = Projector.YOUTUBE_PACKAGES.get(0);
        JSONObject reply = projector.run("play_video", new JSONObject().put("saved_id", id));
        if (reply.getString("state").equals("failed")) {
            return reply.getString("reason").equals("app_not_installed")
                    ? "YouTube is not installed on the projector." : "That video is not saved in Luma.";
        }
        if (MediaAccess.granted(context)) {
            long end = SystemClock.elapsedRealtime() + CONFIRM_MS;
            while (SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(1000);
                JSONObject playback = projector.run("get_status", new JSONObject()).getJSONObject("playback");
                if (playback.getString("state").equals("playing")) {
                    return "Playing " + title(id) + ".";
                }
            }
        }
        return "Asked YouTube to open " + title(id) + ". Playback unconfirmed.";
    }

    private String title(String id) throws JSONException {
        JSONArray saved = Projector.get(context).videoList;
        for (int i = 0; i < saved.length(); i++) {
            if (saved.getJSONObject(i).getString("id").equals(id)) {
                return saved.getJSONObject(i).getString("short_title");
            }
        }
        return "the video";
    }

    private String open(String id) {
        for (Apps.App app : all()) {
            if (app.id().equals(id)) {
                lastOpened = id;
                start(new Intent(Intent.ACTION_MAIN).setComponent(app.component)
                        .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
                return "Asked the projector to open " + app.name + ".";
            }
        }
        return "That app is not installed.";
    }

    void start(Intent intent) {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /**
     * Pauses or resumes, then checks that YouTube did it. YouTube offers no controls for a moment while it loads,
     * and can miss a request, so this keeps trying for a few seconds.
     */
    static String control(Device device, String action) {
        boolean pause = action.equals("pause");
        long start = SystemClock.elapsedRealtime();
        long sentAt = 0;
        boolean seen = false;
        while (SystemClock.elapsedRealtime() - start < CONTROL_MS) {
            Device.Media media = device.media();
            if (media != null) {
                seen = true;
                if (pause ? media.state.equals("paused") : media.state.equals("playing")) {
                    return pause ? "Paused." : "Playing.";
                }
                boolean due = sentAt == 0 || SystemClock.elapsedRealtime() - sentAt > RESEND_MS;
                if (due && media.actions.contains(action) && device.mediaControl(action, 0)) {
                    sentAt = SystemClock.elapsedRealtime();
                }
            }
            SystemClock.sleep(100);
        }
        return sentAt != 0 ? "Asked YouTube to " + action + ", but it did not confirm."
                : seen ? "YouTube does not allow " + action + " right now." : "YouTube is not playing anything.";
    }
}
