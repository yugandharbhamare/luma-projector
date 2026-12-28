package dev.luma.home;

import android.content.Context;
import android.media.AudioManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What an assistant can do here, and why not for the rest. Kept honest: "cannot" means no supported way was found. */
final class Capabilities {
    private static final String LATER = "Planned for a later version of Luma.";
    private static final String BY_ARROWS = "Luma can only open the page. Choose there with the arrows.";

    private final JSONArray list = new JSONArray();
    private final String area;

    private Capabilities(String area) {
        this.area = area;
    }

    static JSONObject list(Context context, String area, boolean navigate, boolean home, boolean see, boolean cast) throws JSONException {
        Capabilities all = new Capabilities(area);
        boolean keys = HomeAccess.canPress(), screen = ScreenAccess.on(), media = MediaAccess.granted(context);
        boolean fixed = context.getSystemService(AudioManager.class).isVolumeFixed();
        String wallpaper = home ? null : "Switch on Wallpaper for this assistant under Connections, Added connections, on the projector.";
        String arrows = !navigate ? "Switch on Arrows and typing for this assistant under Connections, Added connections, on the projector."
                : !keys ? "Turn on Luma: Home button and phone remote in the projector's Accessibility settings."
                : !screen ? "Choose Allow search in other apps under Connections on the projector." : null;

        all.can("home", "next, saved or web wallpaper", "set_wallpaper", wallpaper);
        all.can("home", "keep a wallpaper, or change it every 30 minutes", "set_wallpaper", wallpaper);
        all.cannot("home", "rotation time, favourites, themes, own photo upload", LATER);
        all.cannot("home", "screensaver", "The maker's screensaver has no supported control.");

        all.can("input", "list the inputs and what is connected", "get_status", null);
        all.can("input", "open the projector's own Home, where HDMI is", "open", null, BY_ARROWS);
        all.cannot("input", "switch straight to HDMI", LATER);
        all.cannot("input", "name of the connected HDMI device", "Android keeps this for system apps.");

        all.can("casting", "tell whether a device is casting, and which added Mac", "get_status", null);
        all.can("casting", "start, stop and reconnect a Mac, as a mirror or a second display", "cast_screen",
                !cast ? "Switch on Casting your Mac for this assistant under Connections, Added connections, on the projector."
                : MacLink.get(context).list().isEmpty() ? "Add the Mac: open the Luma Mac app there and type the code from Connections on the projector."
                : null, "The Mac must be awake and unlocked.");
        all.cannot("casting", "start mirroring a phone or tablet", "This has to be started on that device. Choose the name that starts with EShare.");

        all.can("bluetooth", "list connected speakers and controllers", "get_status", null);
        all.can("bluetooth", "open Settings, where Bluetooth is", "open", null, BY_ARROWS);
        all.cannot("bluetooth", "scan and pair", LATER);
        all.cannot("bluetooth", "turn Bluetooth on or off", "Android 13 refuses this to ordinary apps.");

        all.can("wifi", "connection and signal", "get_status", null);
        all.can("wifi", "open Wi-Fi settings", "open", null, BY_ARROWS + " Changing the network cuts this connection.");
        all.cannot("wifi", "switch the network", "Android does not let an app choose the network.");

        all.can("picture", "open Settings, where brightness is", "open", null, BY_ARROWS);
        all.cannot("picture", "brightness, contrast and picture mode by value", "Only the maker's undocumented controls could do this.");
        all.cannot("picture", "colour temperature", "No control for it was found in this projector's software.");

        all.can("projection", "open the focus, projection or aspect ratio page", "open", null, BY_ARROWS);
        all.cannot("projection", "focus, keystone, zoom and orientation by value", "Only the maker's undocumented controls could do this.");

        all.can("sound", "volume, 0 to 100", "set_volume", fixed ? "The projector does not let apps change its volume." : null);
        all.can("sound", "mute", "set_sound", fixed ? "The projector does not let apps change its volume." : null);
        all.cannot("sound", "choose the sound output", "Android does not offer this to apps. Open the sound settings instead.");

        all.can("power", "open the power menu", "open_power_menu", keys ? null
                : "Turn on Luma: Home button and phone remote in the projector's Accessibility settings.", "The user chooses Power off.");
        all.cannot("power", "turn on", "Nothing listens while the projector is off. Use its own remote.");
        all.cannot("power", "standby", "Android's sleep froze this projector, so Luma never uses it.");
        all.cannot("power", "sleep timer", LATER);

        all.can("navigation", "arrows, OK, Back and Home", "press_keys", arrows, "Not while the power menu is open.");
        all.can("navigation", "say what is on screen and which item is selected", "get_screen_context",
                !see ? "Switch on Reading the screen for this assistant under Connections, Added connections, on the projector."
                : !screen ? "Choose Allow search in other apps under Connections on the projector." : null,
                "Not in apps that draw their own screen, on private pages or in notifications.");
        all.can("navigation", "scroll", "scroll", arrows);
        all.can("navigation", "type into the selected field", "type_text", arrows, "Never in password, sign-in, number or payment fields.");
        all.can("navigation", "open and switch apps", "open", null);
        all.can("navigation", "say how far the video is and how long it is", "get_playback_context", media ? null : "Choose Allow pause and resume under Connections on the projector.");
        all.can("navigation", "jump to a time, or forwards and backwards by any amount", "seek_to", media ? null : "Choose Allow pause and resume under Connections on the projector.",
                "Only in apps that offer it. get_playback_context says whether the open one does.");
        all.can("navigation", "pause and resume with proof", "control_playback", media ? null : "Choose Allow pause and resume under Connections on the projector.");
        String both = arrows != null ? arrows : !see ? "Switch on Reading the screen for this assistant under Connections, Added connections, on the projector." : null;
        all.can("navigation", "choose an item by its name, also through several menus", "navigate_to", both,
                "Not in apps that draw their own screen. Reset, accounts, purchases and Wi-Fi stay with the user.");
        all.cannot("navigation", "close an app", LATER);
        return new JSONObject().put("capabilities", all.list);
    }

    private void can(String area, String what, String tool, String missing) throws JSONException {
        can(area, what, tool, missing, null);
    }

    /** Something Luma does, once whatever is missing has been switched on. */
    private void can(String area, String what, String tool, String missing, String note) throws JSONException {
        JSONObject entry = new JSONObject().put("area", area).put("what", what).put("tool", tool)
                .put("status", missing == null ? "available" : "needs_user");
        add(area, missing != null ? entry.put("reason", missing) : note != null ? entry.put("note", note) : entry);
    }

    private void cannot(String area, String what, String reason) throws JSONException {
        add(area, new JSONObject().put("area", area).put("what", what)
                .put("status", reason.equals(LATER) ? "planned" : "unsupported").put("reason", reason));
    }

    private void add(String of, JSONObject entry) {
        if (area.isEmpty() || area.equals(of)) {
            list.put(entry);
        }
    }
}
