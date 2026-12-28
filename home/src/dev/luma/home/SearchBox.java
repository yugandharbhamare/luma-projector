package dev.luma.home;

import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Types into the search page of another app: into its search box, or on its own on-screen keyboard.
 * It refuses any page that looks like a sign-in or a payment, and any box that does not call itself a search box.
 */
final class SearchBox {
    enum Result { TYPED, NO_BOX, PRIVATE }

    private static final int MAX_NODES = 1500;
    private static final int KEYBOARD_LETTERS = 20;
    private static final long KEY_GAP_MS = 60;
    private static final Pattern SEARCH = Pattern.compile("\\bsearch|_search|url_?bar|address bar|खोज");
    private static final Pattern PRIVATE = Pattern.compile(
            "password|passcode|\\bpin\\b|\\botp\\b|sign in|log ?in|e-?mail|mobile number|phone number|card number|\\bcvv\\b|\\bupi\\b|payment");
    /** Pages with their own number pad have no field that says so. */
    private static final Pattern ASKS = Pattern.compile(
            "\\b(enter|type|confirm|create)\\b.{0,20}\\b(pin|passcode|password|otp|code|card number|cvv|upi)\\b");
    /**
     * TVs often sign in with a code to type or scan on a phone, and no field at all. Judged on the words of the whole
     * page, because the code and what it is for are usually separate texts.
     */
    private static final Pattern SHOWS_CODE = Pattern.compile("\\b(activation|verification|sign[- ]?in|log[- ]?in|pairing|one[- ]time|device)[- ]code\\b"
            + "|\\b((your|this|the|a|use|with|enter)( \\w+)? code|scan (the|this|to|qr|with)|qr)\\b.{0,80}\\b(sign(ing)?[- ]in|log(ging)?[- ]?in|activate|link your)\\b"
            + "|\\b(sign(ing)?[- ]in|log(ging)?[- ]?in|activate|link your)\\b.{0,80}\\b((your|this|the|a|use|with|enter)( \\w+)? code|scan (the|this|to|qr|with)|qr)\\b"
            + "|\\b(go to|visit|open)\\b.{0,80}(\\benter\\b|/(activate|mytv|tv|link|code|pair)\\b)");
    /** Choosing these costs money. */
    private static final Pattern BUYS = Pattern.compile("\\b(buy|rent|purchase|subscribe|subscription|upgrade|pay|pay now|checkout"
            + "|place order|free trial|start trial|(go|get|join) (premium|prime))\\b|₹|खरीद|सदस्यता|किराये");
    /** Choosing these loses something, or weakens the projector's protection. */
    private static final Pattern CHANGES_PROJECTOR = Pattern.compile("\\b(reset|erase|uninstall|delete|clear (data|storage)"
            + "|developer options|debugging|accessibility|unknown (sources|apps)|device admin)\\b");
    /**
     * The same in the projector's own settings, where a single row can do it. Another language would hide these words from
     * Luma, and the maker's list of input sources crashed when Luma opened it.
     */
    private static final Pattern CHANGES_IN_SETTINGS = Pattern.compile("\\b(languages?|input sources?|accounts?|security|restrictions?|permissions?|factory|restore|format|forget"
            + "|unpair|remove|disable|force stop|install|build|(system|software|firmware|ota|online|local) (update|upgrade)|update now"
            + "|power off|shut ?down|reboot|restart|stand-?by|sleep now|are you sure|cannot be undone|will be (lost|erased|removed))\\b");
    /** Losing the Wi-Fi also cuts off the assistant and the phone. The second one is another network in the list. */
    private static final Pattern WIFI_SWITCH = Pattern.compile("^\\W*(wi-?fi|airplane mode)\\W*$");
    private static final Pattern NETWORK_ROW = Pattern.compile("\\b(wi-?fi \\w+( \\w+)? bars?|secure network|open network|add (new )?network)\\b");
    /** An answer that only means something together with its question. */
    private static final Pattern ANSWER = Pattern.compile("^\\W*(ok(ay)?|yes|continue|confirm|next|allow|agree|accept|proceed|start|done|save|apply)\\W*$");
    private static final Pattern SETTINGS = Pattern.compile(".*settings.*|com\\.jixin\\.btspeaker");
    /** A question or a form has few choices. A page to browse has many, and often a Subscribe button somewhere. */
    private static final int FEW_CHOICES = 12;
    private static final Pattern OPENS_SEARCH = Pattern.compile("(search|खोजें)([,.] .{0,40}| button| tab)?");
    private static final Pattern SEARCH_ID = Pattern.compile("(.*_)?search(_(icon|button|btn|tab|menu|item|nav))?");
    private static final int MAX_PARENTS = 3;
    private static final Pattern SPACE = Pattern.compile("space|space ?bar|␣|_");
    private static final Pattern CLEAR = Pattern.compile("clear|clear all|delete all");

    /** Counts from the last search, never any text, to learn why an app cannot be searched. */
    static volatile String lastLook = "none";

    private SearchBox() { }

