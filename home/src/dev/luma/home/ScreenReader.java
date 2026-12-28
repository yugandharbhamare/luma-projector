package dev.luma.home;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Says what one screen shows: its title, its choices, and which one is selected. It only reads, once for each request,
 * and keeps nothing. What the app does not tell Android is reported as missing, never guessed. Fields that are false or
 * unknown are left out, which keeps the answer short.
 */
final class ScreenReader {
    private static final int MAX_NODES = 1500;
    private static final int MAX_CHOICES = 60;
    private static final int MAX_LABEL = 80;
    /** Android's bar and shade hold notifications, which are nobody else's business. */
    static final String SYSTEM_UI = "com.android.systemui";
    private static final Pattern TITLE_ID = Pattern.compile("(decor_|action_bar_|toolbar_|page_|screen_|header_)?title(_text|_view)?");
    private static final Pattern EMAIL = Pattern.compile("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(\\.[\\p{L}\\p{N}-]+)+");
    private static final Pattern HARDWARE = Pattern.compile("(?i)\\b[0-9a-f]{2}([:-][0-9a-f]{2}){5}\\b");
    private static final Pattern ADDRESS = Pattern.compile("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b");
    /** Phone and card numbers and sign-in codes. Years, sizes and times are shorter. */
    private static final Pattern NUMBER = Pattern.compile(
            "(?<!\\d)(?!(?:19|20)\\d\\d[ -](?:19|20)\\d\\d(?![ -]?\\d))\\+?\\d(?:[ -]?\\d){5,}");

    /** The value beside such a name belongs to this one device. */
    private static final Pattern SERIAL = Pattern.compile("(?i)\\b(serial|imei|device id|sn)\\b");

    /** One visible node, with its place in the tree. */
    static final class Part {
        final AccessibilityNodeInfo node;
        final Part parent;
        final Rect place = new Rect();
        final List<Part> parts = new ArrayList<>();
        boolean choice;

        Part(AccessibilityNodeInfo node, Part parent) {
            this.node = node;
            this.parent = parent;
            node.getBoundsInScreen(place);
        }
    }

    private final int width;
    private final int height;
    private final Part top;
    private final List<Part> all = new ArrayList<>();
    private final List<Part> choices = new ArrayList<>();
    private final List<Part> lists = new ArrayList<>();
    private final Map<Part, String> ids = new HashMap<>();
    /** Words that stand beside what they name: under a tile, or above a list. */
    private final Map<Part, Part> captions = new HashMap<>();
    private final Map<Part, int[]> grid = new HashMap<>();
    private final Part selected;
    private final boolean cut;

    ScreenReader(AccessibilityNodeInfo root, int width, int height) {
        this.width = width;
        this.height = height;
        top = new Part(root, null);
        all.add(top);
        for (int i = 0; i < all.size() && all.size() < MAX_NODES; i++) {
            Part part = all.get(i);
            for (int c = 0; c < part.node.getChildCount(); c++) {
                AccessibilityNodeInfo child = part.node.getChild(c);
                if (child != null && child.isVisibleToUser()) {
                    Part next = new Part(child, part);
                    part.parts.add(next);
                    all.add(next);
                }
            }
        }
        for (int i = all.size() - 1; i >= 0; i--) { // The innermost first.
            Part part = all.get(i);
            if (part.node.isScrollable() || part.node.getCollectionInfo() != null) {
                lists.add(0, part);
            }
            part.choice = isChoice(part);
        }
        collect(top);
        findCaptions();
        cut = choices.size() > MAX_CHOICES || all.size() >= MAX_NODES;
        arrange();
        selected = findSelected();
        keepNearSelected();
        for (Part choice : choices) {
            ids.put(choice, unusedId(slug(label(choice)), "item"));
        }
        for (Part list : lists) {
            ids.put(list, unusedId(listName(list).isEmpty() ? viewId(list) : slug(listName(list)), "list"));
        }
    }

    // Finding the choices

