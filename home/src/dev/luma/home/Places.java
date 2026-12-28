package dev.luma.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The photo behind Home: a new place every half hour while Home is on screen.
 * Every other photo is a new find from the featured landscapes on Wikimedia Commons. The rest are the checked ones in
 * places.json. The requests say nothing about the owner. The last few photos stay on the projector, so Home keeps
 * changing without the internet.
 */
final class Places {
    static final long CHANGE_MS = 30 * 60_000;
    /** The photo is a little larger than the screen, which leaves room to drift. */
    static final float ROOM = 1.1f;
    private static final int KEEP = 12;
    private static final int REMEMBER = 300;
    private static final int MAX_BYTES = 6 * 1024 * 1024;
    private static final long MAX_PIXELS = 6_000_000;
    private static final int MAX_REDIRECTS = 4;
    private static final String COMMONS = "https://commons.wikimedia.org/";
    /** Photos that Wikimedia's community voted among its best. New ones are added all the time. */
    private static final String[] CATEGORIES = {"landscapes", "landscapes", "mountains", "lakes", "sunsets", "coasts", "waterfalls"};
    private static final int FINDS_A_TIME = 20;
    private static final int TRIES = 2;
    /** Above these, the lower part of a photo is too bright or too busy to read Home on it. */
    private static final int MAX_BRIGHTNESS = 165;
    private static final int MAX_DETAIL = 16;

    interface Source {
        byte[] get(String address) throws IOException;
    }

    static volatile Source source = Places::download;

    interface Lookup {
        InetAddress[] find(String host) throws IOException;
    }

    static volatile Lookup lookup = InetAddress::getAllByName;
    static Random random = new Random();
    /** Wikimedia sometimes asks to wait. Until then Home uses the photos it has. */
    private static volatile long waitUntil;

    private Places() { }

    /** The place on screen now, or null for Luma's own landscape. */
    static JSONObject current(Context context) {
        List<JSONObject> saved = saved(context);
        return saved.isEmpty() || !file(context, saved.get(0)).exists() ? null : saved.get(0);
    }

    static boolean kept(Context context) {
        return Apps.prefs(context).getBoolean("place_kept", false);
    }

    static void keep(Context context, boolean on) {
        Apps.prefs(context).edit().putBoolean("place_kept", on).apply();
    }

    /** Which photo is current, so that Home can tell when it changed. */
    static String name(Context context) {
        JSONObject place = current(context);
        return place == null ? "" : place.optString("file");
    }

    static boolean due(Context context) {
        SharedPreferences prefs = Apps.prefs(context);
        if (kept(context)) {
            return false;
        }
        long age = System.currentTimeMillis() - prefs.getLong("place_at", 0);
        return age < 0 || age >= CHANGE_MS;
    }

    /** Moves to the next place. Slow, so call it off the main thread. Returns false when no other photo is available. */
    static synchronized boolean next(Context context, int width, int height) {
        SharedPreferences prefs = Apps.prefs(context);
        boolean findNew = prefs.getBoolean("place_new", false);
        prefs.edit().putBoolean("place_new", !findNew).apply();
        JSONObject place = findNew ? find(context, width, height) : null;
        if (place == null) {
            place = checked(context, width, height);
        }
        List<JSONObject> saved = saved(context);
        if (place == null && saved.size() > 1) {
            place = saved.get(saved.size() - 1); // No internet: the one not seen for longest.
        }
        return show(context, place);
    }

    /** Puts a stored photo first and forgets the oldest. */
    private static boolean show(Context context, JSONObject place) {
        if (place == null || !file(context, place).exists()) {
            return false;
        }
        List<JSONObject> saved = saved(context);
        String file = place.optString("file");
        saved.removeIf(old -> old.optString("file").equals(file));
        saved.add(0, place);
        while (saved.size() > KEEP) {
            file(context, saved.remove(saved.size() - 1)).delete();
        }
        Apps.prefs(context).edit().putString("places", new JSONArray(saved).toString())
                .putLong("place_at", System.currentTimeMillis()).apply();
        return true;
    }

    static String id(JSONObject place) {
        return Integer.toHexString(place.optString("file").hashCode());
    }

    /** Shows one of the photos already on the projector. */
    static synchronized boolean showSaved(Context context, String id) {
        for (JSONObject place : saved(context)) {
            if (id(place).equals(id)) {
                return show(context, place);
            }
        }
        return false;
    }

