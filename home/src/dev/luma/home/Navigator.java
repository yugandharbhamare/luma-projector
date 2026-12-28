package dev.luma.home;

import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Goes to a choice by its name, through one menu or several, in one request. It looks before and after every key, so it
 * never replays a fixed list of keys. OK is pressed at most once for each name, only on the choice that was asked for, and
 * only where Control allows it. It ends at a limit, when it stops getting anywhere, or when a phone presses a key.
 */
final class Navigator {
    private static final int MAX_NAMES = 6;
    private static final int MAX_NAME = 80;
    private static final int MAX_KEYS = 60;
    /** With the wait for another assistant, still below the 25 seconds after which the assistant's side gives up. */
    private static final long LIMIT_MS = 17_000;
    private static final long MOVE_MS = 450;
    private static final long OPENS_MS = 3000;
    private static final long SETTLES_MS = 1500;
    private static final long VERIFY_MS = 2000;
    private static final long LOOK_MS = 60;

    private final Control control;
    private final Remote remote;
    private volatile boolean running, stopping;
    // One walk at a time: Control lets only one assistant press keys.
    private long end;
    private int keys, expected;
    private JSONArray chosen;
    /** The latest look. Each one asks the app for every item, which takes it 0.1 to 1.5 seconds, so none is wasted. */
    private ScreenAccess.Look look;

    Navigator(Control control, Remote remote) {
        this.control = control;
        this.remote = remote;
    }

    /** Ends a walk that another request started. */
    JSONObject stop() throws JSONException {
        if (!running) {
            return Control.done("Luma was not moving through any menu.");
        }
        stopping = true;
        return Control.within(VERIFY_MS, () -> !running) ? Control.done("Stopped. The screen stays where it was.")
                : Control.sent("Asked Luma to stop.");
    }

    /** Optionally opens a place, then chooses each name in turn. With press false, the last one is only selected. */
    JSONObject go(JSONObject args) throws JSONException {
        JSONArray path = args.optJSONArray("path");
        if (path == null || path.length() == 0 || path.length() > MAX_NAMES) {
            return Control.invalid("Give 1 to " + MAX_NAMES + " names, in the order to choose them.");
        }
        for (int i = 0; i < path.length(); i++) {
            String name = path.optString(i).trim();
            if (name.isEmpty() || name.length() > MAX_NAME) {
                return Control.invalid("Each name needs 1 to " + MAX_NAME + " characters.");
            }
        }
        if (!HomeAccess.canPress()) {
            return Control.cannotPress();
        }
        stopping = false;
        running = true;
        end = SystemClock.elapsedRealtime() + LIMIT_MS;
        keys = 0;
        expected = remote.presses;
        chosen = new JSONArray();
        try {
            JSONObject result = walk(args.optString("start"), path, args.optBoolean("press", true));
            JSONObject data = result.optJSONObject("data");
            return result.put("data", (data == null ? new JSONObject() : data).put("chosen", chosen).put("keys_pressed", keys));
        } finally {
            running = false;
        }
    }

    private JSONObject walk(String start, JSONArray path, boolean press) throws JSONException {
        if (!start.isEmpty()) {
            JSONObject opened = control.open(new JSONObject().put("target", start));
            if (!opened.getString("status").equals("confirmed")) {
                return opened.has("error") ? opened
                        : Control.failed("not_opened", true, "Luma did not see " + start.replace('_', ' ') + " open, so it chose nothing.", null);
            }
        }
        look = start.isEmpty() ? ScreenAccess.read() : settled(ScreenAccess.read());
        for (int i = 0; i < path.length(); i++) {
            String wanted = path.getString(i).trim();
            boolean last = i == path.length() - 1;
            JSONObject problem = select(wanted);
            if (problem != null) {
                return problem;
            }
            ScreenReader.Part choice = look.page.selected();
            String name = choice == null || look.page.nameOf(choice).isEmpty() ? wanted : look.page.nameOf(choice);
            if (last && !press) {
                chosen.put(name);
                return Control.reply("confirmed", name + " is selected. Nothing was pressed.", "accessibility_tree").put("data", control.about(look));
            }
            problem = press(wanted, name, last);
            if (problem != null) {
                return problem;
            }
        }
        throw new IllegalStateException("The last name always gives a reply.");
    }

    // Selecting