    /**
     * Something the remote can select or press. A row around one switch is one choice. A row around several is only a
     * group, and so is a list.
     */
    private boolean isChoice(Part part) {
        AccessibilityNodeInfo node = part.node;
        Rect seen = new Rect(part.place);
        boolean big = (long) part.place.width() * part.place.height() >= (long) width * height / 2;
        if (!node.isFocusable() && !node.isClickable() || node.isScrollable() || node.getCollectionInfo() != null || big
                || !seen.intersect(0, 0, width, height) || seen.width() < width / 50 || seen.height() < height / 36) {
            return false;
        }
        return countChoices(part) < 2;
    }

    private static int countChoices(Part part) {
        int count = 0;
        for (Part child : part.parts) {
            count += child.choice ? 1 : countChoices(child);
        }
        return count;
    }

    private void collect(Part part) {
        if (part.choice) {
            choices.add(part);
            return;
        }
        for (Part child : part.parts) {
            collect(child);
        }
    }

    /** This projector's own settings put the name of each tile under it, and the name of each group above it. */
    private void findCaptions() {
        for (Part choice : choices) {
            Part next = nameBelow(choice);
            if (next != null && next.place.centerX() >= choice.place.left && next.place.centerX() <= choice.place.right) {
                captions.put(choice, next);
            }
        }
        // The name of the selected tile moves sideways when it is long, even over its neighbour's, which is then missing.
        // Where the other tiles show that a name follows each tile, the order tells whose it is, and never the place.
        for (Part choice : choices) {
            Part next = captions.containsKey(choice) ? null : nameBelow(choice);
            if (next != null && namedTilesIn(choice.parent) >= 2) {
                captions.put(choice, next);
            }
        }
        for (Part list : lists) {
            Part before = beside(list, -1);
            if (before != null && !captions.containsValue(before) && before.place.bottom <= list.place.top
                    && list.place.top - before.place.bottom <= height / 12) {
                captions.put(list, before);
            }
        }
    }

    private Part nameBelow(Part tile) {
        Part next = beside(tile, 1);
        return words(tile).isEmpty() && next != null && next.place.top >= tile.place.centerY()
                && next.place.top - tile.place.bottom <= height / 12 ? next : null;
    }

    private int namedTilesIn(Part group) {
        int count = 0;
        for (Part part : group.parts) {
            Part name = captions.get(part);
            count += name != null && Math.abs(name.place.centerX() - part.place.centerX()) <= part.place.width() / 4 ? 1 : 0;
        }
        return count;
    }

    private static boolean isPlainText(Part part) {
        return !part.choice && part.parts.isEmpty() && !part.node.isEditable() && !clean(part.node.getText()).isEmpty();
    }

    /** The plain text next to this part in the tree, or null. */
    private static Part beside(Part part, int step) {
        List<Part> row = part.parent == null ? new ArrayList<>() : part.parent.parts;
        int at = row.indexOf(part) + step;
        Part next = at < 0 || at >= row.size() ? null : row.get(at);
        return next != null && isPlainText(next) ? next : null;
    }

    /** Rows from top to bottom, and columns from left to right. */
    private void arrange() {
        choices.sort((a, b) -> Integer.compare(a.place.centerY(), b.place.centerY()));
        List<Part> sorted = new ArrayList<>();
        List<Part> row = new ArrayList<>();
        int number = 0;
        for (int i = 0; i <= choices.size(); i++) {
            Part next = i < choices.size() ? choices.get(i) : null;
            if (!row.isEmpty() && (next == null || next.place.centerY() >= row.get(0).place.bottom
                    || row.get(0).place.centerY() < next.place.top)) {
                row.sort((a, b) -> Integer.compare(a.place.left, b.place.left));
                number++;
                for (int column = 0; column < row.size(); column++) {
                    grid.put(row.get(column), new int[] {number, column + 1});
                }
                sorted.addAll(row);
                row.clear();
            }
            if (next != null) {
                row.add(next);
            }
        }
        choices.clear();
        choices.addAll(sorted);
    }

