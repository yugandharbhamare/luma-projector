package dev.luma.home;

import java.net.URI;

/** The real RelayLink with pretend answers, so the relay is tested against the code that runs on the projector. */
public final class FakeLuma {
    public static void main(String[] args) throws Exception {
        java.util.Set<String> keys = java.util.concurrent.ConcurrentHashMap.newKeySet();
        java.util.concurrent.atomic.AtomicInteger made = new java.util.concurrent.atomic.AtomicInteger();
        RelayLink link = new RelayLink(URI.create(args[0]), args[1], (method, path, key, body) -> {
            System.out.println(method + " " + path + " " + body);
            if (path.equals("/pair")) {
                if (!body.contains("\"123456\"")) {
                    return new RelayLink.Answer(403, "That code is not right.");
                }
                String made1 = "phone-key-" + made.incrementAndGet();
                keys.add(made1);
                return new RelayLink.Answer(200, "{\"key\":\"" + made1 + "\"}");
            }
            if (!keys.contains(key)) {
                return new RelayLink.Answer(401, "Not added");
            }
            if (path.equals("/state")) {
                StringBuilder apps = new StringBuilder();
                for (int i = 0; i < 60; i++) { // Long enough for a two-byte frame length.
                    apps.append(",{\"action\":\"open/app.").append(i).append("\",\"name\":\"App ").append(i).append("\"}");
                }
                return new RelayLink.Answer(200, "{\"watch\":true,\"power\":true,\"now\":{\"front\":\"com.sonyliv\",\"media\":\"playing\",\"volume\":40},"
                        + "\"all_apps\":[{\"action\":\"open/com.sonyliv\",\"name\":\"Sony LIV ₹\"}" + apps + "]}");
            }
            if (path.equals("/control/play")) {
                Thread.sleep(1500);
            }
            if (path.equals("/control/open")) {
                keys.clear(); // Stands in for removing the connection on the projector.
            }
            if (path.startsWith("/control/")) {
                if (path.equals("/control/capabilities")) {
                    return new RelayLink.Answer(404, "Luma does not know that command."); // As before 0.21.
                }
                String data = path.equals("/control/status") ? ",\"data\":{\"open_app\":\"Sony LIV ₹\",\"padding\":\"" + "x".repeat(3000) + "\"}" : "";
                return new RelayLink.Answer(200, "{\"ok\":true,\"status\":\"confirmed\",\"action\":\"x\",\"request_id\":\"12345678\",\"message\":\"Done "
                        + path + "\"" + data + "}");
            }
            return new RelayLink.Answer(200, "Done " + path);
        }, 1000);
        link.start();
        for (boolean was = false; ; Thread.sleep(20)) {
            if (link.connected() != was) {
                was = !was;
                System.out.println(was ? "CONNECTED" : "LOST");
            }
        }
    }
}