    /**
     * Shows a picture from the internet. Throws an IllegalArgumentException with a sentence for the owner when the address
     * may not be used, and an IOException when it gives no picture. Then the old photo stays. The address is not stored.
     */
    static synchronized JSONObject showAddress(Context context, String address, int width, int height) throws IOException {
        checkPublic(address);
        Uri uri = Uri.parse(address);
        String last = uri.getLastPathSegment();
        try {
            byte[] bytes = source.get(address);
            JSONObject place = new JSONObject().put("file", "web " + sha256(bytes)) // The picture can change at the same address.
                    .put("name", last == null || !last.matches(".*\\p{L}{3}.*\\.[A-Za-z]{3,4}") ? "Your picture" : title(last))
                    .put("credit", "From " + uri.getHost());
            File target = file(context, place);
            if (!target.exists()) {
                store(fill(decode(bytes, width, height), Math.round(width * ROOM), Math.round(height * ROOM)), target);
            }
            if (!show(context, place)) {
                throw new IOException("The picture could not be stored");
            }
            return place;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Only https, and never a device at home: an assistant must not use the projector to look around the network. If the
     * name leads elsewhere a moment later, the connection still fails, because https proves the name.
     */
    private static void checkPublic(String address) throws IOException {
        URL url;
        try {
            url = new java.net.URI(address).toURL();
        } catch (java.net.URISyntaxException | IllegalArgumentException | java.net.MalformedURLException e) {
            throw new IllegalArgumentException("That is not a web address.");
        }
        if (!"https".equals(url.getProtocol()) || url.getHost().isEmpty() || url.getUserInfo() != null) {
            throw new IllegalArgumentException("The address must start with https://.");
        }
        for (InetAddress at : lookup.find(url.getHost())) {
            byte[] bytes = at.getAddress();
            boolean uniqueLocal = bytes.length == 16 && (bytes[0] & 0xFE) == 0xFC;
            boolean shared = bytes.length == 4 && (bytes[0] & 0xFF) == 100 && (bytes[1] & 0xC0) == 64;
            if (at.isAnyLocalAddress() || at.isLoopbackAddress() || at.isLinkLocalAddress() || at.isSiteLocalAddress()
                    || at.isMulticastAddress() || uniqueLocal || shared) {
                throw new IllegalArgumentException("Luma only loads pictures from the internet, not from the home network.");
            }
        }
    }

    /** Reads a large picture at a smaller size, because the projector has little memory. */
    private static Bitmap decode(byte[] bytes, int width, int height) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            throw new IOException("Not a picture");
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (options.outWidth / (options.inSampleSize * 2) >= width * ROOM && options.outHeight / (options.inSampleSize * 2) >= height * ROOM
                || (long) options.outWidth * options.outHeight / ((long) options.inSampleSize * options.inSampleSize) > MAX_PIXELS) {
            options.inSampleSize *= 2;
        }
        Bitmap photo = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (photo == null) {
            throw new IOException("Not a picture");
        }
        return photo;
    }

    private static void store(Bitmap photo, File target) throws IOException {
        File part = new File(target.getPath() + ".part");
        target.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(part)) {
            photo.compress(Bitmap.CompressFormat.JPEG, 88, out);
        }
        if (!part.renameTo(target)) {
            throw new IOException("No room for the photo");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The next one from places.json, chosen by eye when Luma was built. */
    private static JSONObject checked(Context context, int width, int height) {
        JSONArray list = array(asset(context));
        if (list.length() == 0) {
            return null;
        }
        int index = Apps.prefs(context).getInt("place_checked", 0) % list.length();
        JSONObject place = list.optJSONObject(index);
        if (place == null || !fetch(context, place, width, height, false)) {
            return null;
        }
        Apps.prefs(context).edit().putInt("place_checked", index + 1).apply();
        return place;
    }

    /** A photo Luma has not shown before, from a random spot in one of the categories. */
    private static JSONObject find(Context context, int width, int height) {
        JSONArray seen = array(Apps.prefs(context).getString("places_seen", "[]"));
        String known = seen.toString() + asset(context);
        String start = "" + (char) ('A' + random.nextInt(26)) + (char) ('a' + random.nextInt(26));
        String address = COMMONS + "w/api.php?action=query&format=json&formatversion=2&generator=categorymembers&gcmtype=file"
                + "&gcmlimit=" + FINDS_A_TIME + "&gcmtitle=Category:Featured%20pictures%20of%20"
                + CATEGORIES[random.nextInt(CATEGORIES.length)] + "&gcmstartsortkeyprefix=" + start
                + "&prop=imageinfo&iiprop=size%7Cmime%7Cextmetadata&iiextmetadatafilter=LicenseShortName%7CArtist";
        List<JSONObject> found = new ArrayList<>();
        try {
            JSONObject query = new JSONObject(new String(get(address), StandardCharsets.UTF_8)).optJSONObject("query");
            JSONArray pages = query == null ? new JSONArray() : query.getJSONArray("pages");
            for (int i = 0; i < pages.length(); i++) {
                JSONObject place = suitable(pages.getJSONObject(i));
                if (place != null && !known.contains(JSONObject.quote(place.getString("file")))) {
                    found.add(place);
                }
            }
        } catch (IOException | JSONException e) {
            return null;
        }
        Collections.shuffle(found, random);
        for (JSONObject place : found.subList(0, Math.min(TRIES, found.size()))) {
            seen.put(place.optString("file"));
            while (seen.length() > REMEMBER) {
                seen.remove(0);
            }
            Apps.prefs(context).edit().putString("places_seen", seen.toString()).apply();
            if (fetch(context, place, width, height, true)) {
                return place;
            }
        }
        return null;
    }

    /** Wide, sharp and free to use with credit. */
    static JSONObject suitable(JSONObject page) throws JSONException {
        JSONObject info = page.getJSONArray("imageinfo").getJSONObject(0);
        JSONObject about = info.optJSONObject("extmetadata");
        double shape = info.getDouble("width") / info.getDouble("height");
        String licence = value(about, "LicenseShortName"), author = value(about, "Artist");
        if (!info.optString("mime").equals("image/jpeg") || info.getInt("width") < 2400 || shape < 1.4 || shape > 2
                || !licence.matches("CC0.*|CC BY(-SA)? \\d.*|Public domain") || author.isEmpty()) {
            return null;
        }
        String file = page.getString("title").replaceFirst("^File:", "");
        return new JSONObject().put("file", file).put("name", title(file))
                .put("credit", "Photo: " + shorten(author, 60) + ", " + licence);
    }

    private static String value(JSONObject about, String name) {
        JSONObject entry = about == null ? null : about.optJSONObject(name);
        return entry == null ? "" : android.text.Html.fromHtml(entry.optString("value"), 0).toString()
                .replaceAll("\\s+", " ").trim();
    }

    /** A file name without its ending, dates, camera numbers and remarks in brackets. */
    static String title(String file) {
        String name = file.replaceFirst("\\.[A-Za-z]+$", "").replace('_', ' ').replaceAll("\\([^)]*\\)", " ")
                .replaceAll("\\b[A-Z]*\\d[\\w-]*", " ").replaceAll("\\s+", " ").replaceAll("(?: ?[-,.] ?)+$", "")
                .replaceAll(" ,", ",").replaceAll("(?:, )+", ", ").trim();
        return name.isEmpty() ? "Wikimedia Commons" : shorten(name, 48);
    }

    private static String shorten(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length - 1).trim() + "…";
    }

    /** The current photo as a file's bytes, for the phone page. */
    static byte[] bytes(Context context) throws IOException {
        JSONObject place = current(context);
        if (place != null) {
            return Files.readAllBytes(file(context, place).toPath());
        }
        try (InputStream in = context.getResources().openRawResource(R.drawable.landscape)) {
            return read(in);
        }
    }

    /** A small copy for the phone page, which only needs its colours. The full photo takes seconds over this Wi-Fi. */
    static byte[] small(Context context) throws IOException {
        byte[] bytes = bytes(context);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 8;
        Bitmap photo = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (photo == null) {
            return bytes;
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        photo.compress(Bitmap.CompressFormat.JPEG, 70, out);
        return out.toByteArray();
    }

    static Bitmap photo(Context context, int width, int height) {
        try {
            byte[] bytes = bytes(context);
            Bitmap photo = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            return photo == null ? null : fill(photo, Math.round(width * ROOM), Math.round(height * ROOM));
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean fetch(Context context, JSONObject place, int width, int height, boolean judge) {
        File target = file(context, place);
        if (target.exists()) {
            return true;
        }
        try {
            byte[] bytes = get(COMMONS + "wiki/Special:FilePath/" + Uri.encode(place.getString("file")) + "?width=1920");
            Bitmap photo = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (photo == null) {
                return false;
            }
            photo = fill(photo, Math.round(width * ROOM), Math.round(height * ROOM));
            if (judge && !calm(photo)) {
                return false;
            }
            store(photo, target);
            return true;
        } catch (IOException | JSONException | RuntimeException e) {
            return false; // No internet, or the photo is gone. Home keeps what it has.
        }
    }

    /** Whether the lower third, where the apps are, is dark and quiet enough. */
    static boolean calm(Bitmap photo) {
        int width = 96, height = 54;
        Bitmap small = Bitmap.createScaledBitmap(photo, width, height, true);
        long light = 0, detail = 0;
        int count = 0;
        for (int y = height * 2 / 3; y < height; y++) {
            for (int x = 1; x < width; x++) {
                int here = grey(small.getPixel(x, y));
                light += here;
                detail += Math.abs(here - grey(small.getPixel(x - 1, y)));
                count++;
            }
        }
        return light / count <= MAX_BRIGHTNESS && detail / count <= MAX_DETAIL;
    }

    private static int grey(int colour) {
        return ((colour >> 16 & 255) * 3 + (colour >> 8 & 255) * 6 + (colour & 255)) / 10;
    }

    /** Scales and crops to exactly this size. */
    private static Bitmap fill(Bitmap photo, int width, int height) {
        if (photo.getWidth() == width && photo.getHeight() == height) {
            return photo;
        }
        float scale = Math.max((float) width / photo.getWidth(), (float) height / photo.getHeight());
        float left = (width - photo.getWidth() * scale) / 2, top = (height - photo.getHeight() * scale) / 2;
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        new Canvas(result).drawBitmap(photo, null,
                new RectF(left, top, left + photo.getWidth() * scale, top + photo.getHeight() * scale),
                new Paint(Paint.FILTER_BITMAP_FLAG));
        photo.recycle();
        return result;
    }

    private static byte[] get(String address) throws IOException {
        if (System.currentTimeMillis() < waitUntil) {
            throw new IOException("Wikimedia asked to wait");
        }
        return source.get(address);
    }

    private static byte[] download(String address) throws IOException {
        for (int i = 0; i < MAX_REDIRECTS; i++) {
            checkPublic(address); // Each time, because a redirect could lead into the home network.
            HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setInstanceFollowRedirects(false);
            try {
                int status = open(connection);
                if (status < 300 || status >= 400) {
                    try (InputStream in = connection.getInputStream()) {
                        return read(in);
                    }
                }
                String next = connection.getHeaderField("Location");
                if (next == null) {
                    throw new IOException("A redirect to nowhere");
                }
                address = new URL(new URL(address), next).toString();
            } catch (IllegalArgumentException e) {
                throw new IOException(e.getMessage());
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    /** Asks, and returns the status. */
    private static int open(HttpURLConnection connection) throws IOException {
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(12_000);
        connection.setRequestProperty("User-Agent", "LumaHome/1.0 (Android TV wallpaper)");
        int status = connection.getResponseCode();
        if ((status == 429 || status == 503) && connection.getURL().getHost().endsWith("wikimedia.org")) {
            int seconds = connection.getHeaderFieldInt("Retry-After", 60);
            waitUntil = System.currentTimeMillis() + Math.max(1, Math.min(seconds, 3600)) * 1000L;
        }
        return status;
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int count; (count = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, count);
            if (out.size() > MAX_BYTES) {
                throw new IOException("The photo is too large");
            }
        }
        return out.toByteArray();
    }

    private static String asset(Context context) {
        try {
            return Assets.text(context, "places.json");
        } catch (IOException e) {
            return "[]";
        }
    }

    private static JSONArray array(String json) {
        try {
            return new JSONArray(json);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** The photos on the projector, the current one first. */
    static List<JSONObject> saved(Context context) {
        JSONArray list = array(Apps.prefs(context).getString("places", "[]"));
        List<JSONObject> places = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            places.add(list.optJSONObject(i));
        }
        return places;
    }

    private static File file(Context context, JSONObject place) {
        return new File(new File(context.getCacheDir(), "photos"),
                id(place) + ".jpg");
    }
}