    /** The choice that has the focus, or a part of it has. Null when the app does not say, or names several. */
    private Part findSelected() {
        Part found = null;
        for (Part choice : choices) {
            if (hasFocus(choice)) {
                if (found != null) {
                    return null;
                }
                found = choice;
            }
        }
        return found;
    }

    private static boolean hasFocus(Part part) {
        if (part.node.isFocused()) {
            return true;
        }
        for (Part child : part.parts) {
            if (hasFocus(child)) {
                return true;
            }
        }
        return false;
    }

    private void keepNearSelected() {
        if (choices.size() > MAX_CHOICES) {
            int from = Math.max(0, Math.min(choices.indexOf(selected) - MAX_CHOICES / 2, choices.size() - MAX_CHOICES));
            List<Part> kept = new ArrayList<>(choices.subList(from, from + MAX_CHOICES));
            choices.clear();
            choices.addAll(kept);
        }
    }

    // Words

    private static List<String> words(Part part) {
        List<String> words = new ArrayList<>();
        addWords(part, words);
        return words;
    }

    private static void addWords(Part part, List<String> words) {
        AccessibilityNodeInfo node = part.node;
        // For a field this is what it is for, never what was typed into it.
        CharSequence text = node.isPassword() ? null : node.isEditable() ? node.getHintText() : node.getText();
        CharSequence said = node.isPassword() ? null : node.getContentDescription();
        // A description on the row speaks for the whole row.
        String clean = clean(said != null && said.toString().trim().length() > 0 ? said : text);
        if (!clean.isEmpty() && !words.contains(clean)) {
            words.add(clean);
        }
        for (Part child : part.parts) {
            addWords(child, words);
        }
    }

    /** One short line without addresses, numbers and codes that belong to a person or a device. */
    static String clean(CharSequence given) {
        if (given == null) {
            return "";
        }
        String text = given.toString().replaceAll("[\\p{Cntrl}\\p{Cf}\\s]+", " ").trim();
        text = EMAIL.matcher(text).replaceAll("[email removed]");
        text = HARDWARE.matcher(text).replaceAll("[address removed]");
        text = ADDRESS.matcher(text).replaceAll("[address removed]");
        text = NUMBER.matcher(text).replaceAll("[number removed]");
        return text.length() <= MAX_LABEL ? text : text.substring(0, MAX_LABEL - 1).trim() + "…";
    }

    private String label(Part part) {
        List<String> words = words(captions.getOrDefault(part, part));
        return words.isEmpty() ? "" : words.get(0);
    }

    /** What the app calls a list, or the text above it. Never what is in it. */
    private String listName(Part list) {
        String said = clean(list.node.getContentDescription());
        return !said.isEmpty() || !captions.containsKey(list) ? said : clean(captions.get(list).node.getText());
    }

    private static String viewId(Part part) {
        String id = part.node.getViewIdResourceName();
        return id == null ? "" : id.substring(id.indexOf('/') + 1).toLowerCase(Locale.ROOT);
    }

    private static String slug(String label) {
        String slug = label.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", "-").replaceAll("^-|-$", "");
        return slug.length() <= 40 ? slug : slug.substring(0, 40);
    }

    private String unusedId(String wanted, String otherwise) {
        String base = wanted.isEmpty() ? otherwise : wanted, id = base;
        for (int number = 2; ids.containsValue(id); number++) {
            id = base + "-" + number;
        }
        return id;
    }

    // Answers

    boolean saysNothing() {
        for (Part choice : choices) {
            if (!label(choice).isEmpty()) {
                return false;
            }
        }
        return texts().isEmpty();
    }

    /** Words on the page that belong to no choice, from top to bottom. */
    private List<Part> texts() {
        List<Part> texts = new ArrayList<>();
        for (Part part : all) {
            boolean inside = false;
            for (Part choice : choices) {
                inside |= captions.get(choice) == part;
            }
            for (Part around = part; around != null; around = around.parent) {
                inside |= around.choice;
            }
            if (!inside && !part.node.isEditable() && !clean(part.node.getText()).isEmpty()) {
                texts.add(part);
            }
        }
        texts.sort((a, b) -> Integer.compare(a.place.top, b.place.top));
        return texts;
    }

