package dev.luma.home;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the choices of the open app are, so a phone can pick one by its place on the screen.
 * Only places are read and sent, never what a tile says.
 */
final class Tiles {
    private static final int MAX = 150; // A search page has 36 keys before its first result.
    private static final int SCALE = 1000;

    private final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
    private final List<Rect> places = new ArrayList<>();
    private final int width;
    private final int height;

    private final Rect focus;

    /** The focus is the place of the selection, or empty. */
    Tiles(AccessibilityNodeInfo root, Rect focus, int width, int height) {
        this.focus = focus;
        this.width = width;
        this.height = height;
        Rect screen = new Rect(0, 0, width, height);
        for (AccessibilityNodeInfo node : SearchBox.visible(root)) {
            Rect place = new Rect();
            node.getBoundsInScreen(place);
            // An item the size of the screen is the app drawing everything itself.
            // YouTube also adds a few specks in a corner that nobody could choose.
            boolean tile = node.isFocusable() && node.isEnabled() && place.intersect(screen) && place.width() >= width / 50
                    && place.height() >= height / 36 && (long) place.width() * place.height() < (long) width * height / 2;
            if (tile && nodes.size() < MAX) {
                nodes.add(node);
                places.add(place);
            }
        }
        for (int i = places.size() - 1; i >= 0; i--) {
            if (holdsAnother(i)) { // A row that holds tiles is not a choice itself.
                places.remove(i);
                nodes.remove(i);
            }
        }
    }

    private boolean holdsAnother(int row) {
        for (int i = 0; i < places.size(); i++) {
            if (i != row && places.get(row).contains(places.get(i)) && !places.get(i).contains(places.get(row))) {
                return true;
            }
        }
        return false;
    }

    /** The tile at this place, in thousandths of the screen, or the nearest one. Null when the app shows none. */
    AccessibilityNodeInfo at(int x, int y) {
        int left = x * width / SCALE, top = y * height / SCALE;
        AccessibilityNodeInfo best = null;
        double least = Double.MAX_VALUE;
        for (int i = 0; i < places.size(); i++) {
            Rect place = places.get(i);
            double far = Math.hypot(Math.max(Math.max(place.left - left, 0), left - place.right),
                    Math.max(Math.max(place.top - top, 0), top - place.bottom));
            if (far < least) {
                least = far;
                best = nodes.get(i);
            }
        }
        return best;
    }

    /** The tile that has the selection, or -1. Some apps give it to a part of a tile. */
    private int selected() {
        for (int i = 0; i < places.size(); i++) {
            if (nodes.get(i).isFocused() || !focus.isEmpty() && places.get(i).contains(focus.centerX(), focus.centerY())
                    && focus.width() <= places.get(i).width() + width / 20) {
                return i;
            }
        }
        return -1;
    }

    /** The arrow into or out of a menu down the left side, when the selection and this tile are on different sides of it. */
    String pastMenu(AccessibilityNodeInfo tile) {
        if (tile == null || focus.isEmpty()) {
            return null;
        }
        Rect goal = new Rect();
        tile.getBoundsInScreen(goal);
        boolean toMenu = inMenu(goal), inMenu = inMenu(focus);
        return toMenu == inMenu ? null : toMenu ? "left" : "right";
    }

    /** A menu starts at the left edge. It can be wider while it is open. */
    private boolean inMenu(Rect place) {
        return place.left < width / 40 && place.width() < width / 3;
    }

    Rect focus() {
        return focus;
    }

    JSONObject json() throws JSONException {
        JSONArray all = new JSONArray();
        for (int i = 0; i < places.size(); i++) {
            Rect place = places.get(i);
            all.put(new JSONArray().put(place.left * SCALE / width).put(place.top * SCALE / height)
                    .put(place.right * SCALE / width).put(place.bottom * SCALE / height));
        }
        return new JSONObject().put("tiles", all).put("on", selected());
    }
}