    /** Moves the selection to the choice with this name, and looks further down and up when it is not on screen. Null when done. */
    private JSONObject select(String wanted) throws JSONException {
        boolean numbered = wanted.matches("#\\d{1,3}"), asked = false;
        String numberedName = null;
        int missing = 0;
        /* Where each arrow was already tried, so that a menu which goes round ends the walk. */
        Set<String> tried = new HashSet<>();
        String search = "down";
        while (true) {
            JSONObject problem = control.unreadable(look);
            if (problem == null) {
                problem = ended(look);
            }
            if (problem != null) {
                return problem;
            }
            ScreenReader page = look.page;
            List<ScreenReader.Part> found = page.named(wanted);
            if (found.size() > 1) {
                return severalFit(wanted, found, look);
            }
            // A page that just moved can lack names for a moment. Looking again is better than walking away from the item.
            if (found.isEmpty() && page.lacksNames() && missing++ < 2) {
                SystemClock.sleep(LOOK_MS);
                look = ScreenAccess.read();
                continue;
            }
            ScreenReader.Part target = found.isEmpty() ? null : found.get(0);
            if (target != null && numbered) {
                // The number belongs to the list as it was. It must not end up on something else after a scroll.
                String name = page.nameOf(target);
                if (numberedName != null && !numberedName.equals(name)) {
                    return Control.failed("screen_changed", true, "The list moved, so number " + wanted.substring(1) + " is now something else.",
                            "Look at the options again.").put("data", control.about(look));
                }
                numberedName = name;
            }
            if (target == null && numbered) {
                return notFound(wanted, look);
            }
            if (target != null && target == page.selected()) {
                return null;
            }
            if (target != null && !ScreenReader.enabled(target)) {
                return Control.failed("not_available", false, page.nameOf(target) + " cannot be chosen right now.", null).put("data", control.about(look));
            }
            if (target != null && !asked) {
                asked = true;
                // Quicker than arrows, and it cannot press anything. The next look tells whether the app followed.
                if (ScreenReader.focus(target) && moved(page.position())) {
                    continue;
                }
            }
            if (page.selected() == null) {
                if (!tried.add("none")) {
                    return Control.failed("focus_unknown", true, "The app does not say which item is selected, so Luma cannot move to " + wanted + ".", null)
                            .put("data", control.about(look));
                }
                problem = arrow("down");
                moved(page.position());
            } else if (target != null) {
                String next = null;
                for (String arrow : page.toward(target)) {
                    next = next == null && tried.add(page.position() + arrow) ? arrow : next;
                }
                if (next == null) {
                    return Control.failed("cannot_reach", true, "Luma sees " + page.nameOf(target) + " but the arrows do not lead there.", null)
                            .put("data", control.about(look));
                }
                problem = arrow(next);
                moved(page.position());
            } else {
                boolean fresh = tried.add(page.position() + search);
                problem = fresh ? arrow(search) : null;
                if (problem == null && (!fresh || !moved(page.position()))) {
                    if (search.equals("up")) {
                        return notFound(wanted, look);
                    }
                    search = "up";
                }
            }
            if (problem != null) {
                return problem;
            }
        }
    }

    private JSONObject arrow(String key) throws JSONException {
        JSONObject refused = control.refusal(key, look);
        return refused != null ? refused : send(key);
    }

    private JSONObject send(String key) throws JSONException {
        if (!control.press(key).isEmpty()) {
            return Control.failed("unsupported_by_system", false, "The projector did not accept " + key + ".", null);
        }
        keys++;
        expected++;
        return null;
    }

    /** Waits for the selection to leave this place, and keeps what the screen shows then. */
    private boolean moved(String before) {
        return Control.within(MOVE_MS, () -> {
            ScreenAccess.Look now = look = ScreenAccess.read();
            return now != null && (now.page == null ? now.seen != ScreenAccess.Seen.NOTHING : !now.page.position().equals(before));
        });
    }

    /** Why the walk must not go on, or null. */
    private JSONObject ended(ScreenAccess.Look look) throws JSONException {
        JSONObject why = stopping ? Control.failed("stopped", true, "Stopped, as asked.", null)
                : remote.presses != expected ? Control.failed("interrupted", true, "Someone pressed a key on a phone, so Luma stopped.", null)
                : keys >= MAX_KEYS || SystemClock.elapsedRealtime() > end
                ? Control.failed("took_too_long", true, "This took too long, so Luma stopped on the way.", "Go on from the screen that is open now.") : null;
        return why == null ? null : why.put("data", control.about(look));
    }

    private JSONObject severalFit(String wanted, List<ScreenReader.Part> found, ScreenAccess.Look look) throws JSONException {
        JSONArray names = new JSONArray();
        for (ScreenReader.Part each : found) {
            names.put("#" + look.page.numberOf(each) + " " + look.page.nameOf(each));
        }
        return Control.failed("ambiguous", true, "Several items fit \"" + wanted + "\".", "Choose one by its full name, or by its number, such as #2.")
                .put("data", control.about(look).put("matches", names));
    }

    private JSONObject notFound(String wanted, ScreenAccess.Look look) throws JSONException {
        return Control.failed("not_found", true, "Luma found no \"" + wanted + "\" on this screen.",
                "Look at the options on screen. Rows that go on sideways are searched only as far as they show.").put("data", control.about(look));
    }

    // Pressing

