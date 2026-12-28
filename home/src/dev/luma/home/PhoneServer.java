package dev.luma.home;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Serves the phone page and takes commands from paired phones, on the home network only.
 * The traffic is not encrypted, so anyone who can record the home Wi-Fi could copy a phone's key. The key can
 * only do what Remote allows, and removing the phone on the projector makes it useless.
 */
final class PhoneServer extends Thread implements Closeable {
    static final int PORT = 8765;
    /** Room for a picture's address. */
    private static final int MAX_BODY = 4096;
    private static final int MAX_HEADERS = 8192;
    private static final int TIMEOUT_MS = 5000;
    /** An open connection saves a slow round trip on this projector's Wi-Fi. */
    private static final int IDLE_TIMEOUT_MS = 5 * 60_000;
    /** Phones hold a few connections each, and an open one must not block the others. */
    private static final int MAX_CLIENTS = 24;

    private static final class Reply {
        final int status;
        final String type;
        final byte[] body;

        Reply(int status, String type, byte[] body) {
            this.status = status;
            this.type = type;
            this.body = body;
        }

        Reply(int status, String type, String body) {
            this(status, type + "; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
        }

        static Reply text(int status, String body) {
            return new Reply(status, "text/plain", body);
        }
    }

    private final Context context;
    private final Remote remote;
    private final Control control;
    private final ServerSocket socket = new ServerSocket();
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers =
            new ThreadPoolExecutor(0, MAX_CLIENTS, 10, TimeUnit.SECONDS, new SynchronousQueue<>());

    PhoneServer(Context context, int port) throws IOException {
        super("luma-phones");
        this.context = context;
        this.remote = new Remote(context);
        this.control = new Control(context, remote);
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(port));
    }

    int port() {
        return socket.getLocalPort();
    }

