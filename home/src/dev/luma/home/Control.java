package dev.luma.home;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import dev.luma.core.Device;

/**
 * Commands from Claude and ChatGPT. Each one checks the owner's permission, uses Remote like the phone page does, looks
 * whether it worked, and answers with the same fields. "ok" is true only when Luma saw the result.
 */
final class Control {
    static final int MAX_KEYS = 20;
    static final int MAX_TEXT = 200;
    private static final int DEFAULT_STEPS = 5;
    private static final int REMEMBER = 40;
    /** Below the 25 seconds after which the assistant's side gives up. */
    private static final long REPEAT_WAIT_MS = 20_000;
    private static final long BUSY_MS = 3000;
    private static final long OPEN_MS = 5000;
    private static final long PLAY_MS = 9000;
    /** Remote has already waited for a saved video. */
    private static final long LATE_TITLE_MS = 3000;
    private static final long CHANGE_MS = 700;
    private static final long STEP_MS = 450;
    private static final long LOOK_MS = 60;
    private static final long SETTLE_MS = 150;
    private static final long MENU_SHOWS_MS = 1500;
    private static final long SKIP_ERROR_MS = 4000;
    /** Together with the wait for `hands` and the look at the picture, below the 25 seconds of the assistant's side. */
    private static final long CAST_MS = 18_000;
    private static final long PICTURE_MS = 3000;
    private static final Set<String> KEYS = Set.of("up", "down", "left", "right", "ok", "back", "home");
    private static final Set<String> READS = Set.of("status", "capabilities", "screen", "verify", "player");
    private static final Set<String> ARROWS = Set.of("up", "down", "left", "right");
    /** Android shows its power menu, and other questions of its own, from these. */
    private static final Set<String> SYSTEM = Set.of("android", "com.android.systemui");
    /** Installing an app or giving one a permission stays with the owner. */
    private static final String ASKS_OWNER = ".*\\.(packageinstaller|permissioncontroller)";
    private static final String MAKER = "com.jixin.settings5";
    private static final String ANDROID_SETTINGS = "com.android.tv.settings";
    /** These are not in the app list, or under a name that does not say what they are. */
    private static final Map<String, String> SETTINGS_NAMES = Map.of(MAKER, "Projector settings", ANDROID_SETTINGS, "Android settings",
            "com.jixin.btspeaker", "Bluetooth settings");
    /** Pages that only open. The user or the arrows choose there. */
    private static final Map<String, Intent> PAGES = new HashMap<>();
    /** No page of their own opens on this projector, and the maker's input list crashes. They are inside Settings. */
    private static final Set<String> INSIDE_SETTINGS = Set.of("bluetooth", "display", "brightness", "inputs");