    static Result type(AccessibilityNodeInfo root, String app, String words) {
        if (root == null || !app.contentEquals(String.valueOf(root.getPackageName()))) {
            return Result.NO_BOX;
        }
        List<AccessibilityNodeInfo> nodes = visible(root);
        AccessibilityNodeInfo box = null;
        Map<String, AccessibilityNodeInfo> keys = new HashMap<>();
        boolean search = false;
        for (AccessibilityNodeInfo node : nodes) {
            String label = label(node);
            if (node.isPassword() || !node.isEditable() && PRIVATE.matcher(label).find()) {
                return Result.PRIVATE;
            }
            boolean names = SEARCH.matcher(label + " " + id(node)).find();
            search |= names;
            if (node.isEditable()) {
                if (PRIVATE.matcher(label + " " + id(node)).find()) {
                    return Result.PRIVATE;
                }
                if (names && (box == null || node.isFocused())) {
                    box = node;
                }
            } else if (!label.isEmpty()) {
                String key = label.length() == 1 && !label.equals("_") ? label : SPACE.matcher(label).matches() ? " "
                        : CLEAR.matcher(label).matches() ? "clear" : null;
                AccessibilityNodeInfo button = key == null ? null : clickable(node);
                if (button != null) {
                    keys.put(key, button);
                }
            }
        }
        lastLook = app + ", " + nodes.size() + " items, " + (box == null ? "no box, " : "a box, ") + keys.size()
                + " keys, " + (search ? "says search" : "no search word");
        if (box != null && setText(box, words)) {
            return Result.TYPED;
        }
        return search && letters(keys) >= KEYBOARD_LETTERS && pressKeys(keys, words) ? Result.TYPED : Result.NO_BOX;
    }

