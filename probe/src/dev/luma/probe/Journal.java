package dev.luma.probe;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Deque;

/** Append-only test evidence. Never holds network addresses, account names or the pairing code. */
final class Journal {
    private static final long MAX_BYTES = 2_000_000;
    private static final int RECENT = 40;
    private static final Deque<String> recent = new ArrayDeque<>();

    private Journal() { }

    static synchronized void add(Context context, String event, Object... pairs) {
        try {
            JSONObject line = new JSONObject();
            line.put("t", System.currentTimeMillis());
            line.put("up_ms", SystemClock.elapsedRealtime());
            line.put("event", event);
            StringBuilder shown = new StringBuilder(event);
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                Object value = pairs[i + 1] == null ? JSONObject.NULL : pairs[i + 1];
                line.put((String) pairs[i], value);
                shown.append("  ").append(pairs[i]).append('=').append(value);
            }
            Log.i("LumaProbe", line.toString());
            recent.addLast(shown.toString());
            if (recent.size() > RECENT) {
                recent.removeFirst();
            }
            File file = file(context);
            if (file.length() < MAX_BYTES) {
                try (OutputStream out = new FileOutputStream(file, true)) {
                    out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (JSONException | IOException e) {
            Log.e("LumaProbe", "Could not write the journal", e);
        }
    }

    static synchronized String recent() {
        return String.join("\n", recent);
    }

    static synchronized byte[] all(Context context) throws IOException {
        File file = file(context);
        return file.exists() ? Files.readAllBytes(file.toPath()) : new byte[0];
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "journal.jsonl");
    }
}