    static {
        PAGES.put("settings", new Intent(android.provider.Settings.ACTION_SETTINGS));
        PAGES.put("wifi", new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
        // Two apps answer to the ordinary sound page, so the projector would ask which one to use.
        PAGES.put("sound", new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
                .setClassName(ANDROID_SETTINGS, "com.android.tv.settings.device.displaysound.DisplaySoundActivity"));
        PAGES.put("focus", maker("FOCUS_SETTINGS"));
        PAGES.put("projection", maker("PROJECTION_TYPE"));
        PAGES.put("aspect_ratio", maker("ASPECT_RATIO_CALE")); // The maker's spelling.
        PAGES.put("projector_settings", maker("SETTINGS"));
    }

    private interface Command {
        JSONObject run(JSONObject args) throws JSONException;
    }

    private final Context context;
    private final Remote remote;
    private final Phones phones;
    private final Navigator navigator;
    /** Two assistants must not press keys into each other's menus. */
    private final ReentrantLock hands = new ReentrantLock();
    /** Replies by request, so the same request never acts twice. */
    private final Map<String, CompletableFuture<JSONObject>> done =
            new LinkedHashMap<String, CompletableFuture<JSONObject>>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CompletableFuture<JSONObject>> eldest) {
                    return size() > REMEMBER;
                }
            };

    Control(Context context, Remote remote) {
        this.context = context;
        this.remote = remote;
        this.phones = Phones.get(context);
        this.navigator = new Navigator(this, remote);
    }

    private static Intent maker(String page) {
        return new Intent("jixin.intent.action." + page).setPackage(MAKER);
    }

    /** Runs one command for a known key. Null when there is no such command. */
    JSONObject run(String name, JSONObject args, String key, boolean away) throws JSONException {
        Command command = command(name, key, away);
        if (command == null) {
            return null;
        }
        String given = args.optString("request_id");
        String id = given.matches("[A-Za-z0-9-]{8,64}") ? given : UUID.randomUUID().toString();
        CompletableFuture<JSONObject> mine = new CompletableFuture<>(), earlier = null;
        if (!READS.contains(name)) { // Asking again changes nothing, and words from the screen are not kept.
            synchronized (done) {
                earlier = done.putIfAbsent(key + " " + id, mine);
            }
        }
        if (earlier != null) {
            try {
                return earlier.get(REPEAT_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (ExecutionException | InterruptedException | TimeoutException e) {
                return finish(failed("busy", false, "This request is still running.", null), name, id, 0);
            }
        }
        long start = SystemClock.elapsedRealtime();
        JSONObject result;
        try {
            result = command.run(args);
        } catch (RuntimeException e) {
            android.util.Log.e("Luma", "Control failed", e);
            result = failed("no_reply", false, "Something went wrong in Luma. Check the status before you try again.", null);
        }
        result = finish(result, name, id, SystemClock.elapsedRealtime() - start);
        mine.complete(result);
        return result;
    }

    private static JSONObject finish(JSONObject result, String name, String id, long took) throws JSONException {
        return result.put("ok", result.getString("status").equals("confirmed")).put("action", name)
                .put("request_id", id).put("took_ms", took);
    }

    private Command command(String name, String key, boolean away) {
        switch (name) {
            case "status": return args -> done("Here is the projector's status.").put("data", status(key, away));
            case "capabilities": return args -> done("Here is what the projector can do.")
                    .put("data", Capabilities.list(context, args.optString("area"),
                            phones.may(key, away, Phones.Right.NAVIGATE), phones.may(key, away, Phones.Right.HOME), phones.may(key, away, Phones.Right.SEE),
                            phones.may(key, away, Phones.Right.CAST)));
            case "screen": return args -> phones.may(key, away, Phones.Right.SEE) ? screen(args) : notSwitchedOn(key, Phones.Right.SEE);
            case "verify": return args -> phones.may(key, away, Phones.Right.SEE) ? navigator.verify(args) : notSwitchedOn(key, Phones.Right.SEE);
            case "go": return args -> !phones.may(key, away, Phones.Right.SEE) ? notSwitchedOn(key, Phones.Right.SEE)
                    : allowed(key, away, Phones.Right.NAVIGATE, () -> navigator.go(args));
            case "stop": return args -> phones.may(key, away, Phones.Right.NAVIGATE) ? navigator.stop() : notSwitchedOn(key, Phones.Right.NAVIGATE);
            case "volume": return this::volume;
            case "sound": return this::sound;
            case "playback": return this::playback;
            case "player": return args -> media(seeker -> seeker.context(remote.front()));
            case "seek": return args -> media(seeker -> seeker.seek(args, remote.front()));
            case "watch": return args -> video(PLAY_MS, () -> remote.watch(args.optString("id")));
            case "play": return args -> video(LATE_TITLE_MS, () -> remote.run("play/" + args.optString("id")));
            case "search": return this::search;
            case "open": return this::open;
            case "power-menu": return args -> powerMenu();
            case "keys": return args -> allowed(key, away, Phones.Right.NAVIGATE, () -> keys(args));
            case "scroll": return args -> allowed(key, away, Phones.Right.NAVIGATE, () -> scroll(args));
            case "type": return args -> allowed(key, away, Phones.Right.NAVIGATE, () -> type(args));
            case "cast": return args -> allowed(key, away, Phones.Right.CAST, () -> cast(args));
            case "wallpaper": return args -> allowed(key, away, Phones.Right.HOME, () -> wallpaper(args));
            default: return null;
        }
    }

    // Replies

    static JSONObject reply(String status, String message, String verifiedBy) throws JSONException {
        return new JSONObject().put("status", status).put("message", message).put("verified_by", verifiedBy);
    }

    static JSONObject done(String message) throws JSONException {
        return reply("confirmed", message, "read_back");
    }

    static JSONObject sent(String message) throws JSONException {
        return reply("sent_unconfirmed", message, "none");
    }

    static JSONObject failed(String code, boolean retry, String message, String fix) throws JSONException {
        JSONObject error = new JSONObject().put("code", code).put("safe_to_retry", retry);
        return reply(code.startsWith("unsupported") ? "unsupported" : "failed", message, "none")
                .put("error", fix == null ? error : error.put("how_to_fix", fix));
    }

    static JSONObject invalid(String message) throws JSONException {
        return failed("invalid_value", true, message, null);
    }

    private interface Allowed {
        JSONObject run() throws JSONException;
    }

    private JSONObject allowed(String key, boolean away, Phones.Right right, Allowed action) throws JSONException {
        if (!phones.may(key, away, right)) {
            return notSwitchedOn(key, right);
        }
        try {
            if (!hands.tryLock(BUSY_MS, TimeUnit.MILLISECONDS)) {
                return failed("busy", true, "Another assistant is using the projector right now.", null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("busy", true, "Luma is stopping.", null);
        }
        try {
            return action.run();
        } finally {
            hands.unlock();
        }
    }

    private JSONObject notSwitchedOn(String key, Phones.Right right) throws JSONException {
        String what = right == Phones.Right.NAVIGATE ? "Arrows and typing" : right == Phones.Right.HOME ? "Wallpaper"
                : right == Phones.Right.CAST ? "Casting your Mac" : "Reading the screen";
        return failed("not_allowed_for_this_assistant", true, what + " is not switched on for this assistant.",
                "On the projector, open Connections, then Added connections, choose " + phones.name(key) + " and switch on " + what + ".");
    }

    static boolean within(long ms, BooleanSupplier check) {
        long end = SystemClock.elapsedRealtime() + ms;
        while (!check.getAsBoolean()) {
            if (SystemClock.elapsedRealtime() >= end) {
                return false;
            }
            SystemClock.sleep(LOOK_MS);
        }
        return true;
    }

    // Reading

    private JSONObject status(String key, boolean away) throws JSONException {
        String front = remote.front();
        Apps.App app = remote.installed(front);
        AudioManager audio = context.getSystemService(AudioManager.class);
        JSONArray apps = new JSONArray();
        for (Apps.App each : remote.all()) {
            apps.put(each.name);
        }
        JSONArray saved = new JSONArray();
        for (JSONObject place : Places.saved(context)) {
            saved.put(new JSONObject().put("photo_id", Places.id(place)).put("name", place.optString("name")));
        }
        JSONObject photo = Places.current(context);
        JSONArray rights = new JSONArray().put("view").put("play");
        if (phones.may(key, away, Phones.Right.NAVIGATE)) {
            rights.put("navigate");
        }
        if (phones.may(key, away, Phones.Right.HOME)) {
            rights.put("home");
        }
        if (phones.may(key, away, Phones.Right.SEE)) {
            rights.put("see");
        }
        if (phones.may(key, away, Phones.Right.CAST)) {
            rights.put("cast");
        }
        return new JSONObject()
                .put("luma_version", context.getString(R.string.version))
                .put("open_app", name(front))
                .put("open_app_seen", Projector.get(context).foreground || ScreenAccess.appInFront() != null)
                .put("playback", front.isEmpty() ? "none" : state(Projector.get(context).stateOf(front)))
                .put("volume_percent", remote.volumePercent())
                .put("muted", audio.isStreamMute(AudioManager.STREAM_MUSIC))
                .put("sound_output", output(audio))
                .put("inputs", Surroundings.inputs(context))
                .put("active_input", front.isEmpty() || app != null ? "android"
                        : front.matches(".*(tvinput|livetv|hdmi).*") ? "hdmi" : "unknown")
                .put("casting", new JSONObject().put("on_screen", castInFront()).put("macs", MacLink.get(context).status()))
                .put("wifi", Surroundings.wifi(context))
                .put("connected_devices", Surroundings.devices(audio))
                .put("wallpaper", new JSONObject().put("photo_id", photo == null ? JSONObject.NULL : Places.id(photo))
                        .put("name", photo == null ? "Luma's own landscape" : photo.optString("name"))
                        .put("kept", Places.kept(context)).put("saved", saved))
                .put("power_menu_open", powerMenuOpen(ScreenAccess.appInFront()))
                .put("rights", rights)
                .put("apps", apps);
    }

    private static String state(String playback) {
        return playback.isEmpty() ? "unknown" : playback;
    }

    private static String output(AudioManager audio) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            return "unknown";
        }
        List<AudioDeviceInfo> used = audio.getAudioDevicesForAttributes(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
        return used.isEmpty() ? "unknown" : Surroundings.kind(used.get(0));
    }

    /** What is on screen: everything, only the options, or only the selected one. It presses nothing. */
    private JSONObject screen(JSONObject args) throws JSONException {
        String part = args.optString("part", "all");
        if (!Set.of("all", "options", "focused").contains(part)) {
            return invalid("Choose all, options or focused.");
        }
        ScreenAccess.Look look = ScreenAccess.read();
        JSONObject unreadable = unreadable(look);
        if (unreadable != null) {
            return unreadable;
        }
        JSONObject data = about(look);
        if (part.equals("all")) {
            data.put("screen_size", new JSONArray().put(look.width).put(look.height))
                    .put("elements", look.page.elements()).put("lists", look.page.lists());
        } else if (part.equals("options")) {
            data.put("options", look.page.options());
        } else {
            JSONObject focused = look.page.focused();
            if (focused == null) {
                return failed("focus_unknown", true, "The app does not say which item is selected.", null).put("data", data);
            }
            data.put("focused", focused);
        }
        return reply("confirmed", "Here is what the screen shows.", "accessibility_tree").put("data", data);
    }

    /** Why Luma has no words from this screen, or null when it has. */
    JSONObject unreadable(ScreenAccess.Look look) throws JSONException {
        if (look == null) {
            return failed("permission_missing", true, "Luma cannot see the screen yet.",
                    "On the projector, open Connections and choose Allow search in other apps.");
        }
        if (look.seen == ScreenAccess.Seen.NOTHING) {
            return failed("busy", true, "Luma cannot see which app is open right now.", null);
        }
        JSONObject data = about(look);
        switch (look.seen) {
            case SYSTEM: return failed("private_page", true, "A panel of Android's own is open. It can hold notifications, so Luma does not read it.",
                    "Press back to close it.").put("data", data);
            case PRIVATE: return failed("private_page", true, look.app.equals(context.getPackageName())
                    ? "Connections is open in Luma. It shows private codes, so Luma does not read it out."
                    : "This page asks for a password, a sign-in or a payment, so Luma does not read it.",
                    "The user has to finish or leave this page.").put("data", data);
            case OPAQUE: return failed("unsupported_by_app", true, data.getString("app") + " draws this screen itself and tells Android nothing about it, so Luma cannot see what it shows.",
                    "Ask the user what is on screen.").put("data", data);
            default: return null;
        }
    }

    /** Which app and screen this is, with the selection where Luma may read it. */
    JSONObject about(ScreenAccess.Look look) throws JSONException {
        JSONObject data = new JSONObject().put("app", look.app.equals(context.getPackageName()) ? "Luma Home" : name(look.app))
                .put("package", look.app).put("observed_at", java.time.Instant.now().toString());
        if (look.activity != null) {
            data.put("activity", look.activity);
        }
        if (powerMenuOpen(look.app)) {
            data.put("system_question_open", true);
        }
        if (look.seen != ScreenAccess.Seen.READ) {
            return data;
        }
        // The maker's settings call some windows by the name that the app has in the launcher.
        Apps.App app = remote.installed(look.app);
        boolean launcherName = SETTINGS_NAMES.containsKey(look.app) && app != null && app.name.contentEquals(String.valueOf(look.title));
        JSONObject about = look.page.about(launcherName ? null : look.title);
        for (java.util.Iterator<String> each = about.keys(); each.hasNext(); ) {
            String field = each.next();
            data.put(field, about.get(field));
        }
        if (look.moving) {
            data.put("confidence", "low").put("still_changing", true);
        }
        if (look.keyboard) {
            data.put("keyboard_open", true);
        }
        return data;
    }

    // Sound and playback

    private JSONObject volume(JSONObject args) throws JSONException {
        int wanted = args.optInt("percent", -1), before = remote.volumePercent();
        if (wanted < 0 || wanted > 100) {
            return invalid("Choose a volume from 0 to 100.");
        }
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio.isVolumeFixed()) {
            return failed("unsupported_by_hardware", false, "The projector does not let apps change its volume.", null);
        }
        String said = remote.setVolume(wanted);
        int after = remote.volumePercent(), step = 100 / Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) + 1;
        return (Math.abs(after - wanted) <= step ? done(said) : sent(said))
                .put("before", new JSONObject().put("volume_percent", before))
                .put("after", new JSONObject().put("volume_percent", after));
    }

    private JSONObject sound(JSONObject args) throws JSONException {
        if (args.has("output_id")) {
            return failed("unsupported_by_system", false, "Luma cannot choose the sound output.",
                    "Open the sound or Bluetooth settings on the projector.");
        }
        if (!(args.opt("muted") instanceof Boolean)) {
            return invalid("Say whether the sound should be muted.");
        }
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio.isVolumeFixed()) {
            return failed("unsupported_by_hardware", false, "The projector does not let apps change its volume.", null);
        }
        boolean wanted = args.getBoolean("muted"), before = audio.isStreamMute(AudioManager.STREAM_MUSIC);
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                wanted ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
        boolean after = audio.isStreamMute(AudioManager.STREAM_MUSIC);
        return (after == wanted ? done(wanted ? "Muted." : "The sound is on.")
                : sent("Asked for it, but the projector still says " + (after ? "muted." : "not muted.")))
                .put("before", new JSONObject().put("muted", before)).put("after", new JSONObject().put("muted", after));
    }

    private JSONObject playback(JSONObject args) throws JSONException {
        String action = args.optString("action");
        if (!Set.of("pause", "resume", "skip-back", "skip-forward").contains(action)) {
            return invalid("Luma can pause, resume, skip back or skip forward.");
        }
        Projector projector = Projector.get(context);
        String front = remote.front(), before = state(projector.stateOf(front));
        Device.Media media = projector.media();
        long at = media == null ? 0 : media.positionMs, started = SystemClock.elapsedRealtime();
        String said = remote.run(action);
        boolean seen;
        if (action.equals("pause") || action.equals("resume")) {
            seen = said.equals("Paused.") || said.equals("Playing.");
        } else {
            long goal = Math.max(0, at + (action.equals("skip-back") ? -10_000 : 10_000));
            seen = said.endsWith("10 seconds.") && within(CHANGE_MS * 2, () -> {
                Device.Media now = projector.media();
                return now != null && Math.abs(now.positionMs - goal) < SKIP_ERROR_MS + SystemClock.elapsedRealtime() - started
                        && now.positionMs != at;
            });
        }
        boolean asked = seen || said.startsWith("Sent ") || said.startsWith("Asked ") || said.endsWith("10 seconds.");
        JSONObject result = seen ? reply("confirmed", said, "media_session") : asked ? sent(said)
                : !MediaAccess.granted(context) ? failed("permission_missing", true, said, said)
                : failed("not_found", true, said, null);
        return result.put("before", new JSONObject().put("playback", before))
                .put("after", new JSONObject().put("playback", state(projector.stateOf(remote.front()))));
    }

    private interface Seeks {
        JSONObject run(Seeker seeker) throws JSONException;
    }

    private JSONObject media(Seeks action) throws JSONException {
        if (!MediaAccess.granted(context)) {
            return failed("permission_missing", true, "Luma cannot see what is playing yet.",
                    "On the projector, open Connections and choose Allow pause and resume.");
        }
        return action.run(new Seeker(Projector.get(context), this::name));
    }

    private interface Said {
        String run() throws JSONException;
    }

    /** Asks YouTube for a video. An earlier one may still be playing, so that alone proves nothing. */
    private JSONObject video(long wait, Said open) throws JSONException {
        Projector projector = Projector.get(context);
        Device.Media before = projector.media();
        String said = open.run();
        if (said == null || said.startsWith("That ")) {
            return failed("not_found", false, said == null ? "Luma does not know that video." : said, null);
        }
        if (said.startsWith("YouTube is not")) {
            return failed("app_not_installed", false, said, null);
        }
        boolean wasPlaying = before != null && before.state.equals("playing");
        String title = before == null ? null : before.title;
        boolean seen = MediaAccess.granted(context) && within(wait, () -> {
            Device.Media now = projector.media();
            return now != null && now.state.equals("playing")
                    && (!wasPlaying || now.title != null && !now.title.equals(title));
        });
        return seen ? reply("confirmed", said.startsWith("Playing ") ? said : "The video is playing.", "media_session") : sent(said);
    }

    // Casting

    /** The maker's receiver shows every kind of cast. It does not tell whose. */
    private boolean castInFront() {
        return remote.front().startsWith("com.eshare");
    }

    private JSONObject cast(JSONObject args) throws JSONException {
        String action = args.optString("action"), mode = args.optString("mode"), wanted = args.optString("device").trim();
        if (!Set.of("start", "stop", "reconnect").contains(action) || !Set.of("", "mirror", "extend").contains(mode)) {
            return invalid("Luma can start, stop or reconnect a Mac, as a mirror or as a second display.");
        }
        MacLink macs = MacLink.get(context);
        List<MacLink.Machine> fitting = new ArrayList<>();
        for (MacLink.Machine each : macs.list()) {
            if (wanted.isEmpty() || each.name.equalsIgnoreCase(wanted)) {
                fitting.add(each);
            }
        }
        if (fitting.isEmpty()) {
            return macs.list().isEmpty()
                    ? failed("mac_not_added", false, "No Mac is added to Luma yet.", "Open the Luma Mac app on the Mac, choose Add to projector, and type the code from Connections on the projector.")
                    : failed("not_found", true, "No added Mac has that name. See casting in the status for the names.", null);
        }
        fitting.removeIf(each -> !macs.connected(each));
        if (fitting.isEmpty()) {
            return offline();
        }
        if (fitting.size() > 1) {
            return invalid("More than one Mac is connected. Say which, by the name in the status.");
        }
        MacLink.Machine mac = fitting.get(0);
        MacLink.Reply reply = macs.ask(mac, action, mode, CAST_MS);
        if (reply == null) {
            return failed("busy", true, mac.name + " is still busy with the last request.", null);
        }
        if (!reply.fetched) {
            return offline();
        }
        if (reply.result == null) {
            return sent("Asked " + mac.name + ", which has not answered yet. Check casting in the status before you ask again.");
        }
        String error = reply.result.optString("error"), shows = reply.result.optString("casting");
        JSONObject after = new JSONObject().put("device", mac.name).put("casting", !shows.isEmpty())
                .put("mode", shows.isEmpty() ? null : shows);
        if (error.equals("lost")) {
            return failed("no_reply", false, "The connection to the Mac broke. Check casting in the status before you ask again.", null);
        }
        if (error.equals("still_connecting") || error.equals("still_stopping")) {
            return sent(reply.result.optString("message")).put("after", after);
        }
        if (!error.isEmpty()) {
            return failed(error, true, reply.result.optString("message", "The Mac could not do that."), null).put("after", after);
        }
        if (action.equals("stop")) {
            return reply("confirmed", mac.name + " is no longer on the projector.", "mac_display_list").put("after", after);
        }
        String said = mac.name + (shows.equals("extend") ? " uses the projector as a second display." : " is mirrored on the projector.");
        boolean seen = within(PICTURE_MS, this::castInFront);
        after.put("on_screen", seen);
        return (seen ? reply("confirmed", said, "mac_display_list")
                : sent("The Mac says that it is connected, but the projector shows something else in front.")).put("after", after);
    }

    private static JSONObject offline() throws JSONException {
        return failed("mac_offline", true, "The Mac is not connected to Luma.",
                "The Mac must be awake, on the same Wi-Fi as the projector, with the Luma Mac app running.");
    }

    // Apps and pages

    private JSONObject search(JSONObject args) throws JSONException {
        String app = args.optString("app"), text = args.optString("text");
        if (!app.isEmpty() && remote.installed(app) == null) {
            return failed("app_not_installed", false, "That app is not installed.", null);
        }
        if (text.trim().isEmpty() || text.length() > Phrase.MAX_LENGTH) {
            return invalid("Give 1 to " + Phrase.MAX_LENGTH + " characters to search for.");
        }
        String said = remote.searchIn(app, text);
        if (said.startsWith("Asked ") || said.startsWith("Typed ")) {
            return sent(said);
        }
        return said.contains("private details") ? failed("private_field", false, said, null)
                : said.startsWith("To search in ") ? failed("permission_missing", true, said, said)
                : failed("not_found", true, said, null);
    }

    JSONObject open(JSONObject args) throws JSONException {
        String target = args.optString("target"), before = remote.front();
        String wanted = null, screen = null;
        if (target.equals("home")) {
            remote.run("home");
            return within(OPEN_MS, () -> Projector.get(context).foreground)
                    ? reply("confirmed", "Luma Home is on screen.", "window_in_front") : sent("Asked for Luma Home.");
        }
        String said;
        if (target.equals("stock-home")) {
            said = remote.run(target);
            android.content.ComponentName home = HomeAccess.stockHome(context);
            if (home == null) {
                return failed("not_found", false, said, null);
            }
            wanted = home.getPackageName();
        } else if (PAGES.containsKey(target) || INSIDE_SETTINGS.contains(target)) {
            try {
                Intent page = PAGES.get(PAGES.containsKey(target) ? target : "settings");
                screen = screenOf(page);
                remote.start(new Intent(page));
                Remote.lastOpened = target;
            } catch (ActivityNotFoundException | SecurityException e) {
                return failed("unsupported_by_system", false, "This projector does not let Luma open that page.",
                        "Open the projector's settings instead and choose it there.");
            }
            said = INSIDE_SETTINGS.contains(target)
                    ? "Asked the projector to open Settings. Choose " + target + " there, because it has no page that Luma can open."
                    : "Asked the projector to open its " + (target.equals("settings") ? "" : target.replace('_', ' ').replace(" settings", "") + " ") + "settings.";
        } else {
            Apps.App app = remote.installed(target);
            if (app == null) {
                return failed("app_not_installed", false, "That app is not installed.", null);
            }
            said = remote.run("open/" + target);
            wanted = target;
        }
        String expected = wanted, page = screen;
        boolean seen = ScreenAccess.on() && within(OPEN_MS, () -> {
            String front = ScreenAccess.appInFront();
            // Going from one settings page to another stays in the same app, so there only the screen's class tells.
            return front != null && (expected != null ? front.equals(expected) : page != null && page.equals(ScreenAccess.activityOf(front))
                    || !front.equals(before) && !front.equals(context.getPackageName()));
        });
        JSONObject result = seen ? reply("confirmed", expected == null ? said.replace("Asked the projector to open", "The projector opened")
                : target.equals("stock-home") ? said : remote.installed(target).name + " is on screen.", "window_in_front") : sent(said);
        return result.put("after", new JSONObject().put("open_app", name(remote.front())));
    }

    /** The class of the screen that this opens, or null when Android does not say. */
    private String screenOf(Intent page) {
        if (page.getComponent() != null) {
            return page.getComponent().getClassName();
        }
        android.content.pm.ResolveInfo found = context.getPackageManager().resolveActivity(page, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return found == null ? null : found.activityInfo.targetActivity != null ? found.activityInfo.targetActivity : found.activityInfo.name;
    }

    private JSONObject powerMenu() throws JSONException {
        if (!HomeAccess.canPress()) {
            return cannotPress();
        }
        if (!HomeAccess.openPowerMenu()) {
            return failed("unsupported_by_system", true, "The projector did not open its power menu.", "Use its own remote.");
        }
        return reply("needs_user", "The power menu is open. Power off has to be chosen by the user.", "none").put("user_steps",
                new JSONArray().put("Choose Power off with the phone page's arrows or the projector's remote.")
                        .put("Turn the projector on again with its own remote. Nothing else can."));
    }

    // Arrows and typing

    static JSONObject cannotPress() throws JSONException {
        return failed("permission_missing", true, "Luma may not press keys yet.",
                "On the projector, turn on \"Luma: Home button and phone remote\" in Accessibility settings.");
    }

    /** Also true for a moment after Luma opened it, and until an ordinary app is seen again. */
    private boolean powerMenuOpen(String front) {
        if (front != null && SYSTEM.contains(front)) {
            return true;
        }
        long at = HomeAccess.powerMenuAt;
        if (at == 0) {
            return false;
        }
        if (SystemClock.elapsedRealtime() - at > MENU_SHOWS_MS && front != null
                && (front.equals(context.getPackageName()) || SETTINGS_NAMES.containsKey(front) || remote.installed(front) != null)) {
            HomeAccess.powerMenuAt = 0;
            return false;
        }
        return true;
    }

    /** Why this key may not be pressed now, or null. Back and Home only ever lead out of something. */
    private JSONObject refusal(String key) throws JSONException {
        if (key.equals("back") || key.equals("home")) {
            return null;
        }
        if (!ScreenAccess.on()) {
            return failed("permission_missing", true, "Luma cannot see whether the power menu is open, so it presses nothing.",
                    "On the projector, open Connections and choose Allow search in other apps.");
        }
        if (!within(CHANGE_MS, () -> ScreenAccess.appInFront() != null)) { // Between two apps there is none for a moment.
            return failed("busy", true, "Luma cannot see which app is open right now.", null);
        }
        JSONObject refused = refusalIn(ScreenAccess.appInFront());
        if (refused == null && key.equals("ok")) {
            settle();
            refused = ScreenAccess.needsOwner() ? ownersChoice() : null;
        }
        return refused;
    }

    /** The same for a screen that was just looked at, which saves asking a slow app again. The look must be the latest. */
    JSONObject refusal(String key, ScreenAccess.Look look) throws JSONException {
        JSONObject refused = refusalIn(look.app);
        return refused == null && key.equals("ok") && look.needsOwner() ? ownersChoice() : refused;
    }

    private JSONObject refusalIn(String front) throws JSONException {
        if (powerMenuOpen(front)) {
            return failed("power_menu_open", false, "The power menu or another system question is open. The user has to choose there.",
                    "Press back to close it.");
        }
        if (HomeActivity.showsPhones() || front != null && front.matches(ASKS_OWNER)) {
            return failed("not_allowed_for_this_assistant", false, "Only the user may choose on this page.",
                    "Use the projector's remote or the phone page here, or press back.");
        }
        return null;
    }

    private static JSONObject ownersChoice() throws JSONException {
        return failed("not_allowed_for_this_assistant", false,
                "OK here could buy, sign in, erase or change the projector's protection, so the user has to choose.",
                "Use the projector's remote or the phone page here. Arrows and back still work.");
    }

    /** The key before may still be moving the selection. OK must be judged on where it ends. */
    private static void settle() {
        SystemClock.sleep(SETTLE_MS);
        String[] last = {ScreenAccess.selection()};
        within(CHANGE_MS, () -> {
            SystemClock.sleep(LOOK_MS);
            String now = ScreenAccess.selection();
            boolean still = java.util.Objects.equals(now, last[0]);
            last[0] = now;
            return still;
        });
    }

    String press(String key) {
        return remote.press(new JSONArray().put(key), "");
    }

    private JSONObject keys(JSONObject args) throws JSONException {
        JSONArray keys = args.optJSONArray("keys");
        if (keys == null || keys.length() == 0 || keys.length() > MAX_KEYS) {
            return invalid("Give 1 to " + MAX_KEYS + " keys.");
        }
        for (int i = 0; i < keys.length(); i++) {
            if (!KEYS.contains(keys.optString(i))) {
                return invalid("Luma can press up, down, left, right, ok, back and home.");
            }
        }
        if (!HomeAccess.canPress()) {
            return cannotPress();
        }
        String front = remote.front(), selected = ScreenAccess.selection();
        for (int i = 0; i < keys.length(); i++) {
            String key = keys.getString(i);
            JSONObject refused = refusal(key);
            if (refused == null && !press(key).isEmpty()) {
                refused = failed("unsupported_by_system", false, "The projector did not accept " + key + ".", null);
            }
            if (refused != null) {
                return refused.put("data", new JSONObject().put("pressed", i));
            }
        }
        boolean moved = within(CHANGE_MS, () -> {
            String now = ScreenAccess.selection();
            return !remote.front().equals(front) || now != null && !now.equals(selected);
        });
        String said = "Pressed " + String.join(", ", strings(keys)) + ".";
        return (moved ? done(said) : sent(said + " Luma cannot see whether the selection moved in this app."))
                .put("before", new JSONObject().put("open_app", name(front)))
                .put("after", new JSONObject().put("open_app", name(remote.front())))
                .put("data", new JSONObject().put("pressed", keys.length()).put("change_seen", moved));
    }

    private String name(String front) {
        Apps.App app = remote.installed(front);
        return front.isEmpty() ? "Luma Home" : SETTINGS_NAMES.containsKey(front) ? SETTINGS_NAMES.get(front) : app == null ? front : app.name;
    }

    private static List<String> strings(JSONArray list) {
        String[] all = new String[list.length()];
        for (int i = 0; i < all.length; i++) {
            all[i] = list.optString(i);
        }
        return Arrays.asList(all);
    }

    private JSONObject scroll(JSONObject args) throws JSONException {
        String direction = args.optString("direction");
        int steps = args.optInt("steps", DEFAULT_STEPS);
        if (!ARROWS.contains(direction) || steps < 1 || steps > MAX_KEYS) {
            return invalid("Scroll up, down, left or right, 1 to " + MAX_KEYS + " steps.");
        }
        if (!HomeAccess.canPress()) {
            return cannotPress();
        }
        int moved = 0, pressed = 0;
        boolean end = false, seen = ScreenAccess.selection() != null;
        while (pressed < steps && !end) {
            String before = ScreenAccess.selection();
            JSONObject refused = refusal(direction);
            if (refused == null && !press(direction).isEmpty()) {
                refused = failed("unsupported_by_system", false, "The projector did not accept " + direction + ".", null);
            }
            if (refused != null) {
                return refused.put("data", new JSONObject().put("pressed", pressed).put("moved", moved));
            }
            pressed++;
            if (before == null) {
                continue; // This app shows no selection, so only the count is known.
            }
            if (within(STEP_MS, () -> !before.equals(ScreenAccess.selection()))) {
                moved++;
            } else {
                end = true;
            }
        }
        JSONObject data = new JSONObject().put("pressed", pressed).put("moved", seen ? moved : JSONObject.NULL)
                .put("reached_end", seen ? end : JSONObject.NULL);
        String said = !seen ? "Pressed " + direction + " " + pressed + " times. This app does not show Luma its selection."
                : "Moved " + direction + " " + moved + (moved == 1 ? " step" : " steps") + (end ? " and reached the end." : ".");
        return (seen ? done(said) : sent(said)).put("data", data);
    }

    /** The text is not logged, stored or put into the reply. */
    private JSONObject type(JSONObject args) throws JSONException {
        String text = args.optString("text").replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        if (text.isEmpty() || text.length() > MAX_TEXT) {
            return invalid("Give 1 to " + MAX_TEXT + " characters to type.");
        }
        JSONObject refused = refusal("type");
        if (refused != null) {
            return refused;
        }
        ScreenAccess.Typed typed = ScreenAccess.typeHere(text);
        if (typed == ScreenAccess.Typed.PRIVATE) {
            return failed("private_field", false,
                    "This page asks for a password, a sign-in, a number or a payment, so Luma types nothing here.",
                    "The user has to type it with the projector's remote.");
        }
        if (typed == ScreenAccess.Typed.NO_FIELD) {
            return failed("not_found", true, "No text field that Luma can type into is selected.",
                    "Select one with press_keys, or use search with the app's name.");
        }
        boolean submitted = args.optBoolean("submit") && ScreenAccess.submit();
        String said = (typed == ScreenAccess.Typed.CONFIRMED ? "The field now holds the text." : "Typed it. The app does not show Luma the result.")
                + (submitted ? " Then confirmed it." : args.optBoolean("submit") ? " This app offers no search action, so nothing was confirmed." : "");
        return (typed == ScreenAccess.Typed.CONFIRMED ? done(said) : sent(said)).put("data", new JSONObject().put("submitted", submitted));
    }

    // Wallpaper

    private JSONObject wallpaper(JSONObject args) throws JSONException {
        String source = args.optString("source"), before = Places.name(context);
        boolean decides = args.opt("keep") instanceof Boolean;
        DisplayMetrics screen = context.getResources().getDisplayMetrics();
        String said;
        switch (source) {
            case "next":
                if (!Places.next(context, screen.widthPixels, screen.heightPixels)) {
                    return failed("not_found", true, context.getString(R.string.photo_none), null);
                }
                said = "The wallpaper is now ";
                break;
            case "saved":
                if (!Places.showSaved(context, args.optString("photo_id"))) {
                    return failed("not_found", false, "That photo is not on the projector.", "Choose a photo_id from get_status.");
                }
                said = "The wallpaper is now ";
                break;
            case "url":
                try {
                    Places.showAddress(context, args.optString("url"), screen.widthPixels, screen.heightPixels);
                } catch (IllegalArgumentException e) {
                    return invalid(e.getMessage() + " The old wallpaper stays.");
                } catch (IOException e) {
                    return invalid("That address did not give a picture that Luma can use. It must be a JPEG, PNG or WebP of up to 6 MB."
                            + " The old wallpaper stays.");
                }
                said = "The wallpaper is now ";
                break;
            case "current":
                if (!decides) {
                    return invalid("Say whether to keep this wallpaper.");
                }
                said = "The wallpaper is ";
                break;
            default:
                return invalid("Choose next, saved, url or current.");
        }
        if (decides) {
            Places.keep(context, args.getBoolean("keep"));
        }
        HomeActivity.photoChanged();
        JSONObject now = Places.current(context);
        boolean kept = Places.kept(context), seen = source.equals("current") || !Places.name(context).equals(before)
                || source.equals("saved") || source.equals("url");
        String name = now == null ? "Luma's own landscape" : now.optString("name");
        said += name + (kept ? ". It stays." : ". A new place comes after 30 minutes.")
                + (Projector.get(context).foreground ? "" : " You see it on Luma Home.");
        return (seen ? done(said) : sent(said)).put("after", new JSONObject().put("name", name).put("kept", kept)
                .put("photo_id", now == null ? JSONObject.NULL : Places.id(now)));
    }
}