    /** Whether the page asks for a password, a sign-in or a payment. Nothing may be typed there. */
    static boolean isPrivate(AccessibilityNodeInfo root) {
        for (AccessibilityNodeInfo node : visible(root)) {
            if (node.isPassword() || PRIVATE.matcher(label(node) + (node.isEditable() ? " " + id(node) : "")).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the page itself asks for a password, a sign-in or a payment. Unlike isPrivate, a settings row that only
     * mentions one, such as "Email account", does not count.
     */
    static boolean asksPrivate(AccessibilityNodeInfo root) {
        boolean field = false, named = false;
        StringBuilder page = new StringBuilder();
        for (AccessibilityNodeInfo node : visible(root)) {
            String words = label(node) + (node.isEditable() ? " " + id(node) : "");
            if (node.isPassword() || ASKS.matcher(words).find() || node.isEditable() && isNumberField(node)) {
                return true;
            }
            page.append(label(node)).append(' ');
            field |= node.isEditable();
            named |= PRIVATE.matcher(words).find();
        }
        return field && named || SHOWS_CODE.matcher(page).find();
    }

    private static boolean isNumberField(AccessibilityNodeInfo node) {
        int kind = node.getInputType() & InputType.TYPE_MASK_CLASS;
        return kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE;
    }

    static boolean isSettings(String app) {
        return SETTINGS.matcher(app).matches();
    }

    /**
     * Whether OK here is the owner's own choice: buying, signing in, erasing, or changing the projector's protection. On a
     * page with many choices the selected one decides. On a small page, or when the selection is not known, anything on the
     * page does. In Settings the selected row decides together with the page's title and texts, so Reset in the same menu
     * does not block its neighbours. An app that draws its own screen says nothing, so it cannot be checked.
     */
    static boolean needsOwner(AccessibilityNodeInfo root, AccessibilityNodeInfo selected, ScreenReader read) {
        List<AccessibilityNodeInfo> page = visible(root);
        int choices = 0;
        for (AccessibilityNodeInfo node : page) {
            choices += node.isClickable() || node.isFocusable() ? 1 : 0;
            if (node.isPassword() || node.isEditable() && PRIVATE.matcher(label(node) + " " + id(node)).find()) {
                return true;
            }
        }
        String chosen = read.selectedWords().toLowerCase(Locale.ROOT);
        if (isSettings(String.valueOf(root.getPackageName()))) {
            if (!Locale.getDefault().getLanguage().equals("en")) {
                return true; // Luma knows the risky words only in English.
            }
            StringBuilder words = new StringBuilder(chosen).append(read.otherWords().toLowerCase(Locale.ROOT));
            // The name decides alone only when there is one and it says what happens.
            String name = read.selected() == null ? "" : read.nameOf(read.selected()).toLowerCase(Locale.ROOT);
            if (name.isEmpty() || ANSWER.matcher(name).matches()) {
                for (AccessibilityNodeInfo node : page) {
                    words.append(' ').append(node.getText()).append(" | ").append(node.getContentDescription());
                }
            }
            String all = words.toString().toLowerCase(Locale.ROOT);
            return risky(all) || CHANGES_IN_SETTINGS.matcher(all).find() || NETWORK_ROW.matcher(chosen).find()
                    || WIFI_SWITCH.matcher(name).matches() && ScreenReader.checked(read.selected()) != null;
        }
        if (risky(chosen)) {
            return true;
        }
        boolean all = selected == null || choices <= FEW_CHOICES;
        for (AccessibilityNodeInfo node : all ? page : visible(selected)) {
            String words = node.isEditable() ? "" : (node.getText() + " | " + node.getContentDescription()).toLowerCase(Locale.ROOT);
            if (risky(words)) {
                return true;
            }
        }
        return false;
    }

    private static boolean risky(String words) {
        return PRIVATE.matcher(words).find() || BUYS.matcher(words).find() || CHANGES_PROJECTOR.matcher(words).find();
    }

    /** May Luma type into this field, which need not be a search box? Numbers can be a PIN or a code, so never those. */
    static Result checkField(EditorInfo box, String app) {
        if (box == null || !app.equals(box.packageName) || box.inputType == InputType.TYPE_NULL) {
            return Result.NO_BOX;
        }
        return (box.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT || check(box, app) == Result.PRIVATE
                ? Result.PRIVATE : Result.TYPED;
    }

    /** Replaces what the field holds. */
    static boolean fill(AccessibilityNodeInfo box, String words) {
        Bundle text = new Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, words);
        return box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text);
    }

    /** Chooses the app's own Search button. */
    static boolean openSearch(AccessibilityNodeInfo root, String app) {
        if (root == null || !app.contentEquals(String.valueOf(root.getPackageName()))) {
            return false;
        }
        for (AccessibilityNodeInfo node : visible(root)) {
            // Menus say "Search", "Search, 2 of 6" or only name the item in the app's own code.
            if (OPENS_SEARCH.matcher(label(node)).matches() || label(node).isEmpty() && SEARCH_ID.matcher(id(node)).matches()) {
                AccessibilityNodeInfo button = clickable(node);
                if (button != null && button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The item itself or the button around it. Many TV apps put a plain label inside the button. */
    private static AccessibilityNodeInfo clickable(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo part = node;
        for (int i = 0; part != null && i < MAX_PARENTS; i++, part = part.getParent()) {
            if (part.isClickable()) {
                return part;
            }
        }
        return null;
    }

    /** May Luma type into the box that has the cursor? Only when it is plainly a search box of this app. */
    static Result check(EditorInfo box, String app) {
        if (box == null || !app.equals(box.packageName) || (box.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) {
            return Result.NO_BOX;
        }
        String hint = (box.hintText + " " + box.label).toLowerCase(Locale.ROOT);
        int kind = box.inputType & InputType.TYPE_MASK_VARIATION;
        if (PRIVATE.matcher(hint).find() || kind == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || kind == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || kind == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || kind == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || kind == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) {
            return Result.PRIVATE;
        }
        boolean search = (box.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH || SEARCH.matcher(hint).find();
        return search ? Result.TYPED : Result.NO_BOX;
    }

    private static boolean setText(AccessibilityNodeInfo box, String words) {
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        if (!fill(box, words)) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        }
        return true;
    }

    private static int letters(Map<String, AccessibilityNodeInfo> keys) {
        int count = 0;
        for (char letter = 'a'; letter <= 'z'; letter++) {
            count += keys.containsKey(String.valueOf(letter)) ? 1 : 0;
        }
        return count;
    }

    private static boolean pressKeys(Map<String, AccessibilityNodeInfo> keys, String words) {
        String text = words.toLowerCase(Locale.ROOT);
        for (int i = 0; i < text.length(); i++) {
            if (!keys.containsKey(text.substring(i, i + 1))) {
                return false; // Typing half of it would be worse than nothing.
            }
        }
        if (keys.containsKey("clear")) {
            keys.get("clear").performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i = 0; i < text.length(); i++) {
            if (!keys.get(text.substring(i, i + 1)).performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return false;
            }
            SystemClock.sleep(KEY_GAP_MS);
        }
        return true;
    }

    static List<AccessibilityNodeInfo> visible(AccessibilityNodeInfo root) {
        if (root == null) {
            return Collections.emptyList();
        }
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        ArrayDeque<AccessibilityNodeInfo> waiting = new ArrayDeque<>();
        waiting.add(root);
        while (!waiting.isEmpty() && found.size() < MAX_NODES) {
            AccessibilityNodeInfo node = waiting.remove();
            found.add(node);
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null && child.isVisibleToUser()) {
                    waiting.add(child);
                }
            }
        }
        return found;
    }

    /** What the item calls itself. For a box that is its hint and description, never the text typed into it. */
    private static String label(AccessibilityNodeInfo node) {
        CharSequence text = node.isEditable() ? node.getHintText() : node.getText();
        CharSequence said = node.getContentDescription();
        String label = said != null && said.length() > 0 ? said.toString() : text == null ? "" : text.toString();
        return label.equals(" ") ? "space" : label.trim().toLowerCase(Locale.ROOT);
    }

    private static String id(AccessibilityNodeInfo node) {
        String id = node.getViewIdResourceName();
        return id == null ? "" : id.substring(id.indexOf('/') + 1).toLowerCase(Locale.ROOT);
    }
}
