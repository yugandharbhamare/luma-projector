package dev.luma.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class Video {
    private static final Pattern YOUTUBE_ID = Pattern.compile("[A-Za-z0-9_-]{11}");

    public final String id;
    public final String title;
    public final String youtubeId;
    public final boolean verified;

    public Video(String id, String title, String youtubeId, boolean verified) {
        this.id = id;
        this.title = title;
        this.youtubeId = youtubeId;
        this.verified = verified;
    }

    public boolean playable() {
        return verified && isYouTubeId(youtubeId);
    }

    public static boolean isYouTubeId(String value) {
        return value != null && YOUTUBE_ID.matcher(value).matches();
    }

    public static Map<String, Video> parse(String json) throws JSONException {
        Map<String, Video> videos = new LinkedHashMap<>();
        JSONArray list = new JSONArray(json);
        for (int i = 0; i < list.length(); i++) {
            JSONObject v = list.getJSONObject(i);
            String youtubeId = v.isNull("youtube_id") ? null : v.getString("youtube_id");
            videos.put(v.getString("id"),
                    new Video(v.getString("id"), v.getString("title"), youtubeId, v.getBoolean("verified")));
        }
        return videos;
    }
}
