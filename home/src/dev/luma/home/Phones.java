package dev.luma.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Paired phones. Only hashes of their keys are stored. Safari, the Home Screen icon and a repeated scan each hold a key
 * of their own, so one phone can have several. Keys with the same name are the same phone, and leave together.
 */
final class Phones {
    private static final int MAX_WRONG_CODES = 5;
    private static final int MAX_PHONES = 12;
    private static final int MAX_KEYS = 40;
    /** After this long, another phone may have been given the same address on the home network. */
    private static final long SAME_ADDRESS_MS = 24 * 60 * 60_000L;
    /** How exact the time of last use is. Saving it with every tap would wear the projector's storage. */
    private static final long SAVE_USE_MS = 5 * 60_000L;
    /** A phone asks again when the Wi-Fi loses the answer. */
    private static final long REPEAT_MS = 2 * 60_000L;
    /** The names that the Mac's tools and the relay pair with. Several of the same kind get a number. */
    private static final java.util.regex.Pattern ASSISTANT =
            java.util.regex.Pattern.compile("(?:(?:Claude|ChatGPT) \\(internet\\)|Claude and ChatGPT)(?: \\d+)?");
    private static Phones instance;

    /** What an assistant may only do once the owner allows it on the projector. */
    enum Right { NAVIGATE, HOME, SEE, CAST }

    static final class Phone {
        final String name;
        final List<String> hashes = new ArrayList<>();
        /** When it last asked for anything, or 0 when that is not known. */
        long usedAt;

        Phone(String name) {
            this.name = name;
        }
    }

    /** Hash of each key, with the phone's name. */
    private final SharedPreferences prefs;
    /** For each hash, when it was last used and from which address at home. */
    private final SharedPreferences uses;
    /** The rights that the owner switched on, by the assistant's name. */
    private final SharedPreferences rights;
    private final SecureRandom random = new SecureRandom();
    private String code;
    private int wrongCodes;
    private Runnable onChange;
    private String lastAttempt = "";
    private String lastKey;
    private long lastPairedAt;

    private Phones(Context context) {
        prefs = context.getSharedPreferences("phones", Context.MODE_PRIVATE);
        uses = context.getSharedPreferences("phone-uses", Context.MODE_PRIVATE);
        rights = context.getSharedPreferences("phone-rights", Context.MODE_PRIVATE);
    }

    static synchronized Phones get(Context context) {
        if (instance == null) {
            instance = new Phones(context.getApplicationContext());
        }
        return instance;
    }

