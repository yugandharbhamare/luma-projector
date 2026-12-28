package dev.luma.home;

import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Jumps to a time in what is playing, with the player's own jump. It looks where the player is before and after, and asks
 * at most twice for the same time. A player that offers no jump gets none: Luma never sends many small skips instead.
 */
final class Seeker {
    /** Players jump to the nearest picture they can start from, which is often a few seconds away. */
    private static final long NEAR_MS = 5000;
    private static final long WAIT_MS = 4000;
    private static final long STAYS_MS = 600;
    private static final int TRIES = 2;
    static final long UNKNOWN = -1;

    /** What a player says about itself at one moment. It never holds the title. */
    static final class Player {
        final String app;
        final String state;
        /** Where it is now, worked out from the last report, or UNKNOWN. */
        final long positionMs;
        /** UNKNOWN also for a live stream. */
        final long lengthMs;
        final boolean canSeek;
        /** When the player last reported, on Android's own clock. */
        final long reportedAt;

        Player(String app, String state, long positionMs, long lengthMs, boolean canSeek, long reportedAt) {
            this.app = app;
            this.state = state;
            this.positionMs = positionMs;
            this.lengthMs = lengthMs;
            this.canSeek = canSeek;
            this.reportedAt = reportedAt;
        }

        boolean open() {
            return state.equals("playing") || state.equals("paused") || state.equals("buffering");
        }
    }

    interface Source {
        /** The player of the open app, or else one that is playing. Null when there is none. */
        Player player(String front);

        void seek(String app, long positionMs);
    }

    interface Names {
        String of(String app);
    }

    private final Source source;
    private final Names names;

    Seeker(Source source, Names names) {
        this.source = source;
        this.names = names;
    }

    JSONObject context(String front) throws JSONException {
        Player player = source.player(front);
        return player == null || !player.open() ? nothing() : Control.reply("confirmed", "Here is what is playing.", "media_session")
                .put("data", describe(player));
    }

    /** Takes position_ms, or by_ms from where it is now. */
    JSONObject seek(JSONObject args, String front) throws JSONException {
        Object to = args.opt("position_ms"), by = args.opt("by_ms");
        if ((to instanceof Number) == (by instanceof Number)) {
            return Control.invalid("Give either the time to go to, or how far to jump.");
        }
        Player before = source.player(front);
        if (before == null || !before.open()) {
            return nothing();
        }
        String name = names.of(before.app);
        if (!before.canSeek) {
            return Control.failed("unsupported_by_app", true, name + " does not let Luma jump to a time right now.",
                    "During an advertisement, try again after it. Otherwise use the projector's remote.").put("data", describe(before));
        }
        if (by instanceof Number && before.positionMs == UNKNOWN) {
            return Control.failed("position_unknown", true, name + " does not say where it is, so Luma cannot jump from there.",
                    "Give the time to go to instead.").put("data", describe(before));
        }
        long goal = to instanceof Number ? ((Number) to).longValue() : Math.max(0, before.positionMs + ((Number) by).longValue());
        if (goal < 0) {
            return Control.invalid("The time cannot be before the start.");
        }
        if (before.lengthMs != UNKNOWN && goal >= before.lengthMs) {
            return Control.invalid("That is past the end. It is " + time(before.lengthMs) + " long"
                    + (before.positionMs == UNKNOWN ? "." : ", and now at " + time(before.positionMs) + ".")).put("data", describe(before));
        }
        Player after = before;
        boolean there = false;
        for (int i = 0; i < TRIES && !there; i++) {
            long asked = SystemClock.elapsedRealtime();
            source.seek(before.app, goal);
            there = Control.within(WAIT_MS, () -> arrived(front, before, goal, asked));
            if (there) {
                // Some players name the new time at once and then stay where they were.
                SystemClock.sleep(STAYS_MS);
                there = arrived(front, before, goal, asked);
            }
            after = source.player(front);
            if (after == null || !same(before, after)) {
                break; // Something else plays now. Another jump would hit the wrong video.
            }
        }
        JSONObject result = there ? Control.reply("confirmed", name + " is now at " + time(after.positionMs) + ".", "media_session")
                : after != null && !same(before, after) ? Control.sent("Asked " + name + " to go to " + time(goal)
                        + ", but something else is playing now, perhaps an advertisement.")
                : Control.sent("Asked " + name + " to go to " + time(goal) + ". It has not confirmed that.");
        result.put("before", describe(before)).put("data", new JSONObject().put("asked_for", time(goal)));
        return after == null ? result : result.put("after", describe(after));
    }

    private boolean arrived(String front, Player before, long goal, long asked) {
        Player now = source.player(front);
        if (now == null || !same(before, now) || !now.open() || now.positionMs == UNKNOWN) {
            return false;
        }
        long played = now.state.equals("playing") ? SystemClock.elapsedRealtime() - asked : 0;
        boolean near = now.positionMs >= goal - NEAR_MS && now.positionMs <= goal + played + NEAR_MS;
        // An old report that happens to be near proves nothing, unless it was already there.
        return near && (now.reportedAt >= asked || Math.abs(before.positionMs - goal) <= NEAR_MS);
    }

    private static boolean same(Player one, Player other) {
        return one.app.equals(other.app) && (one.lengthMs == UNKNOWN || other.lengthMs == UNKNOWN
                || Math.abs(one.lengthMs - other.lengthMs) < 2000);
    }

    private static JSONObject nothing() throws JSONException {
        return Control.failed("not_found", true, "Nothing is playing that Luma can see.", null);
    }

    private JSONObject describe(Player player) throws JSONException {
        JSONObject about = new JSONObject().put("app", names.of(player.app)).put("playback", player.state).put("can_seek", player.canSeek);
        if (player.positionMs != UNKNOWN) {
            about.put("position", time(player.positionMs)).put("position_seconds", player.positionMs / 1000);
        }
        if (player.lengthMs != UNKNOWN) {
            about.put("duration", time(player.lengthMs)).put("duration_seconds", player.lengthMs / 1000);
        }
        return about;
    }

    /** 12:05 or 1:02:05. */
    static String time(long ms) {
        long seconds = ms / 1000, hours = seconds / 3600;
        return hours > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
