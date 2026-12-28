package dev.luma.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The installed apps that Luma can open, and the owner's favourites. */
final class Apps {
    static final int MAX_FAVOURITES = 6;
    private static final int PICTURE_WIDTH = 256;
    private static final int PICTURE_HEIGHT = 144;
    /** First favourites, in order, for those that are installed. */
    private static final List<String> SUGGESTED = Arrays.asList(
            "com.google.android.youtube.tv", "com.amazon.amazonvideo.livingroom", "com.netflix.ninja",
            "in.startv.hotstar", "com.sonyliv", "com.google.android.youtube.tvmusic");

    /** Streaming apps that may not say in their manifest that they are for video. */
    private static final List<String> VIDEO = Arrays.asList(
            "com.google.android.youtube.tv", "com.google.android.youtube", "com.google.android.youtube.tvkids",
            "com.amazon.amazonvideo.livingroom", "com.netflix.ninja", "in.startv.hotstar", "com.sonyliv",
            "com.graymatrix.did", "com.disney.disneyplus", "com.apple.atve.androidtv.appletv", "com.mxtech.videoplayer.television");

    static final class App {
        final ComponentName component;
        final String name;
        /** Tile artwork, drawn once at tile size. A banner fills the tile, an icon sits in the middle. */
        Bitmap art;
        boolean banner;
        int tint;

        App(ComponentName component, String name) {
            this.component = component;
            this.name = name;
        }

        /** Streaming apps get a search box and video controls on the phone. */
        boolean video;

        String id() {
            return component.getPackageName();
        }
    }

    private Apps() { }

    /** Slow on the projector, so call it off the main thread. TV versions win over phone versions. */
    static List<App> load(Context context) {
        PackageManager packages = context.getPackageManager();
        ComponentName home = HomeAccess.stockHome(context);
        Map<String, App> found = new LinkedHashMap<>();
        for (String category : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo info : packages.queryIntentActivities(main, 0)) {
                ActivityInfo activity = info.activityInfo;
                boolean hidden = activity.packageName.equals(context.getPackageName())
                        || home != null && activity.packageName.equals(home.getPackageName());
                if (!hidden && !found.containsKey(activity.packageName)) {
                    App app = new App(new ComponentName(activity.packageName, activity.name),
                            String.valueOf(info.loadLabel(packages)));
                    app.video = VIDEO.contains(app.id())
                            || activity.applicationInfo.category == ApplicationInfo.CATEGORY_VIDEO;
                    found.put(activity.packageName, app);
                }
            }
        }
        List<App> apps = new ArrayList<>(found.values());
        Collections.sort(apps, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return apps;
    }

    static void loadArt(Context context, App app, int width, int height) {
        PackageManager packages = context.getPackageManager();
        try {
            Drawable banner = packages.getActivityBanner(app.component);
            if (banner == null) {
                banner = packages.getApplicationBanner(app.id());
            }
            app.banner = banner != null;
            app.art = app.banner ? draw(banner, width, height)
                    : draw(packages.getActivityIcon(app.component), height * 5 / 9, height * 5 / 9);
            app.tint = tint(app.art);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            app.art = null; // The tile shows the app's name instead.
        }
    }

    /** One picture of an app for the phone page, as a JPEG. */
    static byte[] picture(Context context, App app) {
        App copy = new App(app.component, app.name);
        loadArt(context, copy, PICTURE_WIDTH, PICTURE_HEIGHT);
        Bitmap picture = Bitmap.createBitmap(PICTURE_WIDTH, PICTURE_HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        canvas.drawColor(copy.tint);
        if (copy.art != null) {
            canvas.drawBitmap(copy.art, (PICTURE_WIDTH - copy.art.getWidth()) / 2f,
                    (PICTURE_HEIGHT - copy.art.getHeight()) / 2f, null);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        picture.compress(Bitmap.CompressFormat.JPEG, 85, out);
        return out.toByteArray();
    }

    private static Bitmap draw(Drawable drawable, int width, int height) {
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, width, height);
        drawable.draw(new Canvas(image));
        return image;
    }

    /** A dark shade of the artwork's average colour, for the tile behind an icon. */
    private static int tint(Bitmap art) {
        long red = 0, green = 0, blue = 0, count = 1;
        for (int y = 0; y < art.getHeight(); y += 4) {
            for (int x = 0; x < art.getWidth(); x += 4) {
                int colour = art.getPixel(x, y);
                if (colour >>> 24 > 128) {
                    red += colour >> 16 & 255;
                    green += colour >> 8 & 255;
                    blue += colour & 255;
                    count++;
                }
            }
        }
        return 0xFF000000 | (int) (24 + red / count * 0.3) << 16 | (int) (28 + green / count * 0.3) << 8
                | (int) (44 + blue / count * 0.3);
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("luma", Context.MODE_PRIVATE);
    }

    /** Favourites that are installed. An app that is missing for now keeps its saved place. */
    static List<App> favourites(Context context, List<App> all) {
        List<App> result = new ArrayList<>();
        for (String id : favouriteIds(context, all)) {
            for (App app : all) {
                if (app.id().equals(id)) {
                    result.add(app);
                }
            }
        }
        return result;
    }

    static List<String> favouriteIds(Context context, List<App> all) {
        String saved = prefs(context).getString("favourites", null);
        if (saved != null) {
            return new ArrayList<>(saved.isEmpty() ? Collections.emptyList() : Arrays.asList(saved.split(",")));
        }
        List<String> first = new ArrayList<>();
        for (String id : SUGGESTED) {
            for (App app : all) {
                if (app.id().equals(id)) {
                    first.add(id);
                }
            }
        }
        return first;
    }

    static void saveFavourites(Context context, List<App> favourites) {
        List<String> ids = new ArrayList<>();
        for (App app : favourites) {
            ids.add(app.id());
        }
        prefs(context).edit().putString("favourites", String.join(",", ids)).apply();
    }
}
