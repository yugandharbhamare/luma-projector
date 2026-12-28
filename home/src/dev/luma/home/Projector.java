package dev.luma.home;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import dev.luma.core.CommandRouter;
import dev.luma.core.Device;
import dev.luma.core.Video;

/** The real projector behind the shared command router. */
final class Projector implements Device, Seeker.Source {
    static final List<String> YOUTUBE_PACKAGES =
            Arrays.asList("com.google.android.youtube.tv", "com.google.android.youtube");

    private static Projector instance;

    private final Context context;
    /** The videos phones may ask for, as listed in contract/videos.json. */
    final JSONArray videoList;
    private final CommandRouter router;
    volatile boolean foreground;

    private Projector(Context context) {
        this.context = context;
        try {
            String json = Assets.text(context, "videos.json");
            videoList = new JSONArray(json);
            router = new CommandRouter(this, Video.parse(json), System::currentTimeMillis);
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("The bundled video list is unreadable", e);
        }
    }

    static synchronized Projector get(Context context) {
        if (instance == null) {
            instance = new Projector(context.getApplicationContext());
        }
        return instance;
    }

    /** Runs one command now. It expires at once, so nothing is ever played later. */
    JSONObject run(String command, JSONObject args) throws JSONException {
        return router.handle(CommandRouter.Route.LOCAL, new JSONObject()
                .put("request_id", UUID.randomUUID().toString()).put("command", command).put("args", args)
                .put("expires_at", System.currentTimeMillis() + 5000).toString());
    }

    @Override
    public boolean isForeground() {
        return foreground;
    }

    @Override
    public boolean openYouTube(String youtubeId) {
        return open(Uri.parse("https://www.youtube.com/watch?v=" + youtubeId));
    }

    boolean searchYouTube(String query) {
        return open(new Uri.Builder().scheme("https").authority("www.youtube.com").path("results")
                .appendQueryParameter("search_query", query).build());
    }

    private boolean open(Uri address) {
        for (String app : YOUTUBE_PACKAGES) {
            Intent intent = new Intent(Intent.ACTION_VIEW, address)
                    .setPackage(app)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException e) {
                // Try the next YouTube app.
            }
        }
        return false;
    }

    /** Every app with media, the one Android would send a media key to first. */
    private List<MediaController> sessions() {
        if (!MediaAccess.granted(context)) {
            return Collections.emptyList();
        }
        MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
        try {
            return manager.getActiveSessions(new ComponentName(context, MediaAccess.class));
        } catch (SecurityException e) {
            return Collections.emptyList();
        }
    }

    boolean otherAppHasMedia() {
        List<MediaController> sessions = sessions();
        return !sessions.isEmpty() && !YOUTUBE_PACKAGES.contains(sessions.get(0).getPackageName());
    }

    /** "playing", "paused" or "" for one app. Only the state, never what is playing. */
    String stateOf(String app) {
        for (MediaController session : sessions()) {
            PlaybackState playback = session.getPlaybackState();
            if (session.getPackageName().equals(app) && playback != null) {
                String state = stateName(playback.getState());
                return state.equals("buffering") ? "playing" : state.equals("playing") || state.equals("paused") ? state : "";
            }
        }
        return "";
    }

    /** Moves from where the video is now. Android only stores where it was at the last change. */
    boolean skip(long byMs) {
        MediaController controller = controller();
        PlaybackState playback = controller == null ? null : controller.getPlaybackState();
        if (playback == null || (playback.getActions() & PlaybackState.ACTION_SEEK_TO) == 0) {
            return false;
        }
        controller.getTransportControls().seekTo(Math.max(0, positionNow(playback) + byMs));
        return true;
    }

    private static long positionNow(PlaybackState playback) {
        long now = playback.getPosition();
        if (playback.getState() == PlaybackState.STATE_PLAYING && playback.getLastPositionUpdateTime() > 0) {
            now += (long) ((SystemClock.elapsedRealtime() - playback.getLastPositionUpdateTime())
                    * playback.getPlaybackSpeed());
        }
        return now;
    }

    @Override
    public Seeker.Player player(String front) {
        Seeker.Player playing = null;
        for (MediaController session : sessions()) {
            PlaybackState playback = session.getPlaybackState();
            if (playback == null) {
                continue;
            }
            MediaMetadata about = session.getMetadata();
            long length = about == null ? 0 : about.getLong(MediaMetadata.METADATA_KEY_DURATION), now = positionNow(playback);
            Seeker.Player player = new Seeker.Player(session.getPackageName(), stateName(playback.getState()),
                    playback.getPosition() < 0 ? Seeker.UNKNOWN : length > 0 ? Math.min(now, length) : now,
                    length > 0 ? length : Seeker.UNKNOWN,
                    (playback.getActions() & PlaybackState.ACTION_SEEK_TO) != 0, playback.getLastPositionUpdateTime());
            if (player.app.equals(front) && player.open()) {
                return player;
            }
            playing = playing == null && player.state.equals("playing") ? player : playing;
        }
        return playing;
    }

    @Override
    public void seek(String app, long positionMs) {
        for (MediaController session : sessions()) {
            PlaybackState playback = session.getPlaybackState();
            if (session.getPackageName().equals(app) && playback != null && (playback.getActions() & PlaybackState.ACTION_SEEK_TO) != 0) {
                session.getTransportControls().seekTo(positionMs);
                return;
            }
        }
    }

    private MediaController controller() {
        MediaController first = null;
        for (MediaController session : sessions()) {
            if (YOUTUBE_PACKAGES.contains(session.getPackageName())) {
                PlaybackState playback = session.getPlaybackState();
                if (playback != null && playback.getState() == PlaybackState.STATE_PLAYING) {
                    return session;
                }
                first = first == null ? session : first;
            }
        }
        return first;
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
        return true;
    }

    @Override
    public boolean canNavigate() {
        return false; // Arrows go through Remote, and for assistants through Control first.
    }

    @Override
    public boolean navigate(String action) {
        return false;
    }
}
