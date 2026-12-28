import dev.luma.core.CommandRouter;
import dev.luma.core.Device;
import dev.luma.core.Video;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Runs contract/cases.json, plus the playback claims the status reply is allowed to make. */
public final class RouterTest {
    private static final long NOW = 1_800_000_000_000L;
    private static int failures;
    private static int checks;

    private static final class FakeDevice implements Device {
        boolean foreground = true, youtube = true, navigation;
        Media media;
        int launches;

        public boolean isForeground() { return foreground; }
        public boolean openYouTube(String id) { if (youtube) launches++; return youtube; }
        public Media media() { return media; }
        public boolean mediaControl(String action, long positionMs) { return media != null; }
        public boolean canNavigate() { return navigation; }
        public boolean navigate(String action) { return navigation; }
    }

    public static void main(String[] argv) throws Exception {
        Path contract = Path.of(argv[0]);
        String videosJson = Files.readString(contract.resolve("test-videos.json"));
        JSONArray cases = new JSONObject(Files.readString(contract.resolve("cases.json"))).getJSONArray("cases");
        for (int i = 0; i < cases.length(); i++) {
            JSONObject c = cases.getJSONObject(i);
            FakeDevice device = device(c.optJSONObject("device"));
            CommandRouter router = new CommandRouter(device, Video.parse(videosJson), () -> NOW);
            JSONObject request = c.getJSONObject("request");
            if (c.has("ttl_ms")) {
                request.put("expires_at", NOW + c.getLong("ttl_ms"));
            }
            CommandRouter.Route route = c.getString("route").equals("local")
                    ? CommandRouter.Route.LOCAL : CommandRouter.Route.ASSISTANT;
            JSONObject reply = null;
            for (int n = 0; n < c.optInt("repeat", 1); n++) {
                reply = router.handle(route, request.toString());
            }
            JSONObject expect = c.getJSONObject("expect");
            check(c.getString("name") + " state", expect.getString("state"), reply.getString("state"));
            check(c.getString("name") + " reason", expect.opt("reason"), reply.opt("reason"));
            if (c.has("expect_launches")) {
                check(c.getString("name") + " launches", c.getInt("expect_launches"), device.launches);
            }
        }
        playbackClaims(videosJson);
        Map<String, Video> shipped = Video.parse(Files.readString(contract.resolve("videos.json")));
        check("shipped list has Part 6", true, shipped.containsKey("sample-part-6"));
        check("not JSON", "invalid_request", new CommandRouter(new FakeDevice(), shipped, () -> NOW)
                .handle(CommandRouter.Route.LOCAL, "nope").getString("reason"));
        System.out.println(checks + " checks, " + failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void playbackClaims(String videosJson) throws Exception {
        FakeDevice device = new FakeDevice();
        CommandRouter router = new CommandRouter(device, Video.parse(videosJson), () -> NOW);
        device.media = new Device.Media("playing", "Example Video", null, Set.of("pause"), 0);
        check("nothing requested, nothing confirmed", "unknown", playback(router).getString("state"));
        router.handle(CommandRouter.Route.LOCAL, new JSONObject().put("request_id", "play-0001").put("command", "play_video")
                .put("args", new JSONObject().put("saved_id", "verified-example")).put("expires_at", NOW + 1000).toString());
        check("matching title plays", "playing", playback(router).getString("state"));
        check("title basis is disclosed", "title", playback(router).getString("identity_basis"));
        device.media = new Device.Media("playing", "Someone else's video", null, Set.of("pause"), 0);
        check("other video is not confirmed", "unknown", playback(router).getString("state"));
        check("other title stays private", false, playback(router).toString().contains("Someone"));
        device.media = new Device.Media("paused", "Example Video", "AAAAAAAAAAA", Set.of("resume"), 0);
        check("paused is not playing", "unknown", playback(router).getString("state"));
        check("ID basis wins", "media_id", playback(router).getString("identity_basis"));
        device.media = null;
        check("no session", "unknown", playback(router).getString("state"));
    }

    private static JSONObject playback(CommandRouter router) throws Exception {
        return router.handle(CommandRouter.Route.LOCAL,
                "{\"request_id\":\"status-01\",\"command\":\"get_status\",\"args\":{}}").getJSONObject("playback");
    }

    private static FakeDevice device(JSONObject spec) throws Exception {
        FakeDevice device = new FakeDevice();
        if (spec == null) {
            return device;
        }
        device.foreground = spec.optBoolean("foreground", true);
        device.youtube = spec.optBoolean("youtube", true);
        device.navigation = spec.optBoolean("navigation", false);
        JSONObject media = spec.optJSONObject("media");
        if (media != null) {
            Set<String> actions = new HashSet<>();
            for (int i = 0; i < media.getJSONArray("actions").length(); i++) {
                actions.add(media.getJSONArray("actions").getString(i));
            }
            device.media = new Device.Media(media.getString("state"),
                    media.has("title") ? media.getString("title") : null, null, actions, 0);
        }
        return device;
    }

    private static void check(String name, Object want, Object got) {
        checks++;
        if (want == null ? got != null : !want.equals(got)) {
            failures++;
            System.out.println("FAIL " + name + ": wanted " + want + ", got " + got);
        }
    }
}
