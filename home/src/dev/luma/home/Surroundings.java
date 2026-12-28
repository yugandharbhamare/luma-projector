package dev.luma.home;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.os.Build;
import android.view.InputDevice;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** What is connected to the projector, as far as Android tells every app. No addresses and no network names. */
final class Surroundings {
    private static final int NO_SIGNAL_VALUE = -127;

    private Surroundings() { }

    /** The projector's HDMI and other hardware inputs. Empty when Android lists none. */
    static JSONArray inputs(Context context) throws JSONException {
        JSONArray inputs = new JSONArray();
        TvInputManager manager = context.getSystemService(TvInputManager.class);
        if (manager == null) {
            return inputs;
        }
        try {
            for (TvInputInfo input : manager.getTvInputList()) {
                if (input.isPassthroughInput() && !input.isHidden(context)) {
                    CharSequence name = input.loadLabel(context);
                    int state = manager.getInputState(input.getId());
                    inputs.put(new JSONObject().put("input_id", input.getId()).put("name", name == null ? "" : name.toString())
                            .put("hdmi", input.getType() == TvInputInfo.TYPE_HDMI)
                            .put("connection", state == TvInputManager.INPUT_STATE_CONNECTED ? "connected"
                                    : state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY ? "connected, asleep" : "nothing connected"));
                }
            }
        } catch (RuntimeException e) { // Maker's software. A strange input must not hide the rest of the status.
            android.util.Log.w("Luma", "Inputs not read", e);
        }
        return inputs;
    }

    static JSONObject wifi(Context context) throws JSONException {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities network = manager.getNetworkCapabilities(manager.getActiveNetwork());
        JSONObject wifi = new JSONObject().put("connected", network != null && network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                .put("internet", network != null && network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
        if (network == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !(network.getTransportInfo() instanceof WifiInfo)) {
            return wifi;
        }
        WifiInfo info = (WifiInfo) network.getTransportInfo();
        int signal = info.getRssi();
        if (signal > NO_SIGNAL_VALUE && signal < 0) {
            wifi.put("signal_dbm", signal).put("signal", signal >= -60 ? "good" : signal >= -72 ? "fair" : "weak");
        }
        return info.getFrequency() > 0 ? wifi.put("band", info.getFrequency() > 5900 ? "6 GHz" : info.getFrequency() > 4900 ? "5 GHz" : "2.4 GHz") : wifi;
    }

    /** Speakers, headphones, keyboards and controllers. */
    static JSONArray devices(AudioManager audio) throws JSONException {
        JSONArray devices = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            String kind = kind(device);
            if ((kind.equals("Bluetooth") || kind.equals("USB") || kind.equals("headphones"))
                    && seen.add(kind + device.getProductName())) {
                devices.put(new JSONObject().put("name", String.valueOf(device.getProductName())).put("kind", kind + " sound"));
            }
        }
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && device.isExternal() && !device.isVirtual()
                    && seen.add(device.getName())) {
                devices.put(new JSONObject().put("name", device.getName()).put("kind", "remote, keyboard or controller"));
            }
        }
        return devices;
    }

    static String kind(AudioDeviceInfo device) {
        switch (device.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "built-in speaker";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: return "Bluetooth";
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC: return "HDMI";
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "USB";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_LINE_ANALOG: return "headphones";
            default: return "other";
        }
    }
}
