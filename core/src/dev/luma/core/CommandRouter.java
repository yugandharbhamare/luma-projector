package dev.luma.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/** The single entry point for commands, whichever route they arrive on. See contract/commands.json. */
public final class CommandRouter {
    public enum Route { LOCAL, ASSISTANT }

    public static final long MAX_LIFETIME_MS = 30_000;
    private static final int REMEMBERED_IDS = 500;

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final Pattern SAVED_ID = Pattern.compile("[a-z0-9-]{1,64}");
    private static final List<String> NAVIGATION = Arrays.asList("up", "down", "left", "right", "ok", "back", "home");
    private static final List<String> MEDIA = Arrays.asList("pause", "resume", "seek");
    private static final List<String> LATER =
            Arrays.asList("open_app", "type_text", "show_choices", "select_choice", "clear_display");

    private final Device device;
    private final Map<String, Video> videos;
    private final LongSupplier clock;
    private final Map<String, Long> seen = new LinkedHashMap<String, Long>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > REMEMBERED_IDS;
        }
    };
    private Video requested;

    public CommandRouter(Device device, Map<String, Video> videos, LongSupplier clock) {
        this.device = device;
        this.videos = videos;
        this.clock = clock;
    }

    public synchronized JSONObject handle(Route route, String body) {
        String requestId = null;
        try {
            JSONObject request;
            try {
                request = new JSONObject(body);
            } catch (JSONException e) {
                return failed(null, "invalid_request");
            }
            Object id = request.opt("request_id");
            Object command = request.opt("command");
            if (!(id instanceof String) || !REQUEST_ID.matcher((String) id).matches() || !(command instanceof String)) {
                return failed(null, "invalid_request");
            }
            requestId = (String) id;
            Object rawArgs = request.opt("args");
            JSONObject args = rawArgs instanceof JSONObject ? (JSONObject) rawArgs : null;
            if (args == null) {
                return failed(requestId, "invalid_arguments");
            }
            if (command.equals("get_status")) {
                return args.length() == 0 ? status(requestId) : failed(requestId, "invalid_arguments");
            }
            if (LATER.contains(command)) {
                return failed(requestId, "unsupported");
            }
            if (command.equals("navigate") && route != Route.LOCAL) {
                return failed(requestId, "not_allowed");
            }
            String timing = checkTiming(requestId, request);
            if (timing != null) {
                return failed(requestId, timing);
            }
            switch ((String) command) {
                case "play_video":
                    return playVideo(requestId, args);
                case "media_control":
                    return mediaControl(requestId, args);
                case "navigate":
                    return navigate(requestId, args);
                default:
                    return failed(requestId, "unknown_command");
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private String checkTiming(String requestId, JSONObject request) {
        Object expiry = request.opt("expires_at");
        if (!(expiry instanceof Long) && !(expiry instanceof Integer)) {
            return "invalid_expiry";
        }
        long expiresAt = ((Number) expiry).longValue();
        long now = clock.getAsLong();
        if (expiresAt <= now) {
            return "expired";
        }
        if (expiresAt > now + MAX_LIFETIME_MS) {
            return "invalid_expiry";
        }
        return seen.put(requestId, expiresAt) == null ? null : "duplicate";
    }

    private JSONObject playVideo(String requestId, JSONObject args) throws JSONException {
        String savedId = onlyString(args, "saved_id");
        if (savedId == null || !SAVED_ID.matcher(savedId).matches()) {
            return failed(requestId, "invalid_arguments");
        }
        Video video = videos.get(savedId);
        if (video == null) {
            return failed(requestId, "unknown_video");
        }
        if (!video.playable()) {
            return failed(requestId, "unverified_video");
        }
        boolean visible = device.isForeground();
        if (!device.openYouTube(video.youtubeId)) {
            return failed(requestId, "app_not_installed");
        }
        requested = video;
        // Android drops a blocked background launch silently, so it is never reported as launched.
        return visible
                ? reply(requestId, "launched", null).put("message", "Opened YouTube. Playback unconfirmed.")
                : reply(requestId, "unknown", "background_launch_unconfirmed")
                        .put("message", "Asked Android to open YouTube. It may have been blocked.");
    }

    private JSONObject mediaControl(String requestId, JSONObject args) throws JSONException {
        Object action = args.opt("action");
        boolean seek = "seek".equals(action);
        Object position = args.opt("position_ms");
        boolean validPosition = (position instanceof Integer || position instanceof Long)
                && ((Number) position).longValue() >= 0 && ((Number) position).longValue() <= 86_400_000;
        if (!(action instanceof String) || !MEDIA.contains(action) || !keysWithin(args, "action", "position_ms")
                || (seek ? !validPosition : args.has("position_ms"))) {
            return failed(requestId, "invalid_arguments");
        }
        Device.Media media = device.media();
        if (media == null) {
            return failed(requestId, "no_media_session");
        }
        if (!media.actions.contains(action)) {
            return failed(requestId, "unsupported");
        }
        boolean sent = device.mediaControl((String) action, seek ? ((Number) position).longValue() : 0);
        return sent ? reply(requestId, "accepted", null) : failed(requestId, "no_media_session");
    }

    private JSONObject navigate(String requestId, JSONObject args) throws JSONException {
        String action = onlyString(args, "action");
        if (action == null || !NAVIGATION.contains(action)) {
            return failed(requestId, "invalid_arguments");
        }
        if (!device.canNavigate()) {
            return failed(requestId, "permission_missing");
        }
        return device.navigate(action) ? reply(requestId, "accepted", null) : failed(requestId, "rejected_by_android");
    }

    private JSONObject status(String requestId) throws JSONException {
        Device.Media media = device.media();
        JSONObject out = reply(requestId, "accepted", null);
        out.put("device_time_ms", clock.getAsLong());
        out.put("connectivity", "online");
        out.put("screen_revision", 0);
        JSONArray actions = new JSONArray().put("play_video");
        if (media != null && !media.actions.isEmpty()) {
            actions.put("media_control");
        }
        if (device.canNavigate()) {
            actions.put("navigate");
        }
        out.put("supported_actions", actions);
        out.put("playback", playback(media));
        return out;
    }

    /** Another video's title is private, so a mismatch is reported without saying what is on screen. */
    private JSONObject playback(Device.Media media) throws JSONException {
        JSONObject out = new JSONObject();
        if (requested != null) {
            out.put("requested", requested.id);
        }
        String basis = requested == null || media == null ? null : identityBasis(requested, media);
        if (media == null) {
            return out.put("state", "unknown").put("identity", "unavailable");
        }
        out.put("identity", basis == null ? "unconfirmed" : "confirmed");
        if (basis == null) {
            return out.put("state", "unknown").put("session_state", media.state);
        }
        out.put("identity_basis", basis);
        out.put("title", requested.title);
        out.put("position_ms", media.positionMs);
        return out.put("state", media.state.equals("playing") ? "playing" : "unknown").put("session_state", media.state);
    }

    static String identityBasis(Video video, Device.Media media) {
        if (video.youtubeId.equals(media.mediaId)) {
            return "media_id";
        }
        // A title match is weaker than an ID match, so the basis is always reported with it.
        return media.title != null && normalise(media.title).equals(normalise(video.title)) ? "title" : null;
    }

    private static String normalise(String title) {
        return title.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    private static String onlyString(JSONObject args, String key) {
        Object value = args.opt(key);
        return args.length() == 1 && value instanceof String ? (String) value : null;
    }

    private static boolean keysWithin(JSONObject args, String... allowed) {
        Set<String> names = new HashSet<>(Arrays.asList(allowed));
        for (Iterator<String> keys = args.keys(); keys.hasNext(); ) {
            if (!names.contains(keys.next())) {
                return false;
            }
        }
        return true;
    }

    private static JSONObject failed(String requestId, String reason) throws JSONException {
        return reply(requestId, "failed", reason);
    }

    private static JSONObject reply(String requestId, String state, String reason) throws JSONException {
        JSONObject out = new JSONObject();
        out.put("request_id", requestId == null ? JSONObject.NULL : requestId);
        out.put("state", state);
        if (reason != null) {
            out.put("reason", reason);
        }
        return out;
    }
}
