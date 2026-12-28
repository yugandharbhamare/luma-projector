package dev.luma.home;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the one thing a sentence asks for. It uses plain rules, no AI and no internet. */
final class Phrase {
    static final int MAX_LENGTH = 100;
    private static final String WHICH =
            "?Which part? Say a number from 1 to 8, the final episode, or the complete journey.";
    /** Includes what dictation tends to write after "part" for 1, 2, 4 and 8. */
    private static final List<List<String>> NUMBERS = Arrays.asList(
            Arrays.asList("1", "one", "won"), Arrays.asList("2", "two", "to", "too"), Arrays.asList("3", "three"),
            Arrays.asList("4", "four", "for"), Arrays.asList("5", "five"), Arrays.asList("6", "six"),
            Arrays.asList("7", "seven"), Arrays.asList("8", "eight", "ate"), Arrays.asList("9", "nine"));
    private static final Pattern PART = Pattern.compile("\\b(?:part|episode) (?:number )?(\\w+)");
    /** Words around the owner's own videos. A sentence with any other word is a search. */
    private static final Set<String> OWN = new HashSet<>(Arrays.asList("my", "our", "the", "of", "to", "video", "sample",
            "film", "films", "part", "episode", "number", "final", "last", "complete", "full",
            "whole", "journey"));
    private static final Pattern POLITE = Pattern.compile("^(?:(?:please|can you|could you|hey|luma) )+| please$");
    private static final Pattern PLAY =
            Pattern.compile("^(?:play|search youtube for|search for|search|find|look for|show me|show|watch)(?: (.*))?$");
    /** "Arijit Singh ke gaane chalao", in either script. */
    private static final Pattern PLAY_HINDI = Pattern.compile("^(.*) (?:chalao|bajao|lagao|dikhao|चलाओ|बजाओ|लगाओ|दिखाओ)$");
    private static final Pattern ON_APP = Pattern.compile("^(.*) (?:on|in) (.+)$");

    private Phrase() { }

    /** Returns an action for Remote, or something to tell the owner that starts with "?". */
    static String action(String words, List<Apps.App> apps) {
        String text = words.toLowerCase(Locale.ROOT).replaceAll("['’]", "")
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
        text = POLITE.matcher(text).replaceAll("").trim();
        if (text.isEmpty()) {
            return "?I didn't hear anything.";
        }
        if (text.matches("(?:turn|switch|shut|power)(?: it| the projector| projector)? (?:off|down)(?: the)?(?: projector)?")) {
            return "power-menu";
        }
        if (text.matches("(?:turn|switch|power)(?: it| the projector| projector)? on(?: the)?(?: projector)?")) {
            return "?Only the projector's own remote can turn it on.";
        }
        Matcher play = PLAY.matcher(text);
        Matcher hindi = PLAY_HINDI.matcher(text);
        String wanted = hindi.matches() ? hindi.group(1) : play.matches() ? play.group(1) : null;
        String subject = wanted == null ? text : wanted;

        Matcher on = ON_APP.matcher(subject);
        if (on.matches()) {
            if (on.group(2).matches("you ?tube(?: please)?")) {
                subject = on.group(1);
                wanted = subject;
            } else if (wanted != null && app(on.group(2), apps) != null) {
                return "?I can only search YouTube. Say open and the app's name for the others.";
            }
        }
        String own = ownVideo(subject);
        if (own != null) {
            return own;
        }
        if (wanted != null && !wanted.matches("it|again|video|the video|on")) {
            String shown = play.matches() && text.startsWith("show") ? app(wanted, apps) : null;
            return shown != null ? shown : "search/" + wanted;
        }
        if (has(text, "volume up", "louder", "turn it up", "increase volume", "increase the volume")) {
            return "volume-up";
        }
        if (has(text, "volume down", "quieter", "turn it down", "decrease volume", "decrease the volume", "lower the volume")) {
            return "volume-down";
        }
        if (has(text, "mute", "unmute")) {
            return "mute";
        }
        if (has(text, "next wallpaper", "change wallpaper", "change the wallpaper", "new wallpaper", "next photo", "next place")) {
            return "photo-next";
        }
        if (has(text, "hdmi")) {
            return "stock-home";
        }
        if (has(text, "pause", "stop")) {
            return "pause";
        }
        if (wanted != null || has(text, "play", "resume", "continue", "carry on")) {
            return "resume";
        }
        if (has(text, "projector settings", "open settings", "settings")) {
            return "settings";
        }
        String app = app(text, apps);
        if (app != null) {
            return app;
        }
        if (has(text, "home", "luma")) {
            return "home";
        }
        return "?Say play and what you want to watch, pause, resume, go home, or open and an app's name.";
    }

    /** One of the owner's saved videos, or null when the sentence is about something else. */
    private static String ownVideo(String text) {
        String number = null;
        Matcher part = PART.matcher(text);
        if (part.find()) {
            for (int i = 0; i < NUMBERS.size(); i++) {
                if (NUMBERS.get(i).contains(part.group(1))) {
                    number = i == 8 ? "play/sample-final" : "play/sample-part-" + (i + 1);
                }
            }
            if (number != null || part.group(1).matches("\\d+")) {
                text = text.replaceFirst("\\b" + part.group(1) + "\\b(?!.*\\b(?:part|episode)\\b)", "").trim();
            }
        }
        for (String word : text.split(" +")) {
            if (!OWN.contains(word)) {
                return null;
            }
        }
        if (number != null) {
            return number;
        }
        if (has(text, "final", "last")) {
            return "play/sample-final";
        }
        if (has(text, "complete", "full", "whole")) {
            return "play/sample-complete";
        }
        return has(text, "sample", "film", "films", "part", "episode") ? WHICH : null;
    }

    private static boolean has(String text, String... phrases) {
        for (String phrase : phrases) {
            if ((" " + text + " ").contains(" " + phrase + " ")) {
                return true;
            }
        }
        return false;
    }

    /** Matches "prime", "prime video" or "hot star" with the names on Luma Home. */
    private static String app(String text, List<Apps.App> apps) {
        String wanted = text.replaceAll("\\b(open|start|launch|go to|show|the|app|on|projector)\\b", "").replace(" ", "");
        if (wanted.length() < 4) {
            return null;
        }
        String found = null;
        for (Apps.App app : apps) {
            String name = app.name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", "");
            if (name.contains(wanted)) {
                if (found != null) {
                    return "?More than one app matches. Say its full name.";
                }
                found = "open/" + app.id();
            }
        }
        return found;
    }
}
