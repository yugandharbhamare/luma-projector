package dev.luma.home;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.EditorInfo;

/**
 * Optional, and off until the owner turns it on in Accessibility settings.
 * It looks at the screen only while a paired phone has its remote open: to find the search box of the open app, and to
 * mark and move the selection. An assistant that the owner allowed to read the screen gets its words, once for each
 * request. Nothing it sees is stored. The phone gets the places of the tiles, never what they say.
 */
public final class ScreenAccess extends AccessibilityService {
    private static final long MARK_MS = 4000;
    private static final long[] LOOK_AGAIN_MS = {120, 450, 1000};
    private static final long PAGE_MS = 3000;
    private static final int MAX_WALK = 6;
    private static final long WALK_MS = 180;
    private static final long READ_BACK_MS = 150;
    private static final int MAX_FIELD = 1000;
    private static final int READ_TRIES = 3;
    private static final long READ_AGAIN_MS = 150;
    private static volatile ScreenAccess connected;
    /** The app and class of the window that opened last. Only names from the app's code, no words from the screen. */
    private static volatile String[] lastWindow = {"", ""};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hideMarker;
    private final Runnable look = this::mark;
    private Marker marker;
    private long markUntil;

    static boolean on() {
        return connected != null;
    }

    /** The package of the app in front, or null when Luma cannot tell. */
    static String appInFront() {
        AccessibilityNodeInfo root = root();
        return root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
    }

    private static AccessibilityNodeInfo root() {
        ScreenAccess service = connected;
        return service == null ? null : service.look();
    }

