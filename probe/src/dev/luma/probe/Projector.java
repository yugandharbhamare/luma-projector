package dev.luma.probe;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.luma.core.CommandRouter;
import dev.luma.core.Device;
import dev.luma.core.Video;

/** The real projector behind the shared command router. */
final class Projector implements Device {
    static final List<String> YOUTUBE_PACKAGES =
            Arrays.asList("com.google.android.youtube.tv", "com.google.android.youtube");
    static final String VIDEO_ID = "sample-part-6";

    private static Projector instance;

    private final Context context;
    private final Map<String, Video> videos;
    final CommandRouter router;
    volatile boolean foreground;

    private Projector(Context context) {
        this.context = context;
        try {
            videos = Video.parse(readAsset("videos.json"));
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("The bundled video list is unreadable", e);
        }
        String entered = prefs().getString("youtube_id", null);
        if (entered != null) {
            useYouTubeId(entered);
        }
        router = new CommandRouter(this, videos, System::currentTimeMillis);
    }

    static synchronized Projector get(Context context) {
        if (instance == null) {
            instance = new Projector(context.getApplicationContext());
        }
        return instance;
    }

    Video video() {
        return videos.get(VIDEO_ID);
    }

    /** The owner typed this ID on the projector, which counts as their verification for this test only. */
    void setYouTubeId(String id) {
        prefs().edit().putString("youtube_id", id).apply();
        useYouTubeId(id);
    }

    private void useYouTubeId(String id) {
        videos.put(VIDEO_ID, new Video(VIDEO_ID, videos.get(VIDEO_ID).title, id, true));
    }

    SharedPreferences prefs() {
        return context.getSharedPreferences("probe", Context.MODE_PRIVATE);
    }

    @Override
    public boolean isForeground() {
        return foreground;
    }

    @Override
    public boolean openYouTube(String youtubeId) {
        for (String app : YOUTUBE_PACKAGES) {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + youtubeId))
                    .setPackage(app)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(intent);
                Journal.add(context, "open_requested", "app", app, "foreground", foreground,
                        "media_access", MediaAccess.granted(context), "navigation_access", NavigationAccess.ready(),
                        "overlay_access", android.provider.Settings.canDrawOverlays(context));
                return true;
            } catch (ActivityNotFoundException e) {
                Journal.add(context, "open_not_handled", "app", app);
            }
        }
        return false;
    }

    private MediaController controller() {
        if (!MediaAccess.granted(context)) {
            return null;
        }
        MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
        List<MediaController> sessions;
        try {
            sessions = manager.getActiveSessions(new ComponentName(context, MediaAccess.class));
        } catch (SecurityException e) {
            Journal.add(context, "media_access_refused");
            return null;
        }
        for (MediaController session : sessions) {
            if (YOUTUBE_PACKAGES.contains(session.getPackageName())) {
                return session;
            }
        }
        return null;
    }

    @Override
    public Media media() {
        MediaController controller = controller();
        PlaybackState playback = controller == null ? null : controller.getPlaybackState();
        if (playback == null) {
            return null;
        }
        MediaMetadata metadata = controller.getMetadata();
        Set<String> actions = new HashSet<>();
        long offered = playback.getActions();
        if ((offered & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
            actions.add("pause");
        }
        if ((offered & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
            actions.add("resume");
        }
        if ((offered & PlaybackState.ACTION_SEEK_TO) != 0) {
            actions.add("seek");
        }
        return new Media(stateName(playback.getState()),
                metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                actions, playback.getPosition());
    }

    private static String stateName(int state) {
        switch (state) {
            case PlaybackState.STATE_PLAYING: return "playing";
            case PlaybackState.STATE_PAUSED: return "paused";
            case PlaybackState.STATE_BUFFERING: return "buffering";
            case PlaybackState.STATE_STOPPED: return "stopped";
            case PlaybackState.STATE_NONE: return "none";
            case PlaybackState.STATE_ERROR: return "error";
            default: return "other_" + state;
        }
    }

    @Override
    public boolean mediaControl(String action, long positionMs) {
        MediaController controller = controller();
        if (controller == null) {
            return false;
        }
        MediaController.TransportControls controls = controller.getTransportControls();
        switch (action) {
            case "pause": controls.pause(); break;
            case "resume": controls.play(); break;
            case "seek": controls.seekTo(positionMs); break;
            default: return false;
        }
        Journal.add(context, "media_control_sent", "action", action, "position_ms", positionMs);
        return true;
    }

    @Override
    public boolean canNavigate() {
        return NavigationAccess.ready();
    }

    @Override
    public boolean navigate(String action) {
        boolean accepted = NavigationAccess.send(action);
        Journal.add(context, "navigate", "action", action, "accepted_by_android", accepted);
        return accepted;
    }

    private String readAsset(String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