    /** The title that the page gives itself, with where it came from, or null. */
    private String[] title() {
        Part best = null;
        for (Part part : texts()) {
            boolean named = part.node.isHeading() || TITLE_ID.matcher(viewId(part)).matches();
            // Android TV's settings show two pages side by side. The selection tells which one is in use.
            if (named && (best == null || selected != null && sideways(part) < sideways(best))) {
                best = part;
            }
        }
        if (best != null) {
            return new String[] {clean(best.node.getText()), "title_on_page"};
        }
        for (Part part : all) {
            String pane = clean(part.node.getPaneTitle());
            if (!pane.isEmpty()) {
                return new String[] {pane, "pane_title"};
            }
        }
        for (Part part : texts()) {
            // With several named groups, the name above one of them is not the page's.
            if (groups() > 1 && captions.containsValue(part)) {
                continue;
            }
            if (part.place.top < height / 4 && (choices.isEmpty() || part.place.bottom <= choices.get(0).place.top)) {
                return new String[] {clean(part.node.getText()), "text_at_top"};
            }
        }
        return null;
    }

    private int groups() {
        int groups = 0;
        for (Part list : lists) {
            groups += captions.containsKey(list) ? 1 : 0;
        }
        return groups;
    }

    private int sideways(Part part) {
        return Math.max(0, Math.max(part.place.left - selected.place.right, selected.place.left - part.place.right));
    }

    /** The title, the selection and how far it can be trusted. The window's own title is only a fallback. */
    JSONObject about(CharSequence windowTitle) throws JSONException {
        String[] title = title();
        String window = clean(windowTitle);
        JSONArray limits = new JSONArray();
        Set<String> names = new HashSet<>();
        boolean alike = false, unnamed = false;
        for (Part choice : choices) {
            unnamed |= label(choice).isEmpty();
            alike |= !label(choice).isEmpty() && !names.add(label(choice));
        }
        if (choices.isEmpty()) {
            limits.put("The app names no choices on this screen.");
        } else if (selected == null) {
            limits.put("The app does not say which item is selected.");
        }
        if (unnamed) {
            limits.put("Some items have no name.");
        }
        if (alike) {
            limits.put("Several items have the same name.");
        }
        if (cut) {
            limits.put("There are more items than Luma lists.");
        }
        boolean dialog = !top.place.isEmpty() && (long) top.place.width() * top.place.height() < (long) width * height * 9 / 10;
        JSONObject about = new JSONObject()
                .put("screen", title != null ? title[0] : window.isEmpty() ? JSONObject.NULL : window)
                .put("focused", selected == null ? JSONObject.NULL : name(selected))
                .put("confidence", limits.length() == 0 ? "high" : choices.isEmpty() || selected == null ? "low" : "medium");
        if (title != null || !window.isEmpty()) {
            about.put("screen_name_from", title != null ? title[1] : "window_title");
        }
        if (dialog) {
            about.put("dialog", true);
        }
        return limits.length() == 0 ? about : about.put("limits", limits);
    }

    private Object name(Part part) {
        String label = label(part);
        return label.isEmpty() ? JSONObject.NULL : label;
    }

    /** Only what a person needs to choose. */
    JSONArray options() throws JSONException {
        JSONArray options = new JSONArray();
        for (int i = 0; i < choices.size(); i++) {
            options.put(brief(i));
        }
        return options;
    }