    /** Presses OK once and looks what came of it. Null when the next name can be looked for. */
    private JSONObject press(String wanted, String name, boolean last) throws JSONException {
        // Two looks that show the same, so OK is judged on where the selection came to rest, and pressed there.
        boolean still = rested();
        ScreenAccess.Look before = look;
        JSONObject refused = control.unreadable(before);
        if (refused == null && !still) {
            refused = Control.failed("screen_changed", true, "The screen kept changing, so Luma pressed nothing.", null);
        }
        if (refused == null) {
            refused = control.refusal("ok", before);
        }
        if (refused == null) {
            refused = ended(before);
        }
        if (refused != null) {
            return refused.has("data") ? refused : refused.put("data", new JSONObject().put("selected", name));
        }
        ScreenReader.Part choice = before.page.selected();
        if (choice == null || !before.page.named(wanted).contains(choice)) {
            return Control.failed("screen_changed", true, "The selection moved away from " + name + ", so Luma pressed nothing.", null)
                    .put("data", control.about(before));
        }
        Boolean wasOn = ScreenReader.checked(choice);
        String was = state(before);
        refused = send("ok");
        if (refused != null) {
            return refused;
        }
        boolean changed = Control.within(OPENS_MS, () -> {
            ScreenAccess.Look now = look = ScreenAccess.read();
            return now != null && now.seen != ScreenAccess.Seen.NOTHING && !state(now).equals(was);
        });
        ScreenAccess.Look after = look = settled(look);
        if (!changed) {
            JSONObject result = last ? Control.sent("Pressed OK on " + name + ". Luma sees no change on the screen.")
                    : Control.failed("not_opened", false, "Pressed OK on " + name + ", but nothing opened.", null);
            return after == null || after.app == null ? result : result.put("data", control.about(after));
        }
        chosen.put(name);
        if (!last) {
            return null;
        }
        JSONObject data = after == null || after.app == null ? new JSONObject() : control.about(after);
        String said = "Chose " + name + ".";
        ScreenReader.Part now = after == null || after.page == null ? null : after.page.selected();
        if (wasOn != null && now != null && after.page.nameOf(now).equals(name) && ScreenReader.checked(now) != null) {
            data.put("checked", ScreenReader.checked(now));
            said = name + " is now " + (ScreenReader.checked(now) ? "on." : "off.");
        } else if (after != null && after.seen != ScreenAccess.Seen.READ) {
            said += " Another screen opened, and Luma cannot read it.";
        } else if (after != null && !after.page.hasChoices()) {
            said += " It opened a screen on which Luma sees no items to choose.";
        } else if (!data.isNull("screen")) {
            said += " The screen is now " + data.getString("screen") + ".";
        }
        return Control.reply("confirmed", said, "accessibility_tree").put("data", data);
    }

    private static String state(ScreenAccess.Look look) {
        return look.app + "\n" + look.activity + "\n" + look.seen + "\n" + (look.page == null ? "" : look.page.content());
    }

    /** Waits until two looks in a row show the same, because a page often fills in pieces. */
    private static ScreenAccess.Look settled(ScreenAccess.Look first) {
        ScreenAccess.Look[] last = {first};
        Control.within(SETTLES_MS, () -> {
            SystemClock.sleep(LOOK_MS);
            ScreenAccess.Look now = ScreenAccess.read();
            boolean same = now == null || last[0] != null && now.seen == ScreenAccess.Seen.READ && state(now).equals(state(last[0]));
            last[0] = now;
            return same;
        });
        return last[0];
    }

    private boolean rested() {
        return Control.within(SETTLES_MS, () -> {
            ScreenAccess.Look last = look;
            SystemClock.sleep(LOOK_MS);
            look = ScreenAccess.read();
            return look == null || look.page != null && last.page != null && look.page.position().equals(last.page.position());
        });
    }

    // Checking

    /** Compares the screen with what the assistant expects, and waits a moment for it. It presses nothing. */
    JSONObject verify(JSONObject args) throws JSONException {
        List<String> parts = new ArrayList<>();
        for (String part : new String[] {"screen", "focused", "option"}) {
            if (!args.optString(part).trim().isEmpty()) {
                parts.add(part);
            }
        }
        if (parts.isEmpty()) {
            return Control.invalid("Say which screen, focused item or option to expect.");
        }
        ScreenAccess.Look[] look = {null};
        List<String> wrong = new ArrayList<>();
        Control.within(VERIFY_MS, () -> {
            look[0] = ScreenAccess.read();
            wrong.clear();
            for (String part : parts) {
                if (look[0] == null || look[0].page == null || !fits(look[0], part, args.optString(part).trim())) {
                    wrong.add(part);
                }
            }
            return wrong.isEmpty();
        });
        JSONObject unreadable = control.unreadable(look[0]);
        if (unreadable != null) {
            return unreadable;
        }
        JSONObject data = control.about(look[0]);
        return wrong.isEmpty() ? Control.reply("confirmed", "The screen is as expected.", "accessibility_tree").put("data", data)
                : Control.failed("not_as_expected", true, "The screen is not as expected: " + String.join(", ", wrong) + ".", null)
                .put("data", data.put("not_as_expected", new JSONArray(wrong)));
    }

    private boolean fits(ScreenAccess.Look look, String part, String wanted) {
        if (part.equals("screen")) {
            JSONObject about;
            try {
                about = control.about(look);
            } catch (JSONException e) {
                return false;
            }
            return ScreenReader.sameWords(about.optString("screen"), wanted) || ScreenReader.sameWords(about.optString("app"), wanted);
        }
        List<ScreenReader.Part> found = look.page.named(wanted);
        return part.equals("focused") ? found.contains(look.page.selected()) : !found.isEmpty();
    }
}
