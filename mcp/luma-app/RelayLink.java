package dev.luma.home;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Keeps one outgoing WebSocket to Luma's relay, so Claude and ChatGPT can reach the projector from anywhere.
 * Nothing on the internet can connect to the projector itself. Every command still needs a paired key, and only the
 * requests in {@link #allowed} get through.
 */
final class RelayLink extends Thread implements Closeable {
    /** Answers one request the way the phone page would be answered. Called on several threads. */
    interface Handler {
        Answer answer(String method, String path, String key, String body) throws Exception;
    }

    static final class Answer {
        final int status;
        final String body;

        Answer(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** One small message a minute keeps the router from forgetting the connection. */
    private static final int PING_MS = 60_000;
    private static final int CONNECT_MS = 15_000;
    private static final long FIRST_WAIT_MS = 2000;
    private static final long LONGEST_WAIT_MS = 5 * 60_000;
    private static final int MAX_MESSAGE = 16 * 1024;
    private static final int TEXT = 1, CLOSE = 8, PING = 9, PONG = 10;

    private final URI relay;
    private final String projectorKey;
    private final Handler handler;
    private final int pingMs;
    private final SecureRandom random = new SecureRandom();
    private final Object pause = new Object();
    private final ExecutorService workers;
    private boolean hurry;
    private volatile boolean closed;
    private volatile boolean connected;
    private volatile Socket socket;

    /** The projector's key is at least 32 random letters, digits, _ or -, made once and kept private. */
    RelayLink(URI relay, String projectorKey, Handler handler) {
        this(relay, projectorKey, handler, PING_MS);
    }

    RelayLink(URI relay, String projectorKey, Handler handler, int pingMs) {
        super("luma-relay");
        this.relay = relay;
        this.projectorKey = projectorKey;
        this.handler = handler;
        this.pingMs = pingMs;
        // Playing can wait 12 seconds for YouTube, and a pause must not queue behind it.
        ThreadPoolExecutor pool = new ThreadPoolExecutor(4, 4, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(8));
        pool.allowCoreThreadTimeOut(true);
        workers = pool;
    }

    boolean connected() {
        return connected;
    }

    /** Tries again at once. Call it when the network comes back. */
    void hurry() {
        synchronized (pause) {
            hurry = true;
            pause.notifyAll();
        }
    }

    @Override
    public void run() {
        long wait = FIRST_WAIT_MS;
        while (!closed) {
            long start = System.nanoTime();
            try {
                connectAndServe();
            } catch (IOException | RuntimeException e) {
                // Offline, or the relay restarted. Waiting and trying again covers both.
                if (!closed) {
                    android.util.Log.i("Luma", "No connection to the relay: " + e);
                }
            } finally {
                connected = false;
                drop(socket);
            }
            boolean lasted = System.nanoTime() - start > TimeUnit.MINUTES.toNanos(1);
            wait = lasted ? FIRST_WAIT_MS : Math.min(wait * 2, LONGEST_WAIT_MS);
            if (waited(wait)) {
                wait = FIRST_WAIT_MS;
            }
        }
    }

    /** Returns whether someone asked to hurry. */
    private boolean waited(long ms) {
        synchronized (pause) {
            try {
                if (!hurry && !closed) {
                    pause.wait(ms);
                }
            } catch (InterruptedException e) {
                closed = true;
            }
            boolean hurried = hurry;
            hurry = false;
            return hurried;
        }
    }

    private void connectAndServe() throws IOException {
        Socket link = open();
        InputStream in = new BufferedInputStream(link.getInputStream());
        greet(link, in);
        link.setSoTimeout(pingMs);
        connected = true;
        boolean asked = false;
        while (!closed) {
            int first;
            try {
                first = in.read();
            } catch (SocketTimeoutException e) {
                if (asked) {
                    throw new IOException("The relay stopped answering");
                }
                send(link, TEXT, "ping".getBytes(StandardCharsets.UTF_8));
                asked = true;
                continue;
            }
            asked = false;
            byte[] message = read(in, first);
            switch (first & 15) {
                case TEXT:
                    receive(link, new String(message, StandardCharsets.UTF_8));
                    break;
                case PING:
                    send(link, PONG, message);
                    break;
                case CLOSE:
                    return;
                default:
                    break;
            }
        }
    }

    private Socket open() throws IOException {
        boolean secure = relay.getScheme().equals("wss");
        int port = relay.getPort() > 0 ? relay.getPort() : secure ? 443 : 80;
        Socket plain = new Socket();
        socket = plain;
        if (closed) {
            throw new IOException("Closed");
        }
        plain.setTcpNoDelay(true);
        plain.setSoTimeout(CONNECT_MS);
        plain.connect(new InetSocketAddress(relay.getHost(), port), CONNECT_MS);
        if (!secure) {
            return plain;
        }
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(plain, relay.getHost(), port, true);
        // A plain SSLSocket checks the certificate but not whose it is, unless told to.
        SSLParameters parameters = tls.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(parameters);
        socket = tls;
        tls.startHandshake();
        return tls;
    }

    private void greet(Socket link, InputStream in) throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        String host = relay.getHost() + (relay.getPort() > 0 ? ":" + relay.getPort() : "");
        link.getOutputStream().write(("GET " + relay.getPath() + " HTTP/1.1\r\nHost: " + host
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " + key
                + "\r\nAuthorization: Bearer " + projectorKey + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        link.getOutputStream().flush();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (!head.toString("US-ASCII").endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0 || head.size() > 8192) {
                throw new EOFException();
            }
            head.write(b);
        }
        String[] lines = head.toString("US-ASCII").split("\r\n");
        boolean proved = false;
        for (String line : lines) {
            proved |= line.toLowerCase(java.util.Locale.ROOT).startsWith("sec-websocket-accept:")
                    && line.substring(line.indexOf(':') + 1).trim().equals(proof(key));
        }
        if (!lines[0].startsWith("HTTP/1.1 101") || !proved) {
            throw new IOException("The relay refused: " + lines[0]);
        }
    }

    private static String proof(String key) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads the rest of one frame. The relay's messages are short and never split. */
    private static byte[] read(InputStream in, int first) throws IOException {
        int second = first < 0 ? -1 : in.read();
        if (second < 0) {
            throw new EOFException();
        }
        if ((first & 0x80) == 0 || (second & 0x80) != 0) {
            throw new IOException("Unexpected frame");
        }
        long length = second;
        int extra = length == 126 ? 2 : length == 127 ? 8 : 0;
        if (extra > 0) {
            length = 0;
            for (byte b : exactly(in, extra)) {
                length = length << 8 | b & 255;
            }
        }
        if (length < 0 || length > MAX_MESSAGE) {
            throw new IOException("Message too long");
        }
        return exactly(in, (int) length);
    }

    private static byte[] exactly(InputStream in, int length) throws IOException {
        byte[] bytes = new byte[length];
        for (int read = 0; read < length; ) {
            int n = in.read(bytes, read, length - read);
            if (n < 0) {
                throw new EOFException();
            }
            read += n;
        }
        return bytes;
    }

    private void send(Socket link, int type, byte[] message) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(message.length + 14);
        frame.write(0x80 | type);
        int length = message.length;
        if (length < 126) {
            frame.write(0x80 | length);
        } else {
            boolean small = length < 65536;
            frame.write(0x80 | (small ? 126 : 127));
            for (int shift = small ? 8 : 56; shift >= 0; shift -= 8) {
                frame.write((int) ((long) length >>> shift));
            }
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        frame.write(mask);
        for (int i = 0; i < length; i++) {
            frame.write(message[i] ^ mask[i & 3]);
        }
        synchronized (link) {
            link.getOutputStream().write(frame.toByteArray());
            link.getOutputStream().flush();
        }
    }

    private void receive(Socket link, String message) {
        if (message.equals("pong")) {
            return;
        }
        try {
            JSONObject request = new JSONObject(message);
            workers.execute(() -> answer(link, request));
        } catch (JSONException | RejectedExecutionException e) {
            // Not a request, or far too many at once. The relay reports that no answer came.
        }
    }

    private void answer(Socket link, JSONObject request) {
        String method = request.optString("method"), path = request.optString("path");
        Answer answer;
        try {
            answer = allowed(method, path)
                    ? handler.answer(method, path, request.optString("key"), request.optString("body"))
                    : new Answer(404, "Luma does not allow that over the internet.");
        } catch (Exception e) {
            answer = new Answer(500, "Something went wrong in Luma.");
        }
        try {
            send(link, TEXT, new JSONObject().put("id", request.optString("id")).put("status", answer.status)
                    .put("body", answer.body).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            drop(link); // The main loop notices and connects again.
        }
    }

    /**
     * The exact list. Control asks for the owner's permission before arrows, typing, wallpapers and what the screen says.
     */
    static boolean allowed(String method, String path) {
        return method.equals("GET") ? path.equals("/state") : method.equals("POST") && (path.equals("/pair")
                || path.matches("/do/(?:watch|search|volume|pause|resume|skip-back|skip-forward|home|settings|stock-home|power-menu"
                + "|(?:play|open)/[A-Za-z0-9._/$-]{1,200})")
                || path.matches("/control/(?:status|capabilities|volume|sound|playback|player|seek|watch|play|search|open|power-menu"
                + "|keys|scroll|type|wallpaper|cast|screen|verify|go|stop)"));
    }

    private static void drop(Socket link) {
        try {
            if (link != null) {
                link.close();
            }
        } catch (IOException e) {
            // Already gone.
        }
    }

    @Override
    public void close() {
        closed = true;
        drop(socket);
        hurry();
        workers.shutdown();
    }
}
