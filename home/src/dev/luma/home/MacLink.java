package dev.luma.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Passes cast commands to the owner's Mac, where the Luma Mac app keeps one question open to the projector: "anything to
 * do?". The Mac only ever connects out, and only at home. Both sides sign every message with a key that never crossed the
 * network, so a recording of the Wi-Fi can neither start a cast nor pretend to be the Mac. Somebody who actively stands between the
 * two at the moment of adding could still try all codes and share the key. They would gain little: the Mac only casts to the
 * receiver at Luma's own address, and its app does nothing else.
 */
final class MacLink {
    static final int MAX_MACS = 3;
    /** Also how old the Mac's state can be. */
    private static final long HOLD_MS = 12_000;
    /** A Mac that asked again this lately is still there. */
    private static final long GAP_MS = 4000;
    /** Nothing waits for a Mac that sleeps. A command that is not fetched at once is dropped. */
    private static final long FETCH_MS = 4000;
    private static final long HELLO_MS = 60_000;

    static final class Reply {
        final boolean fetched;
        /** What the Mac said, or null when it has not answered in time. */
        final JSONObject result;

        Reply(boolean fetched, JSONObject result) {
            this.fetched = fetched;
            this.result = result;
        }
    }

    static final class Machine {
        final String id, name;
        private final byte[] key;
        private long lastSeq, seenAt = -GAP_MS;
        private int waiting;
        private JSONObject state = new JSONObject();
        private JSONObject command, result;
        private boolean fetched;

        private Machine(String id, String name, byte[] key) {
            this.id = id;
            this.name = name;
            this.key = key;
        }
    }

    private static MacLink instance;

    private final SharedPreferences prefs;
    private final Phones phones;
    private final SecureRandom random = new SecureRandom();
    /** New with every start of Luma, so messages recorded earlier are worthless. */
    private final String session = token();
    private final Map<String, Machine> machines = new LinkedHashMap<>();
    private byte[] newKey;
    private String newId;
    private long newAt;