    @Override
    public void run() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                clients.add(client);
                try {
                    workers.execute(() -> serve(client));
                } catch (RejectedExecutionException e) {
                    drop(client);
                }
            } catch (IOException e) {
                // A closed server socket or one failed connection. The loop condition decides which.
            }
        }
    }

    private void serve(Socket client) {
        try {
            InetAddress from = client.getInetAddress();
            if (from.isSiteLocalAddress() || from.isLoopbackAddress() || from.isLinkLocalAddress()) {
                client.setTcpNoDelay(true);
                client.setSoTimeout(TIMEOUT_MS);
                InputStream in = new BufferedInputStream(client.getInputStream());
                for (boolean keep = true; keep; ) {
                    keep = answerNext(client, in);
                    client.setSoTimeout(IDLE_TIMEOUT_MS);
                }
            }
        } catch (IOException e) {
            // The phone left.
        } catch (JSONException | RuntimeException e) {
            android.util.Log.e("Luma", "Request failed", e);
        } finally {
            drop(client);
        }
    }

    /** Answers one request. Returns whether the connection stays open for another. */
    private boolean answerNext(Socket client, InputStream in) throws IOException, JSONException {
        String[] request = readLine(in).split(" ");
        client.setSoTimeout(TIMEOUT_MS);
        long start = SystemClock.elapsedRealtime();
        Map<String, String> headers = new HashMap<>();
        int size = 0;
        for (String line; !(line = readLine(in)).isEmpty(); ) {
            size += line.length();
            int colon = line.indexOf(':');
            if (colon < 1 || size > MAX_HEADERS) {
                send(client, Reply.text(400, "Bad request"), 0, false);
                return false;
            }
            headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
        }
        // The body is read even when it is not needed, so it cannot be mistaken for the next request.
        String body = readBody(in, headers.get("content-length"));
        boolean keep = body != null && !headers.containsKey("transfer-encoding")
                && !headers.getOrDefault("connection", "").equalsIgnoreCase("close");
        send(client, answer(request, headers, body == null ? "" : body, client.getInetAddress().getHostAddress()), SystemClock.elapsedRealtime() - start, keep);
        return keep;
    }

    private Reply answer(String[] request, Map<String, String> headers, String body, String from) throws IOException, JSONException {
        if (request.length != 3 || !fromLuma(headers)) {
            return Reply.text(403, "Open Luma's own address.");
        }
        return answer(request[0], request[1], key(headers), body, from);
    }

    /** The same answers for Claude and ChatGPT away from home. RelayLink lets only a few requests get this far. */
    RelayLink.Answer answerAway(String method, String path, String key, String body) throws IOException, JSONException {
        Reply reply = answer(method, path, key, body, null);
        return new RelayLink.Answer(reply.status, new String(reply.body, StandardCharsets.UTF_8));
    }

    private Reply answer(String method, String path, String key, String body, String from) throws IOException, JSONException {
        if (method.equals("GET")) {
            // The QR code adds the version, so a phone never opens an older page that it kept.
            if (path.equals("/") || path.startsWith("/?")) {
                return new Reply(200, "text/html", Assets.text(context, "phone.html")
                        .replace("{{version}}", context.getString(R.string.version)));
            }
            if (path.equals("/icon.png")) {
                return new Reply(200, "image/png", Assets.bytes(context, "icon.png"));
            }
            if (path.equals("/now")) {
                return Phones.get(context).knows(key, from)
                        ? new Reply(200, "application/json", remote.now().toString()) : notPaired();
            }
            if (path.equals("/look")) {
                return Phones.get(context).knows(key, from)
                        ? new Reply(200, "application/json", remote.look().toString()) : notPaired();
            }
            if (path.equals("/tiles")) {
                return Phones.get(context).knows(key, from)
                        ? new Reply(200, "application/json", ScreenAccess.tiles().json().toString()) : notPaired();
            }
            if (path.equals("/health")) {
                return Phones.get(context).knows(key, from) ? Reply.text(200, remote.health()) : notPaired();
            }
            if (path.equals("/photo")) {
                return Phones.get(context).knows(key, from) ? new Reply(200, "image/jpeg", Places.small(context)) : notPaired();
            }
            if (path.startsWith("/art/")) {
                byte[] picture = Phones.get(context).knows(key, from)
                        ? remote.picture(path.substring("/art/".length())) : null;
                return picture == null ? Reply.text(404, "Not found") : new Reply(200, "image/jpeg", picture);
            }
            if (path.equals("/state")) {
                return Phones.get(context).knows(key, from)
                        ? new Reply(200, "application/json", remote.state().toString()) : notPaired();
            }
            // Commands need POST, so a link preview or a browser guess can never start one.
            return Reply.text(404, "Not found");
        }
        if (!method.equals("POST")) {
            return Reply.text(405, "Not allowed");
        }
        if (path.equals("/pair")) {
            return pair(body, from);
        }
        if (path.startsWith("/mac/") && from != null) {
            return mac(path.substring("/mac/".length()), json(body));
        }
        if (path.startsWith("/control/")) {
            if (!Phones.get(context).knows(key, from)) {
                return notPaired();
            }
            JSONObject result = control.run(path.substring("/control/".length()), json(body), key, from == null);
            return result == null ? Reply.text(404, "Luma does not know that command.")
                    : new Reply(200, "application/json", result.toString());
        }
        if (path.startsWith("/do/")) {
            return act(key, path.substring("/do/".length()), body, from);
        }
        if (path.startsWith("/siri/")) {
            // Shortcuts gets one link to paste, so the phone's key is part of it.
            String[] parts = path.substring("/siri/".length()).split("/", 2);
            return act(parts[0], parts.length == 2 ? parts[1] : "", body, from);
        }
        return Reply.text(404, "Not found");
    }

    /** Another website cannot reach Luma through a phone's browser, not even by pointing its own name here. */
    private static boolean fromLuma(Map<String, String> headers) {
        String host = headers.getOrDefault("host", "");
        String name = host.replaceAll(":\\d+$", "").toLowerCase(Locale.ROOT);
        boolean ours = name.equals(Receiver.NAME + ".local") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}");
        String origin = headers.get("origin");
        return ours && (origin == null || origin.equalsIgnoreCase("http://" + host));
    }

    private static String key(Map<String, String> headers) {
        String given = headers.getOrDefault("authorization", "");
        return given.startsWith("Bearer ") ? given.substring("Bearer ".length()) : null;
    }

    private static Reply notPaired() {
        return Reply.text(401, "This phone is not added to Luma. Open Connections on the projector.");
    }

    private Reply act(String key, String action, String body, String from) throws JSONException {
        if (!Phones.get(context).knows(key, from)) {
            return notPaired();
        }
        // Assistants press keys only through Control, which knows where they may not choose.
        if (action.matches("keys|point|ask") && !Phones.get(context).isPhoneAtHome(key, from == null)
                || action.startsWith("photo-") && !Phones.get(context).may(key, from == null, Phones.Right.HOME)) {
            return Reply.text(403, "Luma does not allow that for this connection.");
        }
        String result = action.equals("keys") ? press(json(body))
                : action.equals("ask") ? remote.ask(words(body))
                : action.equals("point") ? point(json(body))
                : action.equals("watch") ? remote.watch(json(body).optString("id"))
                : action.equals("volume") ? remote.setVolume(json(body).optInt("percent", -1))
                : action.equals("search") ? remote.searchIn(json(body).optString("app"), words(body))
                : remote.run(action);
        return result == null ? Reply.text(404, "Luma does not know that command.") : Reply.text(200, result);
    }

    private String press(JSONObject request) {
        return remote.inOrder(request, () -> remote.press(request.optJSONArray("keys"), request.optString("id")));
    }

    private String point(JSONObject place) {
        int x = place.optInt("x", -1), y = place.optInt("y", -1);
        boolean valid = x >= 0 && x <= 1000 && y >= 0 && y <= 1000;
        return valid ? remote.inOrder(place, () -> ScreenAccess.point(x, y) ? "" : "no") : "no";
    }

    private static JSONObject json(String body) {
        try {
            return new JSONObject(body);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static String words(String body) {
        return json(body).optString("text");
    }

    private Reply pair(String body, String from) throws JSONException {
        JSONObject request;
        try {
            request = new JSONObject(body);
        } catch (JSONException e) {
            return Reply.text(400, "Bad request");
        }
        if (Phones.get(context).full()) {
            return Reply.text(403, "Luma has no room for another phone. Remove one under Added connections on the projector.");
        }
        String key = Phones.get(context).pair(request.optString("code").replace(" ", ""), request.optString("name"),
                request.optBoolean("scan"), from, request.optString("attempt"));
        return key == null
                ? Reply.text(403, "That code is not right. Check the Connections page on the projector.")
                : new Reply(200, "application/json", new JSONObject().put("key", key).toString());
    }

    /** The Luma Mac app, at home only. It gets cast commands and nothing else. */
    private Reply mac(String path, JSONObject request) throws JSONException {
        MacLink macs = MacLink.get(context);
        if (path.equals("link")) {
            JSONObject answer = macs.exchange(request);
            return answer == null ? Reply.text(401, "This Mac is not added to Luma.") : new Reply(200, "application/json", answer.toString());
        }
        if (macs.full()) {
            return Reply.text(403, "Luma has no room for another Mac. Remove one under Added connections on the projector.");
        }
        JSONObject answer = path.equals("hello") ? macs.hello(request) : path.equals("pair") ? macs.pair(request) : null;
        return answer == null
                ? Reply.text(403, "That code is not right. Check the Connections page on the projector.")
                : new Reply(200, "application/json", answer.toString());
    }

    private static String readBody(InputStream in, String length) throws IOException {
        if (length == null) {
            return "";
        }
        int expected;
        try {
            expected = Integer.parseInt(length);
        } catch (NumberFormatException e) {
            return null;
        }
        if (expected < 0 || expected > MAX_BODY) {
            return null;
        }
        byte[] body = new byte[expected];
        for (int read = 0; read < expected; ) {
            int n = in.read(body, read, expected - read);
            if (n < 0) {
                return null;
            }
            read += n;
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b; (b = in.read()) != '\n'; ) {
            if (b < 0 || line.size() > MAX_HEADERS) {
                throw new IOException("Bad request line");
            }
            if (b != '\r') {
                line.write(b);
            }
        }
        return new String(line.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Sends headers and body in one write, so the body never waits for the phone to confirm the headers. */
    private static void send(Socket client, Reply reply, long tookMs, boolean keep) throws IOException {
        byte[] body = reply.body;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("HTTP/1.1 " + reply.status + " Status\r\nContent-Type: " + reply.type + "\r\n"
                // The phone keeps the page itself and asks for a new one after an update. Nothing private is in it.
                + "Cache-Control: " + (reply.type.startsWith("text/html") ? "private, max-age=2592000" : "no-store") + "\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n"
                + "Referrer-Policy: no-referrer\r\nX-Luma-Ms: " + tookMs + "\r\nConnection: " + (keep ? "keep-alive" : "close")
                + "\r\nContent-Length: " + body.length + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(body);
        client.getOutputStream().write(out.toByteArray());
        client.getOutputStream().flush();
    }

    private void drop(Socket client) {
        clients.remove(client);
        try {
            client.close();
        } catch (IOException e) {
            // Already gone.
        }
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            // Nothing more to close.
        }
        workers.shutdown();
        for (Socket client : clients) {
            drop(client);
        }
    }
}