    private JSONObject brief(int index) throws JSONException {
        Part choice = choices.get(index);
        List<String> words = words(choice);
        JSONObject option = new JSONObject().put("number", index + 1).put("id", ids.get(choice)).put("label", name(choice));
        if (!words.isEmpty()) {
            words.removeIf(word -> label(choice).contains(word)); // A description often repeats the texts in the row.
        }
        if (!words.isEmpty()) {
            option.put("detail", SERIAL.matcher(label(choice)).find() ? "[number removed]" : clean(String.join(", ", words)));
        }
        if (choice == selected) {
            option.put("focused", true);
        }
        if (any(choice, AccessibilityNodeInfo::isSelected)) {
            option.put("selected", true);
        }
        Part tick = first(choice, AccessibilityNodeInfo::isCheckable);
        if (tick != null) {
            option.put("checked", tick.node.isChecked());
        }
        return choice.node.isEnabled() ? option : option.put("enabled", false);
    }

    /** The selected choice with its details, or null. */
    JSONObject focused() throws JSONException {
        return selected == null ? null : full(choices.indexOf(selected));
    }

    JSONArray elements() throws JSONException {
        JSONArray elements = new JSONArray();
        for (int i = 0; i < choices.size(); i++) {
            elements.put(full(i));
        }
        return elements;
    }

    private JSONObject full(int index) throws JSONException {
        Part choice = choices.get(index);
        int[] at = grid.get(choice);
        JSONObject element = brief(index).put("row", at[0]).put("column", at[1]).put("bounds", bounds(choice.place));
        String kind = kind(choice);
        if (kind != null) {
            element.put("kind", kind);
        }
        for (Part around = choice.parent; around != null; around = around.parent) {
            if (ids.containsKey(around)) {
                element.put("in", ids.get(around));
                break;
            }
        }
        JSONArray actions = new JSONArray();
        if (choice.node.isClickable()) {
            actions.put("click");
        }
        if (choice.node.isLongClickable()) {
            actions.put("long_click");
        }
        if (choice.node.isFocusable()) {
            actions.put("focus");
        }
        return element.put("actions", actions);
    }