    /** The phone used last comes first. */
    synchronized List<Phone> list() {
        Map<String, Phone> phones = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            Phone phone = phones.computeIfAbsent(String.valueOf(entry.getValue()), Phone::new);
            phone.hashes.add(entry.getKey());
            phone.usedAt = Math.max(phone.usedAt, uses.getLong(entry.getKey() + ".at", 0));
        }
        List<Phone> sorted = new ArrayList<>(phones.values());
        sorted.sort((a, b) -> Long.compare(b.usedAt, a.usedAt));
        return sorted;
    }

    /** A phone can only be added while the projector shows this code. */
    synchronized String openPairing(Runnable changed) {
        onChange = changed;
        wrongCodes = 0;
        code = String.format(java.util.Locale.ROOT, "%06d", random.nextInt(1_000_000));
        return code;
    }

    synchronized void closePairing() {
        code = null;
        onChange = null;
    }

    synchronized boolean full() {
        return code != null && (list().size() >= MAX_PHONES || prefs.getAll().size() >= MAX_KEYS);
    }

    /**
     * Returns the new phone's key, or null when the code is wrong or no code is on screen. The attempt is a long random
     * text from the phone, so that asking again after a lost answer gives the same key. A phone that scanned the code
     * typed no name, so it takes the name of the phone that was just using the same address, if there is one.
     */
    synchronized String pair(String given, String name, boolean scanned, String from, String attempt) {
        long now = System.currentTimeMillis();
        if (attempt.length() >= 16 && attempt.equals(lastAttempt) && Math.abs(now - lastPairedAt) < REPEAT_MS) {
            return lastKey;
        }
        if (code == null || full()) {
            return null;
        }
        Runnable changed = onChange;
        if (!spend(shown -> MessageDigest.isEqual(shown.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8)))) {
            return null;
        }
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String key = Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        String clean = clean(name, "iPhone");
        String here = nameAt(from, now, scanned ? null : clean);
        String hash = hash(key);
        prefs.edit().putString(hash, here != null ? here : unused(clean)).commit();
        saveUse(hash, from, now);
        lastAttempt = attempt;
        lastKey = key;
        lastPairedAt = now;
        changed.run();
        return key;
    }

    /** Whether the code on screen passes this test. The code is then used up, and the projector shows a new one. */
    synchronized boolean useCode(Predicate<String> test) {
        Runnable changed = onChange;
        if (code == null || !spend(test)) {
            return false;
        }
        changed.run();
        return true;
    }

    private boolean spend(Predicate<String> test) {
        if (!test.test(code)) {
            if (++wrongCodes >= MAX_WRONG_CODES) {
                code = null; // Shows a fresh code on the projector.
                onChange.run();
            }
            return false;
        }
        code = null; // One code adds one phone.
        return true;
    }

    static String clean(String name, String otherwise) {
        String clean = name.replaceAll("[\\p{Cntrl}]", "").trim();
        return clean.isEmpty() ? otherwise : clean.substring(0, Math.min(30, clean.length()));
    }

    /** The phone that used this address last, and lately. With a name given, only a phone called that. */
    private String nameAt(String from, long now, String wanted) {
        String name = null;
        long latest = now - SAME_ADDRESS_MS;
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String each = String.valueOf(entry.getValue());
            long at = uses.getLong(entry.getKey() + ".at", 0);
            if (from != null && from.equals(uses.getString(entry.getKey() + ".from", null)) && at > latest
                    && (wanted == null || wanted.equalsIgnoreCase(each))) {
                name = each;
                latest = at;
            }
        }
        return name;
    }

    /** Phones added by camera are all called iPhone, so the second one becomes "iPhone 2". */
    private String unused(String name) {
        String free = name;
        for (int number = 2; taken(free); number++) {
            free = name + " " + number;
        }
        return free;
    }

    private boolean taken(String name) {
        for (Object each : prefs.getAll().values()) {
            if (name.equalsIgnoreCase(String.valueOf(each))) {
                return true;
            }
        }
        return false;
    }

    /** The address is the phone's own at home, or null for a request through the relay. */
    synchronized boolean knows(String key, String from) {
        if (key == null || key.isEmpty()) {
            return false;
        }
        String hash = hash(key);
        if (!prefs.contains(hash)) {
            return false;
        }
        long now = System.currentTimeMillis();
        boolean moved = from != null && !from.equals(uses.getString(hash + ".from", null));
        if (moved || Math.abs(now - uses.getLong(hash + ".at", 0)) > SAVE_USE_MS) {
            saveUse(hash, from, now);
        }
        return true;
    }

    static boolean isAssistant(String name) {
        return ASSISTANT.matcher(name).matches();
    }

    /**
     * Phones at home use Luma like its remote, as always. An assistant, and anything that comes through the relay, needs
     * each right to be switched on. Words from the screen, and showing the Mac, are only for assistants that were
     * allowed.
     */
    synchronized boolean may(String key, boolean away, Right right) {
        return right != Right.SEE && right != Right.CAST && isPhoneAtHome(key, away) || key != null && allowed(name(key), right);
    }

    /** Only these may press keys without Control's checks. */
    synchronized boolean isPhoneAtHome(String key, boolean away) {
        String name = key == null ? null : prefs.getString(hash(key), null);
        return name != null && !away && !isAssistant(name);
    }

    synchronized boolean allowed(String name, Right right) {
        return isAssistant(name) && rights.getBoolean(name + "/" + right, false);
    }

    synchronized void allow(String name, Right right, boolean on) {
        rights.edit().putBoolean(name + "/" + right, on).commit();
    }

    synchronized String name(String key) {
        return prefs.getString(hash(key), "");
    }

    private void saveUse(String hash, String from, long now) {
        SharedPreferences.Editor edit = uses.edit().putLong(hash + ".at", now);
        if (from != null) {
            edit.putString(hash + ".from", from);
        }
        edit.apply();
    }

    /** All of this phone's keys stop working. */
    synchronized void remove(Phone phone) {
        SharedPreferences.Editor names = prefs.edit(), times = uses.edit();
        for (String hash : phone.hashes) {
            names.remove(hash);
            times.remove(hash + ".at").remove(hash + ".from");
        }
        names.commit();
        times.apply();
        SharedPreferences.Editor allowed = rights.edit();
        for (Right right : Right.values()) {
            allowed.remove(phone.name + "/" + right);
        }
        allowed.commit();
        lastAttempt = "";
        lastKey = null;
    }

    private static String hash(String key) {
        try {
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
