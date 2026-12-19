package com.skydive.mini;

import android.net.Uri;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Free on-device command router. Simple commands (open app, timer, alarm, flashlight, ...)
 * run here with no API key and no network. This is the local alternative to Jev-style
 * "which action does the user want?" routing.
 */
public class LocalCommands {

    private static final Pattern OPEN = Pattern.compile("^(?:open|launch|start)\\s+(?:the\\s+)?(?:app\\s+)?(.+)$");
    private static final Pattern YOUTUBE_SEARCH = Pattern.compile("^(?:(?:search|find|look\\s+up)\\s+(?:for\\s+)?(.+?)\\s+(?:on|in)\\s+youtube|search\\s+youtube\\s+(?:for\\s+)?(.+)|(?:open\\s+|launch\\s+)?youtube(?:\\s+app)?\\s+(?:and\\s+)?(?:search|find|look\\s+up|play)\\s+(?:for\\s+)?(.+?)(?:\\s+(?:on|in)\\s+youtube)?|play\\s+(.+?)\\s+(?:on|in)\\s+youtube)$");
    private static final Pattern SEARCH = Pattern.compile("^(?:search\\s+(?:the\\s+web|online)\\s+for|search\\s+for|search|google|look\\s+up)\\s+(.+)$");
    private static final Pattern SETTINGS_PAGE = Pattern.compile("^open\\s+(?:the\\s+)?(?:(wi-?fi|bluetooth|display|sound|battery|location|accessibility)\\s+)?settings(?:\\s+page)?$");
    private static final Pattern TIMER_A = Pattern.compile("^(?:set|start)\\s+(?:a\\s+|an\\s+|the\\s+)?(?:timer|countdown)\\s*(?:for\\s+)?(.+)$");
    private static final Pattern TIMER_B = Pattern.compile("^(?:set|start)\\s+(?:a\\s+|an\\s+)?(.+?)\\s+(?:timer|countdown)$");
    private static final Pattern TIMER_C = Pattern.compile("^(.+?)\\s+(?:timer|countdown)$");
    private static final Pattern ALARM = Pattern.compile("^(?:set|start|create)\\s+(?:an?\\s+)?alarm\\s*(?:for\\s+|at\\s+)?(.+)$");
    private static final Pattern WAKEUP = Pattern.compile("^wake\\s+me\\s+up\\s+(?:at\\s+)?(.+)$");
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)(?![a-z])");
    private static final Pattern TIME = Pattern.compile("(\\d{1,2})(?:[:.](\\d{2})|\\s+(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?");
    private static final Pattern VOLUME_ADJ = Pattern.compile("^(?:turn\\s+)?(?:the\\s+)?(?:volume|sound)\\s+(up|down|louder|quieter|lower)$");
    private static final Pattern VOLUME_SET = Pattern.compile("^(?:set\\s+)?(?:the\\s+)?(?:volume|sound)\\s+(?:to\\s+)?(\\d{1,3})\\s*%?$");
    private static final Pattern TAP = Pattern.compile("^(?:tap|click|press)\\s+(.+)$");
    private static final Pattern CALL = Pattern.compile("^(?:call|dial|phone)\\s+(.+)$");
    private static final Pattern SMS = Pattern.compile("^(?:text|message|sms)\\s+([+\\d][\\d\\s\\-]{2,})\\s+(?:saying|that|with message|message)\\s+(.+)$");
    private static final Pattern SMS_SHORT = Pattern.compile("^(?:text|message|sms)\\s+([+\\d][\\d\\s\\-]{2,})\\s+(.+)$");
    private static final Pattern WA_MSG_ON = Pattern.compile("^(?:message|text)\\s+(.+?)\\s+(?:on|in|via)\\s+(?:whatsapp|wa)\\b(?:\\s+(?:saying|that\\s+says|with(?:\\s+the)?\\s+message|message))?\\s+(.+)$");
    private static final Pattern WA_SEND_TO = Pattern.compile("^send\\s+(.+?)\\s+to\\s+(.+?)\\s+(?:on|in|via)\\s+(?:whatsapp|wa)\\b$");
    private static final Pattern WA_SHORT = Pattern.compile("^(?:whatsapp|wa)\\s+(.+?)\\s+(.+)$");
    private static final Pattern MAPS_NAV = Pattern.compile("^(?:navigate|drive|take\\s+me|take\\s+us|head|walk)\\s+to\\s+(.+)$");
    private static final Pattern MAPS_DIRECTIONS = Pattern.compile("^(?:directions|route|way)\\s+to\\s+(.+)$");
    private static final Pattern MAPS_ON = Pattern.compile("^(?:show|find|search(?:\\s+for)?|open)\\s+(.+?)\\s+(?:on|in)\\s+(?:google\\s+)?maps$");
    private static final Pattern MAPS_NEARBY = Pattern.compile("^(?:find|search(?:\\s+for)?|show(?:\\s+me)?|where\\s+is|locate|get)\\s+(?:the\\s+)?(?:nearest|closest|nearby)\\s+(.+)$");
    private static final Pattern MAPS_NEARME = Pattern.compile("^(?:find|search(?:\\s+for)?|show(?:\\s+me)?|locate|get)\\s+(.+?)\\s+(?:near\\s+me|nearby|around\\s+me|close\\s+by)$");
    private static final Pattern MAPS_NEARME2 = Pattern.compile("^(?:find|search(?:\\s+for)?|show(?:\\s+me)?|locate|get)\\s+(.+?)\\s+near\\s+(.+)$");

    // Any app search: "in Amazon tap on Search and type iPhone 16", "open Flipkart and search shoes".
    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern APP_TAP_TYPE_A = Pattern.compile(
            "^(?:in|on)\\s+(?:the\\s+)?(.+?)[,\\s]+(?:tap|click|press)\\s+(?:on\\s+)?(?:the\\s+)?(.+?)(?:\\s+and\\s+|\\s*,\\s*(?:and\\s+)?|\\s+then\\s+)(?:type|enter|write|fill(?:\\s+in)?)\\s+(.+)$", CI);
    private static final Pattern APP_TAP_TYPE_B = Pattern.compile(
            "^(?:open|launch|start)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?[,\\s]+(?:and\\s+)?(?:tap|click|press)\\s+(?:on\\s+)?(?:the\\s+)?(.+?)(?:\\s+and\\s+|\\s*,\\s*(?:and\\s+)?|\\s+then\\s+)(?:type|enter|write|fill(?:\\s+in)?)\\s+(.+)$", CI);
    private static final Pattern APP_SEARCH_A = Pattern.compile(
            "^(?:in|on)\\s+(?:the\\s+)?(.+?)[,\\s]+(?:search|find|look\\s+up)\\s+(?:for\\s+)?(.+)$", CI);
    private static final Pattern APP_SEARCH_B = Pattern.compile(
            "^(?:open|launch|start)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?[,\\s]+(?:and\\s+)?(?:search|find|look\\s+up)\\s+(?:for\\s+)?(.+)$", CI);
    private static final Pattern APP_SEARCH_C = Pattern.compile(
            "^(?:search|find|look\\s+up)\\s+(?:for\\s+)?(.+?)\\s+(?:on|in)\\s+(.+)$", CI);
    private static final Set<String> KNOWN_APPS = new HashSet<>(Arrays.asList(
            "amazon", "flipkart", "myntra", "meesho", "ajio", "snapdeal", "nykaa", "swiggy", "zomato",
            "blinkit", "zepto", "bigbasket", "jiomart", "dmart", "croma", "reliance digital", "vijay sales",
            "play store", "google play", "youtube", "spotify", "instagram", "facebook", "whatsapp",
            "telegram", "gmail", "maps", "google maps", "settings", "clock", "contacts", "phone",
            "messages", "chrome", "browser", "camera", "gallery", "photos", "linkedin", "x", "twitter",
            "reddit", "netflix", "hotstar", "prime video", "paytm", "phonepe", "google pay"));

    private static JSONObject args(Object... kv) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i + 1 < kv.length; i += 2) {
                o.put((String) kv[i], kv[i + 1]);
            }
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /**
     * Fixes common speech-to-text slips (for example "whats app", "you tube") and accepts a few
     * Hindi-English spoken commands written in Latin letters (for example "whatsapp kholo").
     * Only local command matching uses this text; the AI still gets the original words.
     */
    static String normalizeSpeech(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        t = t.replaceAll("^(?:please|plz)\\s+", "").replaceAll("\\s+(?:please|plz)$", "").trim();
        t = t.replaceAll("\\bwhat'?s\\s*app\\b|\\bwhats\\s+app\\b|\\bwats?app\\b|\\bwhatsap\\b|\\bwhat\\s*sap\\b", "whatsapp");
        t = t.replaceAll("\\byou\\s*tube\\b|\\byou\\s+two\\b|\\byu\\s*tube\\b", "youtube");
        t = t.replaceAll("\\binsta\\s*gram\\b", "instagram");
        t = t.replaceAll("\\bgoogle\\s+map\\b", "google maps");
        // Hindi-English commands in Latin letters.
        t = t.replaceAll("^(?:youtube|yt)\\s+(?:par|pe|mein)\\s+(.+?)\\s+(?:chalao|chala\\s+do|play\\s+karo|bajao|baja\\s+do|dikhao)$", "search youtube for $1");
        t = t.replaceAll("^(?:youtube|yt)\\s+(?:search\\s+karo|dhundho|dhundo)\\s+(.+)$", "search youtube for $1");
        t = t.replaceAll("^(.+?)\\s+(?:kholo|khol\\s+do|kholiye|open\\s+karo|open\\s+kar\\s+do|chalu\\s+karo)$", "open $1");
        t = t.replaceAll("^(?:flashlight|torch)\\s+(on|off)\\s+(?:karo|kar\\s+do)$", "turn $1 flashlight");
        t = t.replaceAll("^(?:volume|aawaz|awaaz|sound)\\s+(?:badhao|badha\\s+do|up\\s+karo|tez\\s+karo)$", "turn volume up");
        t = t.replaceAll("^(?:volume|aawaz|awaaz|sound)\\s+(?:kam\\s+karo|ghata\\s+do|down\\s+karo|kam\\s+kar\\s+do)$", "turn volume down");
        t = t.replaceAll("^(?:search|dhundho|dhundo|khojo)\\s+(?:karo\\s+)?(.+)$", "search $1");
        t = t.replaceAll("^(.+?)\\s+(?:search\\s+karo|dhundho|dhundo)$", "search $1");
        return t.replaceAll("\\s+", " ").trim();
    }

    /**
     * Returns {app, field, words} for commands like "In Amazon tap on Search and type iPhone 16",
     * "Open Flipkart and search shoes" or "search shoes on Myntra". Works for any app name.
     * The words keep their case. Returns null when the text is not an app search command.
     */
    public static String[] parseAppSearch(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        t = t.replaceAll("(?i)^(?:(?:hey|hi|hello|ok|okay|yo)[,\\s]+)?(?:sky\\s*pal|sky\\s*pall|sky\\s*paul|skypal|skydive|sky\\s*dive|dive|assistant)\\b[,\\s.:!-]*", "");
        t = t.replaceAll("(?i)^(?:please|plz)\\s+", "").replaceAll("(?i)\\s+(?:please|plz)$", "").trim();
        t = t.replaceAll("[?!.]+$", "").replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) {
            return null;
        }
        Matcher m = APP_TAP_TYPE_A.matcher(t);
        if (m.matches()) {
            return cleanAppSearch(m.group(1), m.group(2), m.group(3));
        }
        m = APP_TAP_TYPE_B.matcher(t);
        if (m.matches()) {
            return cleanAppSearch(m.group(1), m.group(2), m.group(3));
        }
        m = APP_SEARCH_A.matcher(t);
        if (m.matches()) {
            return cleanAppSearch(m.group(1), "search", m.group(2));
        }
        m = APP_SEARCH_B.matcher(t);
        if (m.matches()) {
            return cleanAppSearch(m.group(1), "search", m.group(2));
        }
        m = APP_SEARCH_C.matcher(t);
        if (m.matches()) {
            String app = cleanAppName(m.group(2));
            if (KNOWN_APPS.contains(app)) {
                return cleanAppSearch(m.group(2), "search", m.group(1));
            }
        }
        return null;
    }

    private static String cleanAppName(String raw) {
        String s = raw == null ? "" : raw.trim().replaceAll("(?i)^the\\s+", "").replaceAll("(?i)\\s+app$", "").trim();
        return s.toLowerCase(Locale.ROOT);
    }

    private static String[] cleanAppSearch(String appRaw, String controlRaw, String queryRaw) {
        String app = cleanAppName(appRaw);
        String ctl = controlRaw == null ? "search" : controlRaw.trim().toLowerCase(Locale.ROOT);
        ctl = ctl.replaceAll("\\s+(?:bar|box|button|icon|tab|field|option)$", "").trim();
        if (ctl.isEmpty()) {
            ctl = "search";
        }
        String q = queryRaw == null ? "" : queryRaw.trim().replaceAll("^[\\\"']+|[\\\"']+$", "").trim();
        if (app.isEmpty() || q.isEmpty()) {
            return null;
        }
        return new String[]{app, ctl, q};
    }

    /** Returns {contact, message} if the text asks to send a WhatsApp message to a contact by name, else null. */
    public static String[] parseWhatsAppContact(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        t = t.replaceAll("^(?:(?:hey|hi|hello|ok|okay|yo)[,\\s]+)?(?:sky\\s*pal|sky\\s*pall|sky\\s*paul|skypal|skydive|sky\\s*dive|dive|assistant)\\b[,\\s.:!-]*", "");
        t = t.replaceAll("[\\?!\\.]+$", "").replaceAll("\\s+", " ").trim();
        t = normalizeSpeech(t);
        if (t.isEmpty()) {
            return null;
        }
        Matcher m = WA_MSG_ON.matcher(t);
        if (m.matches()) {
            String contact = m.group(1).trim();
            String msg = m.group(2).trim();
            if (!contact.isEmpty() && !msg.isEmpty()) {
                return new String[]{contact, msg};
            }
        }
        m = WA_SEND_TO.matcher(t);
        if (m.matches()) {
            String msg = m.group(1).trim();
            String contact = m.group(2).trim();
            if (!contact.isEmpty() && !msg.isEmpty()) {
                return new String[]{contact, msg};
            }
        }
        m = WA_SHORT.matcher(t);
        if (m.matches()) {
            String a = m.group(1).trim();
            String b = m.group(2).trim();
            if (!a.isEmpty() && !b.isEmpty() && !a.equals("open") && !a.equals("launch")
                    && !a.equals("start") && !b.equals("app")) {
                return new String[]{a, b};
            }
        }
        return null;
    }

    /** Returns a reply if the command was handled locally, or null to pass it to the AI. */
    public static String tryHandle(String raw, ActionExecutor ex) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        t = t.replaceAll("^(?:(?:hey|hi|hello|ok|okay|yo)[,\\s]+)?(?:sky\\s*pal|sky\\s*pall|sky\\s*paul|skypal|skydive|sky\\s*dive|dive|assistant)\\b[,\\s.:!-]*", "");
        t = t.replaceAll("[\\?!\\.]+$", "").replaceAll("\\s+", " ").trim();
        t = normalizeSpeech(t);
        if (t.isEmpty()) {
            return null;
        }
        Matcher m;

        // Help
        if (t.matches("help|what can you do|who are you|what are you")) {
            return "I am SkyPal. Say \"Hey SkyPal\" when the floating bot is on, or tap it. I can open apps, navigate on Google Maps, search YouTube and the web, set alarms and timers, control volume and music, toggle the flashlight, fill forms without pressing send, and read or tap your screen. Questions use a free API key in Settings.";
        }

        // Flashlight
        if (t.matches("(?:turn|switch|put)\\s+(?:the\\s+)?(?:flashlight|torch)\\s+(?:on|off)")
                || t.matches("(?:turn|switch)\\s+(?:on|off)\\s+(?:the\\s+)?(?:flashlight|torch)")
                || t.matches("(?:flashlight|torch)\\s+(?:on|off)")) {
            boolean on = t.contains(" on") || t.endsWith("on");
            if (t.contains("off")) {
                on = false;
            }
            return ex.flashlight(on);
        }

        // Time and date
        if (t.matches("what(?:'s| is) the time|what time is it|tell me the time|time please")) {
            return "It is " + new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date()) + ".";
        }
        if (t.matches("what(?:'s| is) (?:the date|today(?:'s date)?|the day)|what day is (?:it|today)")) {
            return "Today is " + new SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(new Date()) + ".";
        }

        // Freedive phone tools: unit conversions, world clock, battery, storage, uptime, Android version.
        String builtIn = ex.localAnswer(t);
        if (builtIn != null) {
            return builtIn;
        }

        // Simple math, answered on the phone with no key.
        String math = MathEval.trySolve(t);
        if (math != null) {
            return math;
        }

        // Maps: navigation and nearby places, with no key and no cloud wait.
        m = MAPS_NAV.matcher(t);
        if (m.matches()) {
            return ex.maps(m.group(1).trim(), true);
        }
        m = MAPS_DIRECTIONS.matcher(t);
        if (m.matches()) {
            return ex.maps(m.group(1).trim(), true);
        }
        m = MAPS_NEARBY.matcher(t);
        if (m.matches()) {
            return ex.maps(m.group(1).trim(), false);
        }
        m = MAPS_NEARME.matcher(t);
        if (m.matches()) {
            return ex.maps(m.group(1).trim() + " near me", false);
        }
        m = MAPS_NEARME2.matcher(t);
        if (m.matches()) {
            return ex.maps(m.group(1).trim() + " near " + m.group(2).trim(), false);
        }
        m = MAPS_ON.matcher(t);
        if (m.matches()) {
            return ex.maps(m.group(1).trim(), false);
        }

        // Timer
        String dur = null;
        m = TIMER_A.matcher(t);
        if (m.matches()) {
            dur = m.group(1);
        }
        if (dur == null) {
            m = TIMER_B.matcher(t);
            if (m.matches()) {
                dur = m.group(1);
            }
        }
        if (dur == null) {
            m = TIMER_C.matcher(t);
            if (m.matches() && m.group(1).matches(".*\\d.*")) {
                dur = m.group(1);
            }
        }
        if (dur != null) {
            int secs = parseDuration(dur);
            if (secs > 0) {
                return ex.setTimer(secs, "");
            }
        }

        // Alarm
        String timeText = null;
        m = ALARM.matcher(t);
        if (m.matches()) {
            timeText = m.group(1);
        }
        if (timeText == null) {
            m = WAKEUP.matcher(t);
            if (m.matches()) {
                timeText = m.group(1);
            }
        }
        if (timeText != null) {
            int[] hm = parseTime(timeText);
            if (hm != null) {
                return ex.setAlarm(hm[0], hm[1], "Skydive");
            }
        }

        // Volume
        m = VOLUME_ADJ.matcher(t);
        if (m.matches()) {
            String d = m.group(1);
            boolean up = d.equals("up") || d.equals("louder");
            return ex.adjustVolume(up ? 2 : -2);
        }
        m = VOLUME_SET.matcher(t);
        if (m.matches()) {
            try {
                return ex.setVolume(Integer.parseInt(m.group(1)));
            } catch (Exception ignore) {
            }
        }

        // Media
        switch (t) {
            case "play":
            case "play music":
            case "play the music":
            case "play song":
            case "play the song":
            case "resume":
            case "resume music":
            case "resume the music":
                return ex.media("play");
            case "pause":
            case "pause music":
            case "pause the music":
            case "pause song":
            case "pause the song":
            case "stop the music":
            case "stop music":
                return ex.media("pause");
            case "next":
            case "next song":
            case "next track":
            case "skip":
            case "skip song":
            case "skip track":
                return ex.media("next");
            case "previous":
            case "previous song":
            case "previous track":
            case "last song":
            case "go back a song":
                return ex.media("previous");
            default:
                break;
        }

        // Screen reading
        if (t.matches("what(?:'s| is|s) (?:on my screen|on the screen)|read (?:my |the )?screen|what do you see|what can you see")) {
            return ScreenService.isRunning() ? ex.execute("read_screen", args()) : ScreenService.OFF_MSG;
        }

        // Navigation buttons
        String nav = null;
        if (t.matches("go back|press back|navigate back|back")) {
            nav = "back";
        } else if (t.matches("go home|press home|go to home screen|home")) {
            nav = "home";
        } else if (t.matches("(?:show|open) (?:the )?(?:recent apps|recents)|recent apps")) {
            nav = "recents";
        } else if (t.matches("(?:show|open|pull down) (?:the )?notifications|notification shade")) {
            nav = "notifications";
        }
        if (nav != null) {
            return ScreenService.isRunning() ? ScreenService.globalAction(nav) : ScreenService.OFF_MSG;
        }

        // Tap text on screen
        m = TAP.matcher(t);
        if (m.matches()) {
            String target = m.group(1).trim();
            if (!target.equals("back") && !target.equals("home")) {
                if (!ScreenService.isRunning()) {
                    return ScreenService.OFF_MSG;
                }
                return ex.execute("tap_text", args("text", target, "allow_dangerous", true));
            }
        }

        // Settings pages (must come before "open ...")
        m = SETTINGS_PAGE.matcher(t);
        if (m.matches()) {
            String section = m.group(1) == null ? "settings" : m.group(1).replace("-", "");
            return ex.openSettings(section.isEmpty() ? "settings" : section);
        }

        // Call
        m = CALL.matcher(t);
        if (m.matches()) {
            String number = m.group(1).replaceAll("[^0-9+]", "");
            if (number.length() >= 3) {
                return ex.call(number);
            }
            return "I can only open the dialer for a phone number. Say the number, for example: call 555 1234.";
        }

        // Text message
        m = SMS.matcher(t);
        if (!m.matches()) {
            m = SMS_SHORT.matcher(t);
        }
        if (m.matches()) {
            String number = m.group(1).replaceAll("[^0-9+]", "");
            String message = m.group(2).trim();
            if (number.length() >= 3 && !message.isEmpty()) {
                return ex.sendSms(number, message);
            }
        }

        // YouTube search: opens YouTube results directly, no API key needed.
        m = YOUTUBE_SEARCH.matcher(t);
        if (m.matches()) {
            String q = m.group(1);
            if (q == null) {
                q = m.group(2);
            }
            if (q == null) {
                q = m.group(3);
            }
            if (q == null) {
                q = m.group(4);
            }
            q = q == null ? "" : q.trim();
            if (!q.isEmpty()) {
                try {
                    return ex.openUrl("https://www.youtube.com/results?search_query=" + Uri.encode(q));
                } catch (Exception ignore) {
                }
            }
        }

        // Web search
        m = SEARCH.matcher(t);
        if (m.matches()) {
            return ex.webSearch(m.group(1));
        }

        // Open app or web page
        m = OPEN.matcher(t);
        if (m.matches()) {
            String target = m.group(1).trim().replaceAll("\\s+app$", "").trim();
            boolean looksLikeUrl = target.startsWith("http://") || target.startsWith("https://")
                    || target.startsWith("www.") || (!target.contains(" ") && target.contains("."));
            if (looksLikeUrl) {
                return ex.openUrl(target);
            }
            String res = ex.openApp(target);
            if (res.startsWith("Opened")) {
                return res;
            }
            String site = siteFor(target);
            if (site != null) {
                return ex.openUrl(site);
            }
            return null;
        }

        return null;
    }

    private static String siteFor(String target) {
        switch (target) {
            case "youtube":
                return "https://www.youtube.com";
            case "google":
                return "https://www.google.com";
            case "gmail":
                return "https://mail.google.com";
            case "maps":
            case "google maps":
                return "https://maps.google.com";
            case "whatsapp":
                return "https://web.whatsapp.com";
            case "instagram":
                return "https://www.instagram.com";
            case "facebook":
                return "https://www.facebook.com";
            case "twitter":
            case "x":
                return "https://x.com";
            default:
                return null;
        }
    }

    static int parseDuration(String s) {
        Matcher m = DURATION_PART.matcher(s);
        double total = 0;
        boolean found = false;
        while (m.find()) {
            found = true;
            double v;
            try {
                v = Double.parseDouble(m.group(1));
            } catch (Exception e) {
                continue;
            }
            String unit = m.group(2);
            if (unit.startsWith("h")) {
                total += v * 3600;
            } else if (unit.startsWith("m")) {
                total += v * 60;
            } else {
                total += v;
            }
        }
        if (!found) {
            if (s.trim().matches("\\d+(?:\\.\\d+)?")) {
                try {
                    total = Double.parseDouble(s.trim()) * 60;
                    found = true;
                } catch (Exception ignore) {
                }
            }
        }
        if (!found || total <= 0) {
            return -1;
        }
        return (int) Math.round(total);
    }

    static int[] parseTime(String text) {
        String s = text.toLowerCase(Locale.ROOT)
                .replace("tomorrow", " ").replace("today", " ")
                .replace("for", " ").replace("at", " ").trim();
        Matcher m = TIME.matcher(s);
        if (!m.find()) {
            return null;
        }
        try {
            int hour = Integer.parseInt(m.group(1));
            int minute = 0;
            if (m.group(2) != null) {
                minute = Integer.parseInt(m.group(2));
            } else if (m.group(3) != null) {
                minute = Integer.parseInt(m.group(3));
            }
            String ampm = m.group(4);
            if (ampm != null) {
                ampm = ampm.replace(".", "");
                if (hour < 1 || hour > 12) {
                    return null;
                }
                if (ampm.equals("pm")) {
                    if (hour < 12) {
                        hour += 12;
                    }
                } else if (hour == 12) {
                    hour = 0;
                }
            }
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return null;
            }
            return new int[]{hour, minute};
        } catch (Exception e) {
            return null;
        }
    }
}