    private static String kind(Part choice) {
        if (choice.node.isEditable()) {
            return "text_field";
        }
        String[] kinds = {"Switch", "CheckBox", "RadioButton", "SeekBar", "Button"};
        for (String kind : kinds) {
            if (first(choice, node -> String.valueOf(node.getClassName()).endsWith(kind)) != null) {
                return kind.toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    /** The lists on screen, and which way each one goes on. */
    JSONArray lists() throws JSONException {
        JSONArray found = new JSONArray();
        for (Part list : lists) {
            Set<Integer> can = new HashSet<>();
            for (AccessibilityAction action : list.node.getActionList()) {
                can.add(action.getId());
            }
            JSONObject entry = new JSONObject().put("id", ids.get(list)).put("bounds", bounds(list.place))
                    .put("scrollable", list.node.isScrollable())
                    .put("label", listName(list).isEmpty() ? null : listName(list))
                    .put("more_after", can.contains(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                    .put("more_before", can.contains(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD));
            for (Part around = list.parent; around != null; around = around.parent) {
                if (ids.containsKey(around)) {
                    entry.put("in", ids.get(around));
                    break;
                }
            }
            found.put(entry);
        }
        return found;
    }

    // For moving to a choice by its name

    /** The choices that this name fits: the same name, or else the choices whose name has all of its words. "#2" is the second. */
    List<Part> named(String wanted) {
        List<Part> same = new ArrayList<>(), close = new ArrayList<>();
        if (wanted.matches("#\\d{1,3}")) {
            int number = Integer.parseInt(wanted.substring(1));
            return number < 1 || number > choices.size() ? same : new ArrayList<>(choices.subList(number - 1, number));
        }
        List<String> words = nameWords(wanted);
        for (Part choice : choices) {
            String label = label(choice);
            // A list row may read out its state after its name, as in "Home network, Connected".
            for (String name : new String[] {label, label.split(",")[0]}) {
                List<String> has = nameWords(name);
                if (words.isEmpty() || has.isEmpty()) {
                    continue;
                }
                if (String.join("", has).equals(String.join("", words))) {
                    if (!same.contains(choice)) {
                        same.add(choice);
                    }
                } else if (has.containsAll(words) && !close.contains(choice)) {
                    close.add(choice);
                }
            }
        }
        return same.isEmpty() ? close : same;
    }

    private static List<String> nameWords(String name) {
        List<String> words = new ArrayList<>(List.of(slug(name.replaceAll("(?i)\\band\\b", " ")).split("-")));
        words.removeIf(String::isEmpty);
        return words;
    }

    static boolean sameWords(String one, String other) {
        return String.join("", nameWords(one)).equals(String.join("", nameWords(other)));
    }

    boolean lacksNames() {
        for (Part choice : choices) {
            if (label(choice).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    boolean hasChoices() {
        return !choices.isEmpty();
    }

    int numberOf(Part choice) {
        return choices.indexOf(choice) + 1;
    }

    Part selected() {
        return selected;
    }

    String nameOf(Part choice) {
        return label(choice);
    }

    /** Whether the switch in this choice is on, or null when it has none that the app reports. */
    static Boolean checked(Part choice) {
        Part tick = first(choice, AccessibilityNodeInfo::isCheckable);
        return tick == null ? null : tick.node.isChecked();
    }

    static boolean enabled(Part choice) {
        return choice.node.isEnabled();
    }

    /** Asks the app to select this choice. Some apps only follow the arrows. */
    static boolean focus(Part choice) {
        return choice.node.isFocusable() && choice.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
    }

    /** The arrows that lead from the selection to this choice, the better one first. */
    String[] toward(Part choice) {
        Rect from = selected.place, to = choice.place;
        String sideways = to.centerX() < from.centerX() ? "left" : "right", along = to.centerY() < from.centerY() ? "up" : "down";
        boolean sameRow = grid.get(choice)[0] == grid.get(selected)[0];
        return sameRow ? new String[] {sideways} : new String[] {along, sideways};
    }

    /** What the page offers, without the selection. It changes when another page opens or a switch turns. */
    String content() {
        String[] title = title();
        StringBuilder content = new StringBuilder(title == null || title[1].equals("text_at_top") ? "" : title[0]);
        for (Part choice : choices) {
            content.append('\n').append(label(choice)).append(checked(choice));
        }
        return content.toString();
    }

    /** Changes whenever the selection moves, also when the list scrolls under it. */
    String position() {
        return content() + (selected == null ? "" : "\n" + label(selected) + selected.place);
    }

    /** All words of the selected choice, uncut, with its name when that stands beside it. Empty when it has none. */
    String selectedWords() {
        if (selected == null) {
            return "";
        }
        StringBuilder words = new StringBuilder();
        for (AccessibilityNodeInfo node : SearchBox.visible(selected.node)) {
            words.append(rawWords(node));
        }
        return words.append(captions.containsKey(selected) ? rawWords(captions.get(selected).node) : "").toString();
    }

    /** All words of the page that belong to no choice: its title, its question and its explanations. */
    String otherWords() {
        StringBuilder words = new StringBuilder();
        Set<Part> names = new HashSet<>();
        for (Part choice : choices) {
            names.add(captions.get(choice));
        }
        for (Part part : all) {
            boolean inside = names.contains(part);
            for (Part around = part; around != null; around = around.parent) {
                inside |= around.choice;
            }
            words.append(inside ? "" : rawWords(part.node));
        }
        return words.toString();
    }

    private static String rawWords(AccessibilityNodeInfo node) {
        CharSequence text = node.isEditable() ? node.getHintText() : node.getText(), said = node.getContentDescription();
        return (text == null ? "" : text + " | ") + (said == null ? "" : said + " | ");
    }

    private static JSONArray bounds(Rect place) {
        return new JSONArray().put(place.left).put(place.top).put(place.right).put(place.bottom);
    }

    private static boolean any(Part part, java.util.function.Predicate<AccessibilityNodeInfo> is) {
        return first(part, is) != null;
    }

    private static Part first(Part part, java.util.function.Predicate<AccessibilityNodeInfo> is) {
        if (is.test(part.node)) {
            return part;
        }
        for (Part child : part.parts) {
            Part found = first(child, is);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