    private MacLink(Context context) {
        prefs = context.getSharedPreferences("macs", Context.MODE_PRIVATE);
        phones = Phones.get(context);
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String[] parts = String.valueOf(entry.getValue()).split(" ", 2);
            machines.put(entry.getKey(), new Machine(entry.getKey(), parts[1], Base64.decode(parts[0], Base64.NO_WRAP)));
        }
    }

    static synchronized MacLink get(Context context) {
        if (instance == null) {
            instance = new MacLink(context.getApplicationContext());
        }
        return instance;
    }

    // Adding a Mac

    /** The first half: both sides make a key that a listener cannot work out. */
    synchronized JSONObject hello(JSONObject request) throws JSONException {
        try {
            byte[] theirs = Base64.decode(request.optString("public"), Base64.NO_WRAP);
            PublicKey mac = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(theirs));
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair own = generator.generateKeyPair();
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(own.getPrivate());
            agreement.doPhase(mac, true);
            byte[] ours = own.getPublic().getEncoded();
            newKey = derive(agreement.generateSecret(), theirs, ours);
            newId = token();
            newAt = SystemClock.elapsedRealtime();
            return new JSONObject().put("id", newId).put("public", Base64.encodeToString(ours, Base64.NO_WRAP));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    /** The second half: the Mac proves that its user reads the code on the projector, without sending it. Null if not. */
    synchronized JSONObject pair(JSONObject request) throws JSONException {
        boolean known = newKey != null && request.optString("id").equals(newId)
                && SystemClock.elapsedRealtime() - newAt < HELLO_MS;
        if (!known || full()) {
            return null;
        }
        byte[] key = newKey;
        newKey = null; // One try for each hello.
        String[] code = new String[1];
        boolean proved = phones.useCode(shown -> {
            code[0] = shown;
            return same(sign(key, "mac:" + shown), request.optString("proof"));
        });
        if (!proved) {
            return null;
        }
        String name = Phones.clean(request.optString("name"), "Mac");
        for (Machine old : list()) {
            if (old.name.equalsIgnoreCase(name)) {
                remove(old); // The same Mac, added again.
            }
        }
        prefs.edit().putString(newId, Base64.encodeToString(key, Base64.NO_WRAP) + " " + name).commit();
        machines.put(newId, new Machine(newId, name, key));
        return new JSONObject().put("proof", sign(key, "luma:" + code[0]));
    }

    synchronized boolean full() {
        return machines.size() >= MAX_MACS;
    }

    synchronized List<Machine> list() {
        return new ArrayList<>(machines.values());
    }

    synchronized void remove(Machine machine) {
        prefs.edit().remove(machine.id).commit();
        machines.remove(machine.id);
        notifyAll();
    }

    // The open question

    /**
     * Takes the Mac's state and the result of its last command, then waits for the next command. Null when the message
     * is not from a Mac that Luma knows.
     */
    synchronized JSONObject exchange(JSONObject envelope) throws JSONException {
        Machine mac = machines.get(envelope.optString("mac"));
        String text = envelope.optString("p");
        if (mac == null || !same(sign(mac.key, "mac>" + text), envelope.optString("s"))) {
            return null;
        }
        JSONObject message = new JSONObject(text);
        long seq = message.optLong("seq");
        JSONObject answer = new JSONObject().put("seq", seq).put("session", session);
        if (!session.equals(message.optString("session"))) {
            return seal(mac, answer); // It asks again with the right session.
        }
        if (seq <= mac.lastSeq) {
            return null; // A recording.
        }
        mac.lastSeq = seq;
        mac.state = message.optJSONObject("state") == null ? new JSONObject() : message.getJSONObject("state");
        mac.seenAt = SystemClock.elapsedRealtime();
        if (mac.command != null && mac.fetched) {
            // It carries out one command before it asks again, so a missing result means that the command got lost.
            JSONObject result = message.optJSONObject("result");
            mac.result = result != null && mac.command.getString("id").equals(result.optString("id")) ? result
                    : new JSONObject().put("error", "lost");
        }
        notifyAll();
        mac.waiting++;
        try {
            long end = mac.seenAt + HOLD_MS;
            for (long now; (now = SystemClock.elapsedRealtime()) < end && mac.lastSeq == seq && machines.containsKey(mac.id); ) {
                if (mac.command != null && !mac.fetched) {
                    mac.fetched = true;
                    answer.put("command", mac.command);
                    notifyAll();
                    break;
                }
                wait(end - now);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            mac.waiting--;
            mac.seenAt = SystemClock.elapsedRealtime();
        }
        return seal(mac, answer);
    }

    private JSONObject seal(Machine mac, JSONObject answer) throws JSONException {
        String text = answer.toString();
        return new JSONObject().put("p", text).put("s", sign(mac.key, "luma>" + text));
    }

    // Asking a Mac

    synchronized boolean connected(Machine mac) {
        return mac.waiting > 0 || mac.command != null || SystemClock.elapsedRealtime() - mac.seenAt < GAP_MS;
    }

    /** What the Mac said last: allowed, trusted, locked, receiver and casting. Only true while it is connected. */
    synchronized JSONObject state(Machine mac) {
        return mac.state;
    }

    /** Sends one command and waits. Null when the Mac is busy with another. */
    synchronized Reply ask(Machine mac, String action, String mode, long waitMs) throws JSONException {
        if (mac.command != null) {
            return null;
        }
        long start = SystemClock.elapsedRealtime();
        mac.fetched = false;
        mac.result = null;
        mac.command = new JSONObject().put("id", token()).put("action", action).put("mode", mode.isEmpty() ? null : mode);
        notifyAll();
        try {
            for (long now; mac.result == null && (now = SystemClock.elapsedRealtime()) - start < (mac.fetched ? waitMs : FETCH_MS); ) {
                wait((mac.fetched ? waitMs : FETCH_MS) - (now - start));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Reply reply = new Reply(mac.fetched, mac.result);
        mac.command = null;
        return reply;
    }

    /** For the status: every added Mac, and what it shows on the projector. */
    synchronized JSONArray status() throws JSONException {
        JSONArray all = new JSONArray();
        for (Machine mac : machines.values()) {
            boolean here = connected(mac);
            JSONObject entry = new JSONObject().put("device", mac.name).put("connected", here);
            if (here) {
                String mode = mac.state.optString("casting");
                entry.put("casting", !mode.isEmpty());
                if (!mode.isEmpty()) {
                    entry.put("mode", mode);
                }
                entry.put("ready", mac.state.optBoolean("allowed") && mac.state.optBoolean("trusted")
                        && !mac.state.optBoolean("locked"));
            }
            all.put(entry);
        }
        return all;
    }

    // Keys

    private String token() {
        byte[] bytes = new byte[12];
        random.nextBytes(bytes);
        return Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    /** HKDF with SHA-256. Both public keys go in, so neither can be swapped on the way. */
    static byte[] derive(byte[] secret, byte[] macPublic, byte[] lumaPublic) {
        byte[] first = hmac("luma-mac-1".getBytes(StandardCharsets.UTF_8), secret);
        byte[] info = new byte[macPublic.length + lumaPublic.length + 1];
        System.arraycopy(macPublic, 0, info, 0, macPublic.length);
        System.arraycopy(lumaPublic, 0, info, macPublic.length, lumaPublic.length);
        info[info.length - 1] = 1;
        return hmac(first, info);
    }

    static String sign(byte[] key, String text) {
        return Base64.encodeToString(hmac(key, text.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
