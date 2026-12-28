package dev.luma.core;

import java.util.Set;

/** What the router may ask of the projector. Implementations report only what Android tells them. */
public interface Device {
    /** True when a Luma screen is visible, so Android will not block an activity launch. */
    boolean isForeground();

    /** Sends the open request. Returns false when no supported YouTube app is installed. */
    boolean openYouTube(String youtubeId);

    /** The observable media session, or null when there is none or access was not granted. */
    Media media();

    boolean mediaControl(String action, long positionMs);

    boolean canNavigate();

    boolean navigate(String action);

    final class Media {
        public final String state;
        public final String title;
        public final String mediaId;
        public final Set<String> actions;
        public final long positionMs;

        public Media(String state, String title, String mediaId, Set<String> actions, long positionMs) {
            this.state = state;
            this.title = title;
            this.mediaId = mediaId;
            this.actions = actions;
            this.positionMs = positionMs;
        }
    }
}
