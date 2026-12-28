package dev.luma.probe;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import dev.luma.core.CommandRouter;

/**
 * Cleartext, test-only HTTP on the home network. The code protects one disposable probe and is deleted
 * with it, so it must never be reused by the real remote.
 */
final class TestServer extends Thread implements Closeable {
    static final int PORT = 8765;
    private static final int MAX_BODY = 8192;
    private static final int MAX_HEADERS = 8192;
    private static final int REQUEST_TIMEOUT_MS = 3000;
    private static final int IDLE_TIMEOUT_MS = 60_000;
    private static final int STREAM_GAP_MS = 100;
    private static final int STREAM_LIMIT_MS = 10 * 60_000;
    /** Phones open a few connections each, and an open one must not block the others. */
    private static final int MAX_CLIENTS = 12;

    private final Context context;
    private final ServerSocket socket;
    private final byte[] authorization;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers =
            new ThreadPoolExecutor(0, MAX_CLIENTS, 10, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final Handler main = new Handler(Looper.getMainLooper());

    TestServer(Context context) throws IOException {
        super("luma-test-server");
        this.context = context;
        this.authorization = ("Bearer " + code(context)).getBytes(StandardCharsets.UTF_8);
        this.socket = new ServerSocket(PORT);
    }

    static synchronized String code(Context context) {
        String code = Projector.get(context).prefs().getString("code", null);
        if (code == null) {
            String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
            SecureRandom random = new SecureRandom();
            StringBuilder made = new StringBuilder();
            for (int i = 0; i < 12; i++) {
                made.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            code = made.toString();
            Projector.get(context).prefs().edit().putString("code", code).apply();
        }
        return code;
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
            if (!from.isSiteLocalAddress() && !from.isLoopbackAddress() && !from.isLinkLocalAddress()) {
                return;
            }
            client.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(client.getInputStream());
            client.setSoTimeout(REQUEST_TIMEOUT_MS);
            while (answer(client, in)) {
                client.setSoTimeout(IDLE_TIMEOUT_MS);
            }
        } catch (IOException e) {
            // The client left or went quiet.
        } finally {
            drop(client);
        }
    }

    private void drop(Socket client) {
        clients.remove(client);
        try {
            client.close();
        } catch (IOException e) {
            // Already gone.
        }
    }

    /** Answers one request. Returns whether the connection stays open for another. */
    private boolean answer(Socket client, InputStream in) throws IOException {
        String[] request = readLine(in).split(" ");
        client.setSoTimeout(REQUEST_TIMEOUT_MS);
        Map<String, String> headers = new HashMap<>();
        int size = 0;
        for (String line; !(line = readLine(in)).isEmpty(); ) {
            size += line.length();
            int colon = line.indexOf(':');
            if (colon < 1 || size > MAX_HEADERS) {
                return send(client, 400, "{}");
            }
            headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
        }
        boolean keep = !headers.getOrDefault("connection", "").equalsIgnoreCase("close");
        // The speed test needs no code, because it reveals nothing and changes nothing.
        switch (request.length == 3 ? request[0] + " " + request[1] : "") {
            case "GET /":
                return send(client, 200, "text/html", speedPage(), keep);
            case "GET /ping-keep":
                return send(client, 200, "application/json", ping(), keep);
            case "GET /stream":
                stream(client);
                return false;
            case "GET /ping-close":
                return send(client, 200, "application/json", ping(), false);
            default:
        }
        byte[] given = headers.getOrDefault("authorization", "").getBytes(StandardCharsets.UTF_8);
        // Browsers add Origin to cross-site requests, and nothing in Stage 0 is a web page.
        if (request.length != 3 || headers.containsKey("origin") || !MessageDigest.isEqual(given, authorization)) {
            return send(client, 403, "{\"state\":\"failed\",\"reason\":\"not_paired\"}");
        }
        switch (request[0] + " " + request[1]) {
            case "POST /command":
                String body = readBody(in, headers.get("content-length"));
                return body == null
                        ? send(client, 400, "{\"state\":\"failed\",\"reason\":\"invalid_request\"}")
                        : send(client, 200, command(body));
            case "GET /report":
                return send(client, 200, DeviceReport.create(context).toString());
            case "GET /journal":
                return send(client, 200, new String(Journal.all(context), StandardCharsets.UTF_8));
            default:
                return send(client, 404, "{}");
        }
    }

    /**
     * Sends one byte ten times a second until the phone leaves. Tests whether the projector's own traffic
     * keeps its Wi-Fi awake, because requests from outside did not.
     */
    private void stream(Socket client) throws IOException {
        OutputStream out = client.getOutputStream();
        out.write(("HTTP/1.1 200 Status\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        long end = SystemClock.elapsedRealtime() + STREAM_LIMIT_MS;
        while (SystemClock.elapsedRealtime() < end) {
            out.write('.');
            SystemClock.sleep(STREAM_GAP_MS);
        }
    }

    private String ping() {
        return "{\"fast_wifi\":" + ReceiverService.fastWifi + ",\"wifi\":" + DeviceReport.wifi(context) + "}";
    }

    private String speedPage() throws IOException {
        try (InputStream in = context.getAssets().open("speed.html")) {
            ByteArrayOutputStream page = new ByteArrayOutputStream();
            byte[] part = new byte[4096];
            for (int n; (n = in.read(part)) > 0; ) {
                page.write(part, 0, n);
            }
            return new String(page.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private String command(String body) {
        FutureTask<JSONObject> task =
                new FutureTask<>(() -> Projector.get(context).router.handle(CommandRouter.Route.LOCAL, body));
        main.post(task);
        try {
            JSONObject reply = task.get(5, TimeUnit.SECONDS);
            Journal.add(context, "command_reply", "request_id", reply.opt("request_id"),
                    "state", reply.opt("state"), "reason", reply.opt("reason"));
            return reply.toString();
        } catch (ExecutionException e) {
            Journal.add(context, "command_crashed", "error", String.valueOf(e.getCause()));
        } catch (TimeoutException e) {
            task.cancel(false);
            Journal.add(context, "command_timed_out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "{\"state\":\"unknown\",\"reason\":\"internal_error\"}";
    }

    private static String readBody(InputStream in, String length) throws IOException {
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

    private static boolean send(Socket client, int status, String body) throws IOException {
        return send(client, status, "application/json", body, false);
    }

    /** Sends headers and body in one write, so the body never waits for the client to confirm the headers. */
    private static boolean send(Socket client, int status, String type, String body, boolean keep) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        reply.write(("HTTP/1.1 " + status + " Status\r\nContent-Type: " + type + "; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\nConnection: " + (keep ? "keep-alive" : "close")
                + "\r\nContent-Length: " + bytes.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        reply.write(bytes);
        OutputStream out = client.getOutputStream();
        out.write(reply.toByteArray());
        out.flush();
        return keep;
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            Journal.add(context, "receiver_close_failed");
        }
        workers.shutdown();
        for (Socket client : clients) {
            drop(client);
        }
    }
}
