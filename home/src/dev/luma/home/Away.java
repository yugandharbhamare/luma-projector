package dev.luma.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.net.URI;
import java.security.SecureRandom;

/** Whether Claude and ChatGPT may reach the projector from outside the home. Off until the owner turns it on. */
final class Away {
    private static final String ON = "on";
    private static final String KEY = "key";

    private Away() { }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("away", Context.MODE_PRIVATE);
    }

    /** Null until this build has a relay to use. The keys must travel encrypted, so nothing but wss is accepted. */
    static URI relay(Context context) {
        String address = context.getString(R.string.relay);
        return address.startsWith("wss://") ? URI.create(address) : null;
    }

    static boolean on(Context context) {
        return relay(context) != null && prefs(context).getBoolean(ON, false);
    }

    static void set(Context context, boolean on) {
        prefs(context).edit().putBoolean(ON, on).apply();
        Receiver.start(context);
    }

    /** Proves to the relay that this is the same projector as before. Made once, and never shown. */
    static synchronized String key(Context context) {
        String key = prefs(context).getString(KEY, null);
        if (key == null) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            key = Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            prefs(context).edit().putString(KEY, key).commit();
        }
        return key;
    }
}