    /** What is on screen now. Android otherwise keeps an older picture after an app scrolls. */
    private AccessibilityNodeInfo look() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clearCache();
        }
        return getRootInActiveWindow();
    }

    /** Searches inside the app in front. Slow, so call it off the main thread. */
    static SearchBox.Result search(String app, String words) {
        SearchBox.Result result = type(app, words);
        if (result != SearchBox.Result.NO_BOX || !SearchBox.openSearch(root(), app)) {
            return result;
        }
        long until = SystemClock.elapsedRealtime() + PAGE_MS;
        while (result == SearchBox.Result.NO_BOX && SystemClock.elapsedRealtime() < until) {
            SystemClock.sleep(300);
            result = type(app, words);
        }
        return result;
    }

    private static SearchBox.Result type(String app, String words) {
        SearchBox.Result result = SearchBox.type(root(), app, words);
        return result == SearchBox.Result.NO_BOX ? typeAtCursor(app, words) : result;
    }

    /** Some apps hide their search box from the screen reader but still accept a keyboard. Android 13 lets Luma be one. */
    private static SearchBox.Result typeAtCursor(String app, String words) {
        ScreenAccess service = connected;
        InputMethod keyboard = service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                ? null : service.getInputMethod();
        InputMethod.AccessibilityInputConnection box = keyboard == null || !keyboard.getCurrentInputStarted()
                ? null : keyboard.getCurrentInputConnection();
        SearchBox.Result allowed = box == null ? SearchBox.Result.NO_BOX
                : SearchBox.check(keyboard.getCurrentInputEditorInfo(), app);
        if (allowed == SearchBox.Result.TYPED) {
            box.deleteSurroundingText(Phrase.MAX_LENGTH, Phrase.MAX_LENGTH);
            box.commitText(words, 1, null);
            box.performEditorAction(EditorInfo.IME_ACTION_SEARCH);
        }
        return allowed;
    }

    enum Typed { CONFIRMED, SENT, NO_FIELD, PRIVATE }

    /** Types into the field that has the cursor, for an assistant with that right. Slow, so call it off the main thread. */
    static Typed typeHere(String words) {
        ScreenAccess service = connected;
        AccessibilityNodeInfo root = root();
        if (root == null || root.getPackageName() == null) {
            return Typed.NO_FIELD;
        }
        if (SearchBox.isPrivate(root)) {
            return Typed.PRIVATE;
        }
        String app = root.getPackageName().toString();
        InputMethod keyboard = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ? null : service.getInputMethod();
        boolean cursor = keyboard != null && keyboard.getCurrentInputStarted();
        // The app says more about its field here than on the screen, for example that it takes a PIN.
        if (cursor && SearchBox.checkField(keyboard.getCurrentInputEditorInfo(), app) == SearchBox.Result.PRIVATE) {
            return Typed.PRIVATE;
        }
        AccessibilityNodeInfo field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (field != null && field.isEditable()) {
            int kind = field.getInputType() & android.text.InputType.TYPE_MASK_CLASS;
            if (kind != 0 && kind != android.text.InputType.TYPE_CLASS_TEXT) {
                return Typed.PRIVATE;
            }
            if (SearchBox.fill(field, words)) {
                SystemClock.sleep(READ_BACK_MS);
                boolean there = field.refresh() && words.contentEquals(String.valueOf(field.getText()));
                return there ? Typed.CONFIRMED : Typed.SENT;
            }
        }
        InputMethod.AccessibilityInputConnection box = cursor ? keyboard.getCurrentInputConnection() : null;
        if (box != null && SearchBox.checkField(keyboard.getCurrentInputEditorInfo(), app) == SearchBox.Result.TYPED) {
            box.deleteSurroundingText(MAX_FIELD, MAX_FIELD);
            box.commitText(words, 1, null);
            android.view.inputmethod.SurroundingText now = box.getSurroundingText(MAX_FIELD, MAX_FIELD, 0);
            return now != null && words.contentEquals(now.getText()) ? Typed.CONFIRMED : Typed.SENT;
        }
        return SearchBox.type(root, app, words) == SearchBox.Result.TYPED ? Typed.SENT : Typed.NO_FIELD;
    }

    /** Confirms the field, only where the app says that this searches or goes on. It never sends a message. */
    static boolean submit() {
        ScreenAccess service = connected;
        InputMethod keyboard = service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                ? null : service.getInputMethod();
        InputMethod.AccessibilityInputConnection box = keyboard == null || !keyboard.getCurrentInputStarted()
                ? null : keyboard.getCurrentInputConnection();
        EditorInfo about = box == null ? null : keyboard.getCurrentInputEditorInfo();
        int action = about == null ? EditorInfo.IME_ACTION_NONE : about.imeOptions & EditorInfo.IME_MASK_ACTION;
        if (action != EditorInfo.IME_ACTION_SEARCH && action != EditorInfo.IME_ACTION_GO
                && action != EditorInfo.IME_ACTION_NEXT && action != EditorInfo.IME_ACTION_DONE) {
            return false;
        }
        box.performEditorAction(action);
        return true;
    }

    /**
     * Changes whenever the selection moves, also when a list scrolls under a selection that stays in place. Null when the
     * app shows none. The words only go into a number that is compared at once. They are not stored or sent.
     */
    static String selection() {
        ScreenAccess service = connected;
        AccessibilityNodeInfo root = root();
        if (root == null) {
            return null;
        }
        android.util.DisplayMetrics screen = service.screen();
        AccessibilityNodeInfo item = selected(root, screen.widthPixels, screen.heightPixels);
        if (item == null) {
            return null;
        }
        Rect box = new Rect();
        item.getBoundsInScreen(box);
        int words = 0;
        for (AccessibilityNodeInfo part : SearchBox.visible(item)) {
            words = 31 * words + java.util.Objects.hash(String.valueOf(part.getText()), String.valueOf(part.getContentDescription()));
        }
        return box.toShortString() + words;
    }

    /** Whether only the owner may press OK on what is selected now. */
    static boolean needsOwner() {
        ScreenAccess service = connected;
        AccessibilityNodeInfo root = root();
        if (root == null) {
            return true;
        }
        android.util.DisplayMetrics screen = service.screen();
        return SearchBox.needsOwner(root, selected(root, screen.widthPixels, screen.heightPixels),
                new ScreenReader(root, screen.widthPixels, screen.heightPixels));
    }

    /** The class of this app's screen, or null when Luma has not seen it open. */
    static String activityOf(String app) {
        String[] window = lastWindow;
        return window[0].equals(app) ? window[1] : null;
    }

    enum Seen { READ, OPAQUE, PRIVATE, SYSTEM, NOTHING }

    /** One look at the screen. */
    static final class Look {
        final Seen seen;
        final String app;
        final String activity;
        final CharSequence title;
        final boolean keyboard;
        /** Null unless something could be read. */
        final ScreenReader page;
        /** The screen was still changing. */
        final boolean moving;
        final int width;
        final int height;
        private final AccessibilityNodeInfo root;

        Look(Seen seen, String app, CharSequence title, boolean keyboard, ScreenReader page, boolean moving,
                android.util.DisplayMetrics screen, AccessibilityNodeInfo root) {
            this.root = root;
            this.seen = seen;
            this.app = app;
            this.activity = activityOf(app);
            this.title = title;
            this.keyboard = keyboard;
            this.page = page;
            this.moving = moving;
            width = screen.widthPixels;
            height = screen.heightPixels;
        }

        /** Whether only the owner may press OK on what this look shows as selected. */
        boolean needsOwner() {
            return page == null || SearchBox.needsOwner(root, selected(root, width, height), page);
        }
    }

    /** Reads what is on screen now. Slow, so call it off the main thread. */
    static Look read() {
        ScreenAccess service = connected;
        if (service == null) {
            return null;
        }
        android.util.DisplayMetrics screen = service.screen();
        Look look = null;
        for (int i = 0; i < READ_TRIES; i++) {
            if (i > 0) {
                SystemClock.sleep(READ_AGAIN_MS);
            }
            look = service.readOnce(screen);
            if (look.seen != Seen.NOTHING && !look.moving) {
                break;
            }
        }
        return look;
    }

    private Look readOnce(android.util.DisplayMetrics screen) {
        AccessibilityNodeInfo root = look();
        if (root == null || root.getPackageName() == null) {
            return new Look(Seen.NOTHING, null, null, false, null, true, screen, null);
        }
        String app = root.getPackageName().toString();
        if (app.equals(ScreenReader.SYSTEM_UI)) {
            return new Look(Seen.SYSTEM, app, null, false, null, false, screen, null);
        }
        // Luma's own page shows the code that adds a phone.
        if (HomeActivity.showsPhones() && app.equals(getPackageName()) || SearchBox.asksPrivate(root)) {
            return new Look(Seen.PRIVATE, app, null, false, null, false, screen, null);
        }
        ScreenReader page = new ScreenReader(root, screen.widthPixels, screen.heightPixels);
        AccessibilityWindowInfo window = root.getWindow();
        boolean keyboard = false;
        for (AccessibilityWindowInfo each : getWindows()) {
            keyboard |= each.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD;
        }
        AccessibilityNodeInfo now = getRootInActiveWindow();
        boolean moving = now == null || now.getWindowId() != root.getWindowId();
        return new Look(page.saysNothing() ? Seen.OPAQUE : Seen.READ, app, window == null ? null : window.getTitle(),
                keyboard, page, moving, screen, root);
    }

    private android.util.DisplayMetrics screen() {
        android.util.DisplayMetrics screen = new android.util.DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(screen);
        return screen;
    }

    /** The choices on screen. None when the owner has not allowed it, or when the app draws its screen itself. */
    static Tiles tiles() {
        ScreenAccess service = connected;
        if (service == null) {
            return new Tiles(null, new Rect(), 1, 1);
        }
        android.util.DisplayMetrics screen = service.screen();
        AccessibilityNodeInfo root = service.look();
        AccessibilityNodeInfo selected = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        Rect focus = new Rect();
        if (selected != null) {
            selected.getBoundsInScreen(focus);
        }
        return new Tiles(root, focus, screen.widthPixels, screen.heightPixels);
    }

    /** Moves the selection to the tile at this place. Returns false when the app does not allow that. */
    static boolean point(int x, int y) {
        AccessibilityNodeInfo tile = tiles().at(x, y);
        boolean there = tile != null && (tile.isFocused() || tile.performAction(AccessibilityNodeInfo.ACTION_FOCUS) || walk(x, y));
        if (there) {
            pressed("");
        }
        return there;
    }

    /**
     * Some apps lock their side menu, and what is beside it, until an arrow opens or closes the menu. Pressing it here is
     * quick, because nothing has to cross the Wi-Fi.
     */
    private static boolean walk(int x, int y) {
        for (int i = 0; i < MAX_WALK; i++) {
            Tiles now = tiles();
            String arrow = now.pastMenu(now.at(x, y));
            if (arrow == null || !HomeAccess.press(arrow)) {
                return false;
            }
            SystemClock.sleep(WALK_MS);
            Tiles then = tiles();
            AccessibilityNodeInfo tile = then.at(x, y);
            if (tile != null && (tile.isFocused() || tile.performAction(AccessibilityNodeInfo.ACTION_FOCUS))) {
                return true;
            }
            if (then.focus().equals(now.focus())) {
                return false; // The app does not let it go further.
            }
        }
        return false;
    }

    /** Shows that a key from the phone arrived, and where the selection went. */
    static void pressed(String key) {
        ScreenAccess service = connected;
        if (service != null) {
            service.main.post(() -> service.showMarker(key));
        }
    }

    private void showMarker(String key) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || getPackageName().contentEquals(String.valueOf(root.getPackageName()))) {
            hideMarker(); // Luma marks its own selection.
            return;
        }
        if (marker == null) {
            marker = new Marker(this);
            getSystemService(WindowManager.class).addView(marker, new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT));
        }
        marker.key(key);
        markUntil = SystemClock.uptimeMillis() + MARK_MS;
        main.removeCallbacks(hide);
        main.removeCallbacks(look);
        main.postDelayed(hide, MARK_MS);
        for (long wait : LOOK_AGAIN_MS) {
            main.postDelayed(look, wait);
        }
    }

    private void mark() {
        if (marker == null) {
            return;
        }
        AccessibilityNodeInfo root = look();
        AccessibilityNodeInfo item = selected(root, marker.getWidth(), marker.getHeight());
        Rect box = new Rect();
        if (item != null) {
            item.getBoundsInScreen(box);
        }
        marker.place(item == null ? null : box);
    }

    /** The selected item, or null. Some apps, YouTube among them, draw everything themselves and report the whole screen as one. */
    private static AccessibilityNodeInfo selected(AccessibilityNodeInfo root, int width, int height) {
        AccessibilityNodeInfo focus = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focus != null && isItem(focus, width, height)) {
            return focus;
        }
        for (AccessibilityNodeInfo node : SearchBox.visible(root)) { // Android's own Settings report the whole page first.
            if (node.isFocused() && isItem(node, width, height)) {
                return node;
            }
        }
        return null;
    }

    private static boolean isItem(AccessibilityNodeInfo node, int width, int height) {
        Rect box = new Rect();
        node.getBoundsInScreen(box);
        return !box.isEmpty() && (long) box.width() * box.height() < (long) width * height / 2;
    }

    private void hideMarker() {
        if (marker != null) {
            getSystemService(WindowManager.class).removeView(marker);
            marker = null;
        }
    }

    static void openSettings(Context context) {
        context.startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override
    protected void onServiceConnected() {
        connected = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String type = String.valueOf(event.getClassName());
            // Menus and layouts inside a screen send this too. A screen is named after the app's own class.
            if (event.getPackageName() != null && !type.startsWith("android.") && !type.startsWith("androidx.")) {
                lastWindow = new String[] {event.getPackageName().toString(), type};
            }
        }
        if (SystemClock.uptimeMillis() < markUntil) {
            mark();
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        connected = null;
        hideMarker();
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() { }
}
