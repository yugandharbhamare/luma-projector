package dev.luma.home;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Luma's Home: favourites, All Apps, HDMI and Settings. Only the photo behind it uses the internet. */
public final class HomeActivity extends Activity {
    private static final int COLUMNS = 6;
    private static final int GAP = 24;
    /** Space between the glass shelf's edge and the apps on it. */
    private static final int SHELF = 26;
    private static final int GLASS = 0x1FFFFFFF;
    private static final long PHOTO_CHECK_MS = 60_000;
    private static final int WHITE = 0xFFF4F1EC;
    /** Kept while the process lives, so coming back to Home never waits for artwork. */
    static volatile List<Apps.App> apps = new ArrayList<>();

    /** How Home has been drawing since it was last opened, for the speed check on the phone page. */
    static volatile int frames, slowFrames;
    /** 0 moves normally, 1 draws half as often, 2 stands still. */
    static volatile int slowness;
    private static final long REST_MS = 60_000;
    private final Runnable restLater = this::rest;
    private boolean resting;
    /** The photo needs a new frame only this often, so a quicker one is not late. */
    private static final long SLOW_FRAME_NS = Wallpaper.FRAME_MS * 1_000_000;
    private static final int ENOUGH_FRAMES = 300;
    /** Opening Home loads pictures, which says nothing about the motion. */
    private static final long SETTLE_MS = 4000;
    private long shownAt;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService photos = Executors.newSingleThreadExecutor();
    private final Runnable photoCheck = this::checkPhoto;
    /** One pixel of a 1080-line picture, so the layout is the same at 720p and 1080p. */
    private float unit;
    private int tileWidth, tileHeight;
    private Wallpaper wallpaper;
    private TextView placeName, placeCredit;
    /** Used on the photos thread only. */
    private String shownPlace = "";
    private static volatile HomeActivity onScreen;
    private FrameLayout root;
    private LinearLayout favouriteRow;
    private TextView title;
    private View home;
    /** All Apps or Phones, whichever covers Home. */
    private View page;
    private View menu;
    private volatile boolean phonesOpen;
    private volatile boolean addedOpen;
    private TextView awayStatus;
    private final Runnable awayLook = this::showAway;
    private TextView problem;
    private View beforeMenu;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        unit = getResources().getDisplayMetrics().heightPixels / 1080f;
        int margin = Math.round(getResources().getDisplayMetrics().widthPixels * 0.05f);
        tileWidth = (getResources().getDisplayMetrics().widthPixels - 2 * margin - 2 * px(SHELF) - (COLUMNS - 1) * px(GAP)) / COLUMNS;
        tileHeight = tileWidth * 9 / 16;
        root = new FrameLayout(this);
        root.setClipChildren(false);
        wallpaper = new Wallpaper(this);
        root.addView(wallpaper);
        View shade = new View(this);
        shade.setBackgroundResource(R.drawable.shade);
        root.addView(shade);
        home = buildHome(margin);
        home.setAccessibilityPaneTitle(getString(R.string.home_name)); // Otherwise its name would be the photo's.
        root.addView(home);
        setContentView(root);
        getWindow().addOnFrameMetricsAvailableListener((window, metrics, dropped) -> {
            if (SystemClock.uptimeMillis() - shownAt > SETTLE_MS) {
                countFrame(metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION));
            }
        }, new android.os.Handler(getMainLooper()));
        showFavourites(null);
    }

    private View buildHome(int margin) {
        FrameLayout layer = new FrameLayout(this);
        layer.setClipChildren(false);
        layer.setClipToPadding(false);
        layer.setPadding(margin, px(54), margin, px(54));

        LinearLayout clock = column();
        clock.addView(clock("h:mm", "H:mm", 84, "sans-serif-light"));
        clock.addView(clock("EEEE d MMMM", "EEEE d MMMM", 30, "sans-serif"));
        layer.addView(clock, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));

        LinearLayout where = column();
        placeName = label("", 34);
        placeCredit = style(new TextView(this), 20, "sans-serif");
        placeCredit.setAlpha(0.8f);
        placeCredit.setPadding(0, px(8), 0, 0);
        where.addView(placeName);
        where.addView(placeCredit);
        layer.addView(where, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));

        LinearLayout lower = column();
        lower.setClipChildren(false);
        title = label("", 44);
        lower.addView(title);
        favouriteRow = new LinearLayout(this);
        favouriteRow.setClipChildren(false);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-2, tileHeight + 2 * px(SHELF));
        favouriteRow.setClipToPadding(false);
        favouriteRow.setPadding(px(SHELF), px(SHELF), px(SHELF), px(SHELF));
        favouriteRow.setBackground(wallpaper.glass(favouriteRow, px(48), GLASS));
        row.setMargins(0, px(20), 0, px(30));
        lower.addView(favouriteRow, row);

        LinearLayout actions = new LinearLayout(this);
        actions.addView(pill(R.string.all_apps, v -> showAllApps()));
        actions.addView(pill(R.string.phones, v -> showPhones()));
        actions.addView(pill(R.string.wallpaper, v -> showWallpaperMenu()));
        actions.addView(pill(R.string.hdmi, v -> openStockHome()));
        actions.addView(pill(R.string.settings, v -> openSettings()));
        lower.addView(actions);
        layer.addView(lower, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return layer;
    }

    @Override
    protected void onStart() {
        super.onStart();
        onUserInteraction();
        Projector.get(this).foreground = true;
        onScreen = this;
        Receiver.startIfPaired(this);
        HomeAccess.stockHomeAskedAt = 0;
        refreshPhones();
        frames = slowFrames = 0;
        shownAt = SystemClock.uptimeMillis();
        applySpeed();
        checkPhoto();
        worker.execute(() -> {
            List<Apps.App> found = Apps.load(this);
            List<String> before = ids(apps);
            if (ids(found).equals(before)) {
                return;
            }
            // Favourites first, so the visible tiles are never the last to appear.
            List<Apps.App> order = new ArrayList<>(Apps.favourites(this, found));
            for (Apps.App app : order) {
                Apps.loadArt(this, app, tileWidth, tileHeight);
            }
            show(found);
            for (Apps.App app : found) {
                if (!order.contains(app)) {
                    Apps.loadArt(this, app, tileWidth, tileHeight);
                }
            }
            runOnUiThread(() -> {
                if (page != null) {
                    redraw((ViewGroup) page);
                }
            });
        });
    }

    /**
     * Speed comes before looks. When too many frames are slow, the photo first moves in fewer frames, and then stands
     * still. The next photo gets a new chance, because loading or another app may have been the reason.
     */
    void countFrame(long nanoseconds) {
        frames++;
        if (nanoseconds > (slowness == 0 && !resting ? SLOW_FRAME_NS : 2 * SLOW_FRAME_NS)) {
            slowFrames++;
        }
        if (slowness < 2 && frames >= ENOUGH_FRAMES && slowFrames > frames / 10) {
            slowness++;
            frames = slowFrames = 0;
            applySpeed();
        }
    }

    private void applySpeed() {
        wallpaper.setCalm(slowness > 0 || resting);
        wallpaper.setMoving(slowness < 2);
    }

    /** With nobody using the remote for a minute, the photo needs half the work to keep drifting. */
    private void rest() {
        resting = true;
        wallpaper.setCalm(true);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (resting) {
            resting = false;
            wallpaper.setCalm(slowness > 0);
        }
        root.removeCallbacks(restLater);
        root.postDelayed(restLater, REST_MS);
    }

    /** Shows the photo when Home opens, and a new place once half an hour has passed. */
    private void checkPhoto() {
        root.removeCallbacks(photoCheck);
        root.postDelayed(photoCheck, PHOTO_CHECK_MS);
        int width = getResources().getDisplayMetrics().widthPixels;
        int height = getResources().getDisplayMetrics().heightPixels;
        photos.execute(() -> {
            if (wallpaper.isEmpty() || !shownPlace.equals(Places.name(this))) {
                showPhoto(width, height);
            }
            if (Places.due(this) && Places.next(this, width, height)) {
                showPhoto(width, height);
            }
        });
    }

    /** Pairing codes and rights are on screen. Only the owner's own remote or phone may choose here. */
    static boolean showsPhones() {
        HomeActivity home = onScreen;
        return home != null && (home.phonesOpen || home.addedOpen);
    }

    /** A phone chose another photo. */
    static void photoChanged() {
        HomeActivity home = onScreen;
        if (home != null) {
            home.runOnUiThread(home::checkPhoto);
        }
    }

    private void showWallpaperMenu() {
        LinearLayout panel = panel(getString(R.string.wallpaper));
        panel.addView(choice(R.string.photo_next, () -> {
            closeMenu();
            nextPhoto();
        }));
        boolean kept = Places.kept(this);
        panel.addView(choice(kept ? R.string.photo_change : R.string.photo_keep, () -> {
            Places.keep(this, !kept);
            closeMenu();
        }));
        openMenu(panel);
    }

    private void nextPhoto() {
        Toast.makeText(this, R.string.photo_loading, Toast.LENGTH_SHORT).show();
        int width = getResources().getDisplayMetrics().widthPixels;
        int height = getResources().getDisplayMetrics().heightPixels;
        photos.execute(() -> {
            if (Places.next(this, width, height)) {
                showPhoto(width, height);
            } else {
                runOnUiThread(() -> Toast.makeText(this, R.string.photo_none, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showPhoto(int width, int height) {
        android.graphics.Bitmap photo = Places.photo(this, width, height);
        if (photo == null) {
            return;
        }
        shownPlace = Places.name(this);
        Object prepared = Wallpaper.prepare(photo);
        org.json.JSONObject place = Places.current(this);
        runOnUiThread(() -> {
            wallpaper.show(prepared);
            slowness = 0;
            frames = slowFrames = 0;
            shownAt = SystemClock.uptimeMillis();
            if (onScreen == this) {
                applySpeed();
            }
            placeName.setText(place == null ? "" : place.optString("name"));
            placeCredit.setText(place == null ? "" : place.optString("credit"));
        });
    }

    private void show(List<Apps.App> found) {
        runOnUiThread(() -> {
            apps = found;
            View focused = root.findFocus();
            showFavourites(focused instanceof Tile ? ((Tile) focused).app.id() : null);
        });
    }

    private static List<String> ids(List<Apps.App> list) {
        List<String> ids = new ArrayList<>();
        for (Apps.App app : list) {
            ids.add(app.component.flattenToString() + app.name);
        }
        return ids;
    }

    private static void redraw(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            child.invalidate();
            if (child instanceof ViewGroup) {
                redraw((ViewGroup) child);
            }
        }
    }

    /** Home was pressed, or the stock Home appeared, while Luma was open. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        HomeAccess.stockHomeAskedAt = 0;
        closeMenu();
        closePage();
        focusFirst();
    }

    @Override
    public void onBackPressed() {
        if (menu != null) {
            closeMenu();
        } else if (addedOpen) {
            closePage();
            showPhones();
        } else if (page != null) {
            closePage();
        }
        // On Home itself Back does nothing, because there is nowhere further back to go.
    }

    @Override
    protected void onStop() {
        root.removeCallbacks(restLater);
        wallpaper.setMoving(false);
        root.removeCallbacks(photoCheck);
        Projector.get(this).foreground = false;
        onScreen = null;
        if (phonesOpen) {
            Phones.get(this).closePairing(); // The code is no longer on screen.
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        photos.shutdown();
        super.onDestroy();
    }

    private void showFavourites(String focusId) {
        List<Apps.App> favourites = Apps.favourites(this, apps);
        boolean moveFocus = home.getVisibility() == View.VISIBLE && page == null;
        favouriteRow.removeAllViews();
        favouriteRow.setVisibility(favourites.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        Tile focus = null;
        for (Apps.App app : favourites) {
            Tile tile = tile(app, true);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(tileWidth, tileHeight);
            size.setMarginStart(favouriteRow.getChildCount() == 0 ? 0 : px(GAP));
            favouriteRow.addView(tile, size);
            if (focus == null || app.id().equals(focusId)) {
                focus = tile;
            }
        }
        if (favourites.isEmpty() && !apps.isEmpty()) {
            title.setText(R.string.empty);
        }
        if (focus != null && moveFocus) {
            focus.requestFocus();
        }
    }

    private void focusFirst() {
        if (favouriteRow.getChildCount() > 0) {
            favouriteRow.getChildAt(0).requestFocus();
        }
    }

    private Tile tile(Apps.App app, boolean onHome) {
        Tile tile = new Tile(this, app, unit);
        tile.setOnClickListener(v -> open(app));
        tile.setOnLongClickListener(v -> {
            showMenu(app, onHome);
            return true;
        });
        if (onHome) {
            tile.setOnFocusChangeListener((v, focused) -> {
                if (focused) {
                    title.setText(app.name);
                }
            });
        }
        return tile;
    }

    private void open(Apps.App app) {
        try {
            Remote.lastOpened = app.id();
            startActivity(new Intent(Intent.ACTION_MAIN).setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_LONG).show();
        }
    }

    /** The way to HDMI until a direct one is confirmed on the projector. */
    private void openStockHome() {
        Remote.lastOpened = "stock-home";
        if (HomeAccess.openStockHome(this)) {
            Toast.makeText(this, R.string.use_stock_home, Toast.LENGTH_LONG).show();
        }
    }

    private void openSettings() {
        Remote.lastOpened = "settings";
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            openStockHome();
        }
    }

    private void showAllApps() {
        int margin = Math.round(getResources().getDisplayMetrics().widthPixels * 0.05f);
        LinearLayout content = column();
        content.setClipChildren(false);
        content.setClipToPadding(false);
        content.setPadding(margin, px(54), margin, px(54));
        content.addView(label(getString(R.string.all_apps), 44));
        GridLayout grid = new GridLayout(this);
        grid.setClipChildren(false);
        grid.setColumnCount(COLUMNS);
        Tile first = null;
        for (int i = 0; i < apps.size(); i++) {
            Tile tile = tile(apps.get(i), false);
            first = first == null ? tile : first;
            LinearLayout cell = column();
            cell.setClipChildren(false);
            cell.addView(tile, new LinearLayout.LayoutParams(tileWidth, tileHeight));
            TextView name = label(apps.get(i).name, 28);
            name.setGravity(Gravity.CENTER);
            name.setPadding(0, px(14), 0, 0);
            cell.addView(name, new LinearLayout.LayoutParams(tileWidth, -2));
            GridLayout.LayoutParams place = new GridLayout.LayoutParams();
            place.width = tileWidth;
            place.setMargins(0, px(32), i % COLUMNS == COLUMNS - 1 ? 0 : px(GAP), 0);
            grid.addView(cell, place);
        }
        content.addView(grid);
        openPage(content);
        if (first != null) {
            first.requestFocus();
        }
    }

    private void openPage(View content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false); // Focus belongs on the contents, not on the page.
        wallpaper.setCovered(true);
        scroll.addView(content);
        page = scroll;
        home.setVisibility(View.INVISIBLE);
        root.addView(page);
    }

    /** The square adds a phone while this page is open. Closing the page ends that. */
    private void showPhones() {
        Receiver.start(this);
        String code = Phones.get(this).openPairing(() -> runOnUiThread(this::refreshPhones));
        String link = "http://" + Receiver.NAME + ".local:" + PhoneServer.PORT;
        LinearLayout words = column();
        words.addView(label(getString(R.string.phones), 44));
        words.addView(note(getString(R.string.phones_how), 28));
        problem = note("", 0);
        words.addView(problem);
        int count = Phones.get(this).list().size() + MacLink.get(this).list().size();
        if (count > 0) {
            Button added = pill(R.string.phones, v -> showAdded());
            added.setText(getString(R.string.phones_added, count));
            words.addView(spaced(added));
        }
        if (!MediaAccess.granted(this)) {
            words.addView(spaced(pill(R.string.phones_allow_media, v -> allowMedia())));
        }
        if (!ScreenAccess.on()) {
            words.addView(spaced(pill(R.string.allow_screen, v -> allowScreen())));
        }
        if (Away.relay(this) != null) {
            boolean on = Away.on(this);
            words.addView(spaced(pill(on ? R.string.away_on : R.string.away_off, v -> {
                Away.set(this, !on);
                refreshPhones();
            })));
            awayStatus = note("", 12);
            words.addView(awayStatus);
            showAway();
        }
        // The projector's own Settings hide this page, so without a way in nobody could turn debugging off again.
        if (Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1) {
            words.addView(spaced(pill(R.string.developer, v -> openDeveloperOptions())));
        }
        words.addView(note(getString(R.string.phones_by_hand, link), 36));
        words.addView(label(code.substring(0, 3) + " " + code.substring(3), 44));

        // The part after # stays on the phone. The page there sends the code, so nobody has to type it.
        String scanned = link + "/?" + getString(R.string.version) + "#" + code;
        BitmapDrawable squares = new BitmapDrawable(getResources(), QrCode.of(scanned));
        squares.setFilterBitmap(false);
        ImageView scan = new ImageView(this);
        scan.setImageDrawable(squares);
        scan.setContentDescription(getString(R.string.phones_scan));
        // A whole number of pixels for each square keeps the edges sharp.
        int side = squares.getBitmap().getWidth() * Math.max(1, px(600) / squares.getBitmap().getWidth());
        LinearLayout content = new LinearLayout(this);
        content.setPadding(margin(), px(54), margin(), px(54));
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        left.setMarginEnd(px(80));
        content.addView(words, left);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(side, side);
        right.topMargin = px(100);
        content.addView(scan, right);
        openPage(content);
        phonesOpen = true;
        content.requestFocus();
        // The service starts a moment later. One look afterwards tells whether its port was free.
        root.postDelayed(this::showProblem, 1500);
    }

    /** Each phone once, the one used last first. Phones cannot be added from here. */
    private void showAdded() {
        closePage();
        LinearLayout content = column();
        content.setPadding(margin(), px(54), margin(), px(54));
        content.addView(label(getString(R.string.phones_list), 44));
        content.addView(note(getString(R.string.phones_list_how), 12));
        for (Phones.Phone phone : Phones.get(this).list()) {
            content.addView(row(phone.name, used(phone.usedAt), () -> confirmRemoval(phone)));
        }
        for (MacLink.Machine mac : MacLink.get(this).list()) {
            content.addView(row(mac.name, getString(MacLink.get(this).connected(mac) ? R.string.mac_here : R.string.mac_away),
                    () -> confirmRemoval(mac)));
        }
        openPage(content);
        addedOpen = true;
        content.requestFocus();
    }

    private View row(String name, String about, Runnable chosen) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Button button = pill(R.string.phones, v -> chosen.run());
        button.setText(name);
        row.addView(button);
        row.addView(note(about, 0));
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(-1, -2);
        place.topMargin = px(20);
        row.setLayoutParams(place);
        return row;
    }

    private String used(long at) {
        long now = System.currentTimeMillis();
        return at == 0 ? getString(R.string.phone_unused)
                : now - at < 10 * 60_000 ? getString(R.string.phone_used_now)
                : getString(R.string.phone_used, android.text.format.DateUtils.getRelativeTimeSpanString(at, now,
                        android.text.format.DateUtils.MINUTE_IN_MILLIS).toString().toLowerCase(java.util.Locale.getDefault()));
    }

    private int margin() {
        return Math.round(getResources().getDisplayMetrics().widthPixels * 0.05f);
    }

    /** Follows the connection while the page is open. */
    private void showAway() {
        root.removeCallbacks(awayLook);
        awayStatus.setText(!Away.on(this) ? R.string.away_about
                : Receiver.awayConnected() ? R.string.away_ready : R.string.away_connecting);
        root.postDelayed(awayLook, 2000);
    }

    private void showProblem() {
        if (phonesOpen && Receiver.portBusy) {
            problem.setText(R.string.phones_port_busy);
        }
    }

    private void refreshPhones() {
        if (phonesOpen) {
            // The same button stays selected, so a choice does not throw the remote back to the top.
            View chosen = page.findFocus();
            int place = chosen == null ? -1 : ((ViewGroup) chosen.getParent()).indexOfChild(chosen);
            closeMenu();
            closePage();
            showPhones();
            View words = ((ViewGroup) ((ViewGroup) page).getChildAt(0)).getChildAt(0);
            View again = ((ViewGroup) words).getChildAt(place);
            if (again != null) {
                again.requestFocus();
            }
        }
    }

    private View spaced(Button button) {
        ((LinearLayout.LayoutParams) button.getLayoutParams()).topMargin = px(20);
        return button;
    }

    private TextView note(String text, int space) {
        TextView note = style(new TextView(this), 30, "sans-serif");
        note.setText(text);
        note.setPadding(0, px(space), 0, 0);
        return note;
    }

    private void confirmRemoval(Phones.Phone phone) {
        LinearLayout panel = panel(phone.name);
        panel.addView(choice(R.string.phone_keep, this::closeMenu));
        if (Phones.isAssistant(phone.name)) {
            panel.addView(right(phone, Phones.Right.NAVIGATE, R.string.right_navigate_on, R.string.right_navigate_off));
            panel.addView(right(phone, Phones.Right.SEE, R.string.right_see_on, R.string.right_see_off));
            panel.addView(right(phone, Phones.Right.HOME, R.string.right_home_on, R.string.right_home_off));
            panel.addView(right(phone, Phones.Right.CAST, R.string.right_cast_on, R.string.right_cast_off));
        }
        panel.addView(choice(R.string.phone_remove, () -> removed(() -> Phones.get(this).remove(phone))));
        openMenu(panel);
    }

    private void confirmRemoval(MacLink.Machine mac) {
        LinearLayout panel = panel(mac.name);
        panel.addView(choice(R.string.phone_keep, this::closeMenu));
        panel.addView(choice(R.string.mac_remove, () -> removed(() -> MacLink.get(this).remove(mac))));
        openMenu(panel);
    }

    private void removed(Runnable remove) {
        remove.run();
        closeMenu();
        if (Phones.get(this).list().isEmpty() && MacLink.get(this).list().isEmpty()) {
            closePage();
            showPhones();
        } else {
            showAdded();
        }
    }

    /** A switch for one right of an assistant. */
    private Button right(Phones.Phone phone, Phones.Right right, int on, int off) {
        Phones phones = Phones.get(this);
        Button button = choice(phones.allowed(phone.name, right) ? on : off, () -> { });
        button.setOnClickListener(v -> {
            boolean now = !phones.allowed(phone.name, right);
            phones.allow(phone.name, right, now);
            button.setText(now ? on : off);
        });
        return button;
    }

    private void allowScreen() {
        try {
            ScreenAccess.openSettings(this);
        } catch (ActivityNotFoundException | SecurityException e) {
            openSettings();
        }
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            openSettings();
        }
    }

    private void allowMedia() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.phones_no_settings, Toast.LENGTH_LONG).show();
        }
    }

    private void closePage() {
        if (page != null) {
            root.removeView(page);
            page = null;
            addedOpen = false;
            if (phonesOpen) {
                phonesOpen = false;
                Phones.get(this).closePairing();
                root.removeCallbacks(awayLook);
            }
            wallpaper.setCovered(false);
            home.setVisibility(View.VISIBLE);
            showFavourites(null);
        }
    }

    /** Holding OK on an app changes the favourites. Nothing is ever uninstalled from here. */
    private void showMenu(Apps.App app, boolean onHome) {
        List<Apps.App> favourites = Apps.favourites(this, apps);
        int place = favourites.indexOf(app);
        LinearLayout panel = panel(app.name);
        if (place < 0) {
            panel.addView(choice(R.string.add, () -> {
                if (favourites.size() >= Apps.MAX_FAVOURITES) {
                    Toast.makeText(this, R.string.home_full, Toast.LENGTH_LONG).show();
                    return;
                }
                favourites.add(app);
                save(favourites, app);
            }));
        } else {
            if (onHome && place > 0) {
                panel.addView(choice(R.string.move_left, () -> move(favourites, place, place - 1)));
            }
            if (onHome && place < favourites.size() - 1) {
                panel.addView(choice(R.string.move_right, () -> move(favourites, place, place + 1)));
            }
            panel.addView(choice(R.string.remove, () -> {
                favourites.remove(app);
                save(favourites, app);
            }));
        }
        openMenu(panel);
    }

    private LinearLayout panel(String name) {
        LinearLayout panel = column();
        panel.setBackground(wallpaper.glass(panel, px(44), 0x66161B2E));
        panel.setPadding(px(48), px(40), px(48), px(40));
        panel.addView(label(name, 40));
        return panel;
    }

    private void openMenu(LinearLayout panel) {
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(0x800A0D18);
        dim.addView(panel, new FrameLayout.LayoutParams(px(620), -2, Gravity.CENTER));
        beforeMenu = root.findFocus();
        below().setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        menu = dim;
        root.addView(menu);
        panel.getChildAt(1).requestFocus();
    }

    private ViewGroup below() {
        return (ViewGroup) (page != null ? page : home);
    }

    private void move(List<Apps.App> favourites, int from, int to) {
        Apps.App app = favourites.remove(from);
        favourites.add(to, app);
        save(favourites, app);
    }

    private void save(List<Apps.App> favourites, Apps.App app) {
        Apps.saveFavourites(this, favourites);
        closeMenu();
        showFavourites(app.id());
    }

    private void closeMenu() {
        if (menu != null) {
            below().setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            if (beforeMenu != null) {
                beforeMenu.requestFocus();
            }
            root.removeView(menu);
            menu = null;
            beforeMenu = null;
        }
    }

    private Button choice(int text, Runnable action) {
        Button button = pill(text, v -> action.run());
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, px(76));
        size.topMargin = px(20);
        button.setLayoutParams(size);
        return button;
    }

    private Button pill(int text, View.OnClickListener action) {
        Button button = new Button(this);
        button.setId(View.generateViewId());
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 30 * unit);
        button.setTextColor(new android.content.res.ColorStateList(
                new int[][] {{android.R.attr.state_focused}, {}}, new int[] {0xFF14182A, WHITE}));
        button.setStateListAnimator(null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(px(36), 0, px(36), 0);
        StateListDrawable back = new StateListDrawable();
        back.addState(new int[] {android.R.attr.state_focused}, rounded(0xFFF4F1EC));
        back.addState(new int[0], wallpaper.glass(button, px(38), GLASS));
        button.setBackground(back);
        button.setOnClickListener(action);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, px(72));
        size.setMarginEnd(px(GAP));
        button.setLayoutParams(size);
        return button;
    }

    private GradientDrawable rounded(int colour) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadius(px(38));
        return shape;
    }

    private TextView clock(String hours12, String hours24, int size, String font) {
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour(hours12);
        clock.setFormat24Hour(hours24);
        clock.setGravity(Gravity.END);
        return style(clock, size, font);
    }

    private TextView label(String text, int size) {
        TextView label = style(new TextView(this), size, "sans-serif-medium");
        label.setText(text);
        label.setSingleLine();
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return label;
    }

    private TextView style(TextView view, int size, String font) {
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * unit);
        view.setTextColor(WHITE);
        view.setTypeface(Typeface.create(font, Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private int px(int units) {
        return Math.round(units * unit);
    }
}
