package com.skydive.mini;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Runs actions on the phone: open apps, alarms, calls, flashlight, screen taps and more. */
public class ActionExecutor {

    public interface Callback {
        void onDone(String result);
    }

    private static final int CANCELLED = -1;
    private final Context act;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int activeRun = 0;
    private volatile String lastOpenedPackage = "";

    public ActionExecutor(Context act) {
        this.act = act;
    }

    /** Starts a new command. The red Stop button sets the run to cancelled. */
    public void beginRun(int runId) {
        activeRun = runId;
    }

    public void cancelRun() {
        activeRun = CANCELLED;
    }

    public boolean isCancelled() {
        return activeRun == CANCELLED;
    }

    /** Package name of the app opened by the last openApp call. */
    public String lastOpenedPackage() {
        return lastOpenedPackage;
    }

    // ---------- Tool schema for the AI ----------

    public static JSONArray toolDefs() {
        JSONArray arr = new JSONArray();
        arr.put(tool("open_app", "Open an installed app on the phone by name.",
                props("app", str("App name, for example WhatsApp, Chrome or Camera")), "app"));
        arr.put(tool("open_url", "Open a web page in the browser.",
                props("url", str("Full URL or a domain like youtube.com")), "url"));
        arr.put(tool("web_search", "Search the web in the browser.",
                props("query", str("Words to search for")), "query"));
        arr.put(tool("set_alarm", "Set a new alarm in the phone clock app.",
                props("hour", integer("Hour in 24-hour time, 0 to 23"),
                        "minute", integer("Minute, 0 to 59"),
                        "label", str("Optional text for the alarm")),
                "hour", "minute"));
        arr.put(tool("set_timer", "Start a countdown timer in the phone clock app.",
                props("seconds", integer("Length of the timer in seconds"),
                        "label", str("Optional text for the timer")),
                "seconds"));
        arr.put(tool("call", "Open the phone dialer with a number ready. The user taps call.",
                props("number", str("Phone number with digits only, may start with +")), "number"));
        arr.put(tool("send_sms", "Open the messaging app with a text message ready. The user taps send.",
                props("number", str("Phone number with digits only"),
                        "message", str("Text of the message")),
                "number", "message"));
        arr.put(tool("flashlight", "Turn the phone flashlight on or off.",
                props("on", bool("true to turn on, false to turn off")), "on"));
        arr.put(tool("set_volume", "Set the media volume of the phone.",
                props("level", integer("Volume from 0 to 100")), "level"));
        arr.put(tool("media_control", "Control the music or video that is playing.",
                props("action", enumStr("What to do", "play_pause", "next", "previous", "stop")), "action"));
        arr.put(tool("open_settings", "Open a phone settings page.",
                props("section", enumStr("Which settings page",
                        "wifi", "bluetooth", "display", "sound", "battery", "location", "accessibility", "settings")),
                "section"));
        arr.put(tool("read_screen", "Read the visible text on the current phone screen. Use it before tapping text on the screen.",
                props()));
        arr.put(tool("tap_text", "Tap an item on the current phone screen by its visible text.",
                props("text", str("Exact or partial text of the item to tap")), "text"));
        arr.put(tool("type_text", "Type text into the text box on the current phone screen. Use it for search boxes and chat message boxes.",
                props("text", str("The text to type"),
                        "field", str("Optional hint of the box or button to open first, for example Search or Message"),
                        "submit", bool("Optional. true to press enter/search after typing. Only use submit=true for a search box; for message or form boxes leave it false so nothing is sent by accident")),
                "text"));
        arr.put(tool("scroll_screen", "Scroll the current phone screen up or down.",
                props("direction", enumStr("Which way to scroll", "down", "up")), "direction"));
        arr.put(tool("swipe_screen", "Swipe the current screen. Use left or right for reels and video feeds, up or down to browse.",
                props("direction", enumStr("Which way to swipe", "left", "right", "up", "down")), "direction"));
        arr.put(tool("navigate", "Show a place on Google Maps or start directions to it.",
                props("destination", str("Place, address or search words"),
                        "directions", bool("Optional. true to start navigation, false to just show it on the map. Default true.")),
                "destination"));
        arr.put(tool("fill_form", "Fill text boxes on the current screen with given values. Never taps Send, Submit, Pay or any final button.",
                props("fields", fieldsParam()), "fields"));
        arr.put(tool("wait", "Wait a short time for an app or page to load.",
                props("ms", integer("Milliseconds to wait, 100 to 3000")), "ms"));
        arr.put(tool("whatsapp", "Open a WhatsApp chat with a phone number and a ready message. The user taps send.",
                props("number", str("Phone number with country code, digits only"),
                        "message", str("Text of the message")),
                "number", "message"));
        arr.put(tool("screen_action", "Press a phone navigation button.",
                props("action", enumStr("Which button", "back", "home", "recents", "notifications")), "action"));
        return arr;
    }

    private static JSONObject props(Object... kv) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i + 1 < kv.length; i += 2) {
                o.put((String) kv[i], kv[i + 1]);
            }
            return o;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static JSONObject str(String desc) {
        return param("string", desc);
    }

    private static JSONObject integer(String desc) {
        return param("integer", desc);
    }

    private static JSONObject bool(String desc) {
        return param("boolean", desc);
    }

    private static JSONObject param(String type, String desc) {
        try {
            return new JSONObject().put("type", type).put("description", desc);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static JSONObject enumStr(String desc, String... values) {
        try {
            return new JSONObject().put("type", "string").put("description", desc)
                    .put("enum", new JSONArray(Arrays.asList(values)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static JSONObject fieldsParam() {
        try {
            JSONObject item = new JSONObject()
                    .put("type", "object")
                    .put("properties", new JSONObject()
                            .put("field", str("Label, hint or placeholder of the text box"))
                            .put("value", str("Text to type in the box")));
            return new JSONObject()
                    .put("type", "array")
                    .put("description", "List of boxes to fill")
                    .put("items", item);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static JSONObject tool(String name, String desc, JSONObject props, String... required) {
        try {
            JSONObject params = new JSONObject().put("type", "object").put("properties", props);
            if (required.length > 0) {
                params.put("required", new JSONArray(Arrays.asList(required)));
            }
            JSONObject fn = new JSONObject().put("name", name).put("description", desc).put("parameters", params);
            return new JSONObject().put("type", "function").put("function", fn);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ---------- Execution ----------

    /**
     * Runs an action on the calling worker thread. Screen work posts itself to the main thread,
     * so the main thread stays free and the pearl pointer can animate. Safe to call from any thread.
     */
    public String execute(String name, JSONObject args) {
        if (isCancelled()) {
            return "Stopped.";
        }
        if ("wait".equals(name)) {
            return waitMs(args == null ? 600 : args.optInt("ms", 600));
        }
        try {
            return run(name, args);
        } catch (Throwable t) {
            String m = t.getMessage();
            return "Error: " + (m == null || m.isEmpty() ? t.getClass().getSimpleName() : m);
        }
    }

    /**
     * Tap, then verify: if the first tap reports the item missing, poll
     * briefly for the page to settle and retry once on a fresh tree before
     * giving up. Dangerous-label guard stays in the caller.
     */
    private String tapTextVerified(String q) {
        String r = ScreenService.clickText(q);
        if (isCancelled()) {
            return "Stopped.";
        }
        String low = r == null ? "" : r.toLowerCase(Locale.ROOT);
        if (low.startsWith("could not find") || low.startsWith("could not tap")) {
            ScreenService.waitForScreenChange(700);
            if (isCancelled()) {
                return "Stopped.";
            }
            String retry = ScreenService.clickText(q);
            if (retry != null && retry.toLowerCase(Locale.ROOT).startsWith("tapped")) {
                return retry;
            }
        }
        return r;
    }

    private String run(String name, JSONObject a) {
        if (isCancelled()) {
            return "Stopped.";
        }
        try {
            switch (name) {
                case "open_app":
                    return openApp(a.optString("app"));
                case "open_url":
                    return openUrl(a.optString("url"));
                case "web_search":
                    return webSearch(a.optString("query"));
                case "set_alarm":
                    return setAlarm(a.optInt("hour", -1), a.optInt("minute", 0), a.optString("label", ""));
                case "set_timer":
                    return setTimer(a.optInt("seconds", 0), a.optString("label", ""));
                case "call":
                    return call(a.optString("number"));
                case "send_sms":
                    return sendSms(a.optString("number"), a.optString("message"));
                case "flashlight":
                    return flashlight(a.optBoolean("on", true));
                case "set_volume":
                    return setVolume(a.optInt("level", 50));
                case "media_control":
                    return media(a.optString("action"));
                case "open_settings":
                    return openSettings(a.optString("section"));
                case "read_screen": {
                    String s = ScreenService.getScreenTextCached(400);
                    return s == null ? ScreenService.OFF_MSG : s;
                }
                case "tap_text": {
                    String q = a.optString("text");
                    if (isDangerousTap(q) && !a.optBoolean("allow_dangerous", false)) {
                        return "I did not tap \"" + q + "\". Send, submit, pay, buy, order, confirm, delete and post buttons are left for you to tap.";
                    }
                    return tapTextVerified(q);
                }
                case "type_text": {
                    String field = a.optString("field", "");
                    boolean submit = a.optBoolean("submit", false);
                    if (submit && !isSearchFieldHint(field)) {
                        // Pressing Enter in a message/form box can send or submit it.
                        // Only a search box may auto-submit; everywhere else the
                        // user taps Send/Search themselves.
                        String typed = ScreenService.typeText(a.optString("text"), field, false);
                        return typed + " I did not press Enter because this does not look like a search box. Tap Send yourself when you are ready.";
                    }
                    return ScreenService.typeText(a.optString("text"), field, submit);
                }
                case "scroll_screen":
                    return ScreenService.scroll(a.optString("direction"));
                case "swipe_screen":
                    return ScreenService.swipe(a.optString("direction"));
                case "navigate":
                    return maps(a.optString("destination"), a.optBoolean("directions", true));
                case "fill_form":
                    return ScreenService.fillForm(a.optJSONArray("fields"));
                case "wait":
                    return waitMs(a.optInt("ms", 600));
                case "whatsapp":
                    return whatsapp(a.optString("number"), a.optString("message"));
                case "screen_action":
                    return ScreenService.globalAction(a.optString("action"));
                default:
                    return "Unknown action: " + name;
            }
        } catch (Throwable t) {
            String m = t.getMessage();
            return "Error: " + (m == null || m.isEmpty() ? t.getClass().getSimpleName() : m);
        }
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static final String[] DANGEROUS_WORDS = {
            "send", "submit", "pay", "payment", "buy", "purchase", "order", "confirm",
            "delete", "remove", "post", "publish", "checkout", "transfer", "book"
    };

    /** True for buttons that send, pay, order or delete. The AI must leave these for the user. */
    static boolean isDangerousTap(String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return false;
        }
        for (String token : q.split(" ")) {
            for (String w : DANGEROUS_WORDS) {
                if (token.equals(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * True only when the field hint clearly names a search box. Used to decide
     * whether type_text may press Enter (submit=true) automatically.
     */
    static boolean isSearchFieldHint(String field) {
        String f = normalize(field);
        if (f.isEmpty()) {
            return false;
        }
        for (String token : f.split(" ")) {
            if (token.equals("search") || token.equals("find") || token.equals("lookup")
                    || token.equals("query") || token.equals("q")) {
                return true;
            }
        }
        return false;
    }

    /** Answers local phone questions (unit changes, world clock, battery, storage). */
    public String localAnswer(String text) {
        return LocalAnswers.answer(act, text);
    }

    /** Opens Google Maps for navigation or a place search. Falls back to the web map. */
    public String maps(String destination, boolean directions) {
        String dest = destination == null ? "" : destination.trim();
        if (dest.isEmpty()) {
            return "No place was given.";
        }
        String encoded = Uri.encode(dest);
        PackageManager pm = act.getPackageManager();
        try {
            if (directions) {
                Intent nav = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + encoded));
                nav.setPackage("com.google.android.apps.maps");
                nav.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (nav.resolveActivity(pm) != null) {
                    act.startActivity(nav);
                    TapPointer.announce("Opening route to " + dest);
                    return "Starting navigation to " + dest + ".";
                }
            }
            Intent geo = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + encoded));
            geo.setPackage("com.google.android.apps.maps");
            geo.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (geo.resolveActivity(pm) != null) {
                act.startActivity(geo);
                TapPointer.announce("Opening Maps");
                if (directions) {
                    String web = "https://www.google.com/maps/dir/?api=1&destination=" + encoded;
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(web));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    act.startActivity(i);
                    return "Opening directions to " + dest + " on Google Maps.";
                }
                return "Showing " + dest + " on Google Maps.";
            }
            String web = (directions
                    ? "https://www.google.com/maps/dir/?api=1&destination="
                    : "https://www.google.com/maps/search/?api=1&query=") + encoded;
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(web));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return (directions ? "Opening directions to " : "Showing ") + dest + " on the map.";
        } catch (Exception e) {
            return "Could not open Maps.";
        }
    }

    public String waitMs(int ms) {
        int t = Math.max(100, Math.min(3000, ms));
        long end = System.currentTimeMillis() + t;
        while (System.currentTimeMillis() < end) {
            if (isCancelled()) {
                return "Stopped.";
            }
            try {
                Thread.sleep(Math.min(50L, Math.max(1L, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "Stopped.";
            }
        }
        return "Waited " + t + " ms.";
    }

    private static String alias(String n) {
        switch (n) {
            case "browser":
            case "web browser":
            case "internet":
                return "chrome";
            case "gallery":
                return "photos";
            case "messaging":
            case "text messages":
            case "sms":
                return "messages";
            case "app store":
            case "google play":
                return "play store";
            case "google maps":
            case "google map":
            case "maps":
            case "map":
                return "maps";
            case "yt":
                return "youtube";
            case "wa":
                return "whatsapp";
            case "insta":
                return "instagram";
            case "fb":
                return "facebook";
            default:
                return n;
        }
    }

    public String openApp(String name) {
        String q = alias(normalize(name));
        if (q.isEmpty()) {
            return "No app name was given.";
        }
        PackageManager pm = act.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(launcher, 0);
        ResolveInfo best = null;
        int bestScore = -1;
        for (ResolveInfo ri : apps) {
            String label = normalize(ri.loadLabel(pm).toString());
            String pkg = ri.activityInfo.packageName.toLowerCase(Locale.ROOT);
            int score = -1;
            if (label.equals(q) || pkg.equals(q)) {
                score = 100;
            } else if (label.startsWith(q) || q.startsWith(label)) {
                score = 80;
            } else if (label.contains(q) || q.contains(label)) {
                score = 60;
            } else {
                for (String t : q.split(" ")) {
                    if (t.length() >= 3 && (label.contains(t) || pkg.contains(t))) {
                        score = Math.max(score, 45);
                    }
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = ri;
            }
        }
        if (best == null || bestScore < 45) {
            return "Could not find an app named \"" + name + "\" on this phone.";
        }
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(best.activityInfo.packageName, best.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            act.startActivity(i);
        } catch (Exception e) {
            return "Could not open " + best.loadLabel(pm) + ".";
        }
        lastOpenedPackage = best.activityInfo.packageName;
        String openedLabel = best.loadLabel(pm).toString();
        TapPointer.announce("Opening " + openedLabel);
        return "Opened " + openedLabel + ".";
    }

    public String openUrl(String url) {
        String u = url == null ? "" : url.trim();
        if (u.isEmpty()) {
            return "No URL was given.";
        }
        if (!u.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
            u = "https://" + u;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            TapPointer.announce("Opening link");
            return "Opened " + u + ".";
        } catch (Exception e) {
            return "Could not open that link.";
        }
    }

    public String webSearch(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return "No search words were given.";
        }
        try {
            String url = "https://www.google.com/search?q=" + Uri.encode(q);
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            TapPointer.announce("Searching for " + q);
            return "Searching the web for " + q + ".";
        } catch (Exception e) {
            return "Could not open the browser.";
        }
    }

    public String setAlarm(int hour, int minute, String label) {
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return "That alarm time is not valid.";
        }
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR, hour);
            i.putExtra(AlarmClock.EXTRA_MINUTES, minute);
            if (label != null && !label.trim().isEmpty()) {
                i.putExtra(AlarmClock.EXTRA_MESSAGE, label.trim());
            }
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return String.format(Locale.US, "Alarm set for %02d:%02d.", hour, minute);
        } catch (Exception e) {
            return "Could not set the alarm. This phone may not have a clock app.";
        }
    }

    public String setTimer(int seconds, String label) {
        if (seconds < 1) {
            return "The timer length is not valid.";
        }
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
            i.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
            if (label != null && !label.trim().isEmpty()) {
                i.putExtra(AlarmClock.EXTRA_MESSAGE, label.trim());
            }
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return "Timer set for " + formatDuration(seconds) + ".";
        } catch (Exception e) {
            return "Could not set the timer. This phone may not have a clock app.";
        }
    }

    public static String formatDuration(int seconds) {
        if (seconds < 60) {
            return seconds + (seconds == 1 ? " second" : " seconds");
        }
        int mins = seconds / 60;
        int secs = seconds % 60;
        if (mins < 60) {
            String s = mins + (mins == 1 ? " minute" : " minutes");
            if (secs > 0) {
                s += " " + secs + (secs == 1 ? " second" : " seconds");
            }
            return s;
        }
        int hours = mins / 60;
        int rem = mins % 60;
        String s = hours + (hours == 1 ? " hour" : " hours");
        if (rem > 0) {
            s += " " + rem + (rem == 1 ? " minute" : " minutes");
        }
        return s;
    }

    public String call(String number) {
        String n = number == null ? "" : number.replaceAll("[^0-9+]", "");
        if (n.length() < 3) {
            return "That phone number is not valid.";
        }
        try {
            Intent i = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            TapPointer.announce("Opening dialer");
            return "Opening the dialer for " + n + ". Tap call to start.";
        } catch (Exception e) {
            return "Could not open the dialer.";
        }
    }

    public String sendSms(String number, String message) {
        String n = number == null ? "" : number.replaceAll("[^0-9+]", "");
        if (n.length() < 3) {
            return "That phone number is not valid.";
        }
        try {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("sms", n, null));
            i.putExtra("sms_body", message == null ? "" : message);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            TapPointer.announce("Opening Messages");
            return "Opening Messages with your text ready. Tap send.";
        } catch (Exception e) {
            return "Could not open the messaging app.";
        }
    }

    public String whatsapp(String number, String message) {
        String n = number == null ? "" : number.replaceAll("[^0-9]", "");
        if (n.length() < 6) {
            return "That phone number is not valid. Give the number with the country code.";
        }
        String m = message == null ? "" : message.trim();
        if (m.isEmpty()) {
            return "No message text was given.";
        }
        try {
            String url = "https://wa.me/" + n + "?text=" + Uri.encode(m);
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            TapPointer.announce("Opening WhatsApp");
            return "Opening WhatsApp with your message ready. Tap send.";
        } catch (Exception e) {
            return "Could not open WhatsApp.";
        }
    }

    /**
     * Opens WhatsApp, finds a contact by name, types a message and tries to send it.
     * Uses screen control. Run on a background thread.
     */
    public String whatsappContact(String contact, String message) {
        if (isCancelled()) {
            return "Stopped.";
        }
        if (!ScreenService.isRunning()) {
            return ScreenService.OFF_MSG;
        }
        String c = contact == null ? "" : contact.trim();
        String m = message == null ? "" : message.trim();
        if (c.isEmpty()) {
            return "No contact name was given.";
        }
        if (m.isEmpty()) {
            return "No message text was given.";
        }
        String opened = openApp("whatsapp");
        if (!opened.startsWith("Opened")) {
            opened = openApp("WhatsApp");
        }
        if (!opened.startsWith("Opened")) {
            return "Could not open WhatsApp.";
        }
        // Wait for the WhatsApp window first, then for its text box.
        if (!ScreenService.waitForApp(lastOpenedPackage, 2200)) {
            return "I opened WhatsApp, but I cannot see its screen yet. Wait a moment and try again.";
        }
        ScreenService.waitForEditable(2400);
        if (isCancelled()) {
            return "Stopped.";
        }
        ScreenService.tapAny("search", "Search", "new chat", "New chat");
        ScreenService.waitForEditable(900);
        if (isCancelled()) {
            return "Stopped.";
        }
        String typedName = ScreenService.typeText(c, "", false);
        if (typedName == null || typedName.toLowerCase(Locale.ROOT).contains("could not")
                || typedName.toLowerCase(Locale.ROOT).contains("no text")) {
            ScreenService.typeText(c, "search", false);
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        // Results can show up at any moment. Try the contact a few times, fast.
        String tapContact = "";
        for (int i = 0; i < 8; i++) {
            if (isCancelled()) {
                return "Stopped.";
            }
            tapContact = ScreenService.clickText(c);
            if (tapContact.toLowerCase(Locale.ROOT).startsWith("tapped")) {
                break;
            }
            // Poll: results often appear well before 220ms.
            ScreenService.waitForScreenChange(220);
        }
        if (!tapContact.toLowerCase(Locale.ROOT).startsWith("tapped")) {
            return "I opened WhatsApp, but I could not find " + c + ". Check the name and try again.";
        }
        ScreenService.waitForEditable(1500);
        if (isCancelled()) {
            return "Stopped.";
        }
        String typedMsg = ScreenService.typeText(m, "message", false);
        if (typedMsg == null || typedMsg.toLowerCase(Locale.ROOT).contains("could not")
                || typedMsg.toLowerCase(Locale.ROOT).contains("no text")) {
            ScreenService.typeText(m, "", false);
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        String sendRes = ScreenService.clickText("send");
        if (sendRes.toLowerCase(Locale.ROOT).startsWith("tapped")) {
            return "I sent \"" + m + "\" to " + c + " on WhatsApp.";
        }
        return "I typed \"" + m + "\" to " + c + " in WhatsApp. Tap Send to send it.";
    }

    public String flashlight(boolean on) {
        try {
            CameraManager cm = (CameraManager) act.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                return "This phone has no flashlight.";
            }
            String target = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Boolean hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(hasFlash)) {
                    Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        target = id;
                        break;
                    }
                    if (target == null) {
                        target = id;
                    }
                }
            }
            if (target == null) {
                return "This phone has no flashlight.";
            }
            cm.setTorchMode(target, on);
            return on ? "Flashlight on." : "Flashlight off.";
        } catch (Exception e) {
            return "Could not change the flashlight.";
        }
    }

    /**
     * Opens any app, taps a field such as Search, types the words and submits the search.
     * Works on any app that has a visible Search box. Run on a background thread.
     */
    public String appSearch(String app, String control, String text) {
        if (isCancelled()) {
            return "Stopped.";
        }
        String appName = app == null ? "" : app.trim();
        String ctl = control == null || control.trim().isEmpty() ? "search" : control.trim();
        String q = text == null ? "" : text.trim();
        if (appName.isEmpty() || q.isEmpty()) {
            return "No app or search words were given.";
        }
        if (!ScreenService.isRunning()) {
            return ScreenService.OFF_MSG;
        }
        String opened = openApp(appName);
        if (!opened.startsWith("Opened")) {
            return opened;
        }
        String shown = appName.substring(0, 1).toUpperCase(Locale.ROOT) + appName.substring(1);

        // Wait for the right app window first. This stops SkyPal from typing into the old screen.
        boolean appShown = ScreenService.waitForApp(lastOpenedPackage, 2600);
        if (isCancelled()) {
            return "Stopped.";
        }
        if (!appShown) {
            return "I opened " + shown + ", but I cannot see its screen yet. Wait a moment and try again.";
        }
        boolean boxReady = ScreenService.waitForEditable(650);
        if (!boxReady) {
            // Find the real search field by label, id and layout. Voice and mic buttons are skipped.
            for (int round = 0; round < 2 && !boxReady; round++) {
                if (isCancelled()) {
                    return "Stopped.";
                }
                if (ScreenService.tapField(ctl)) {
                    boxReady = ScreenService.waitForEditable(1200);
                }
                if (!boxReady && ScreenService.tapSearchBar()) {
                    boxReady = ScreenService.waitForEditable(1200);
                }
                if (!boxReady) {
                    ScreenService.waitForScreenChange(150);
                }
            }
            if (!boxReady) {
                boxReady = ScreenService.waitForEditable(500);
            }
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        String typed = boxReady ? ScreenService.typeText(q, ctl, true) : "";
        if (typed == null) {
            typed = "";
        }
        if (!typed.startsWith("Typed")) {
            // Recovery: close a voice prompt if one is open, then tap the search bar and type.
            ScreenService.closeVoiceInput();
            if (isCancelled()) {
                return "Stopped.";
            }
            ScreenService.tapSearchBar();
            if (!ScreenService.waitForEditable(1400)) {
                ScreenService.tapField(ctl);
                ScreenService.waitForEditable(1200);
            }
            if (isCancelled()) {
                return "Stopped.";
            }
            typed = ScreenService.typeText(q, "", true);
            if (typed == null) {
                typed = "";
            }
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        String low = typed.toLowerCase(Locale.ROOT);
        if (low.startsWith("typed the text and pressed enter")) {
            return "I opened " + shown + ", tapped " + ctl + " and searched for " + q + ".";
        }
        if (low.startsWith("typed")) {
            if (low.contains("pressing enter did not work")) {
                boolean tapped = ScreenService.tapAny("search", "go", "submit");
                if (tapped) {
                    return "I opened " + shown + ", tapped " + ctl + " and searched for " + q + ".";
                }
            }
            return "I opened " + shown + ", tapped " + ctl + " and typed " + q + ". Tap Search to see the results.";
        }
        if (low.startsWith("screen control")) {
            return ScreenService.OFF_MSG;
        }
        return "I opened " + shown + ", but I could not find the " + ctl + " box. Please tap it and try again.";
    }

    /**
     * Opens the calculator and taps the keys for the expression on the real screen.
     * Call from a background thread. Needs screen control (accessibility) to be on.
     */
    public String calculator(String expr) {
        if (expr == null || expr.isEmpty()) {
            return "No calculation was given.";
        }
        if (!ScreenService.isRunning()) {
            return "Screen control is off.";
        }
        String opened = openApp("calculator");
        if (!opened.startsWith("Opened")) {
            return opened;
        }
        // Wait for the calculator window first, then press Clear as soon as it appears.
        if (!ScreenService.waitForApp(lastOpenedPackage, 2500)) {
            return "I opened the calculator, but I cannot see its screen yet. Wait a moment and try again.";
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        tapRetry(new String[]{"clear", "ac", "c"}, 16);
        if (isCancelled()) {
            return "Stopped.";
        }
        for (int i = 0; i < expr.length(); i++) {
            if (isCancelled()) {
                return "Stopped.";
            }
            String[] aliases = calcKeys(expr.charAt(i));
            if (aliases == null) {
                return "I can only type numbers and + - * / % into the calculator.";
            }
            if (!tapRetry(aliases, 12)) {
                return "I opened the calculator, but I could not tap all the keys. The calculator layout may be different on this phone.";
            }
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        if (!tapRetry(new String[]{"equals", "="}, 12)) {
            return "I typed the numbers, but I could not find the equals key.";
        }
        if (isCancelled()) {
            return "Stopped.";
        }
        ScreenService.waitForScreenChange(250);
        return "I typed " + prettyMath(expr) + " in the calculator.";
    }

    private boolean tapRetry(String[] aliases, int tries) {
        for (int i = 0; i < tries; i++) {
            if (isCancelled()) {
                return false;
            }
            if (ScreenService.tapAny(aliases)) {
                return true;
            }
            ScreenService.waitForScreenChange(150);
        }
        return false;
    }

    private static String[] calcKeys(char c) {
        if (c >= '0' && c <= '9') {
            return new String[]{String.valueOf(c)};
        }
        switch (c) {
            case '.':
                return new String[]{"point", ".", "decimal", "dot"};
            case '+':
                return new String[]{"plus", "+"};
            case '-':
                return new String[]{"minus", "-", "−"};
            case '*':
                return new String[]{"multiply by", "multiply", "×", "*", "times", "x"};
            case '/':
                return new String[]{"divide by", "divide", "÷", "/"};
            case '%':
                return new String[]{"percent", "%"};
            default:
                return null;
        }
    }

    private static String prettyMath(String expr) {
        return expr.replace("*", " × ")
                .replace("/", " ÷ ")
                .replace("+", " + ")
                .replace("-", " - ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public String setVolume(int level) {
        try {
            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return "Audio control is not available.";
            }
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int lv = Math.max(0, Math.min(100, level));
            int target = Math.round(max * lv / 100f);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            return "Media volume set to " + lv + "%.";
        } catch (Exception e) {
            return "Could not change the volume.";
        }
    }

    public String adjustVolume(int steps) {
        try {
            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return "Audio control is not available.";
            }
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int target = Math.max(0, Math.min(max, cur + steps));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            int pct = Math.round(target * 100f / max);
            return "Media volume set to " + pct + "%.";
        } catch (Exception e) {
            return "Could not change the volume.";
        }
    }

    public String media(String action) {
        try {
            String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
            int key;
            switch (a) {
                case "next":
                    key = KeyEvent.KEYCODE_MEDIA_NEXT;
                    break;
                case "previous":
                case "prev":
                    key = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                    break;
                case "stop":
                    key = KeyEvent.KEYCODE_MEDIA_STOP;
                    break;
                case "play":
                case "resume":
                    key = KeyEvent.KEYCODE_MEDIA_PLAY;
                    break;
                case "pause":
                    key = KeyEvent.KEYCODE_MEDIA_PAUSE;
                    break;
                case "toggle":
                case "play_pause":
                    key = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                    break;
                default:
                    return "Unknown media action: " + action;
            }
            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return "Audio control is not available.";
            }
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
            return "Media " + a + " sent.";
        } catch (Exception e) {
            return "Could not control the media.";
        }
    }

    public String openSettings(String section) {
        String s = section == null ? "" : section.trim().toLowerCase(Locale.ROOT);
        String action;
        switch (s) {
            case "wifi":
            case "wi-fi":
                action = Settings.ACTION_WIFI_SETTINGS;
                break;
            case "bluetooth":
                action = Settings.ACTION_BLUETOOTH_SETTINGS;
                break;
            case "display":
                action = Settings.ACTION_DISPLAY_SETTINGS;
                break;
            case "sound":
                action = Settings.ACTION_SOUND_SETTINGS;
                break;
            case "battery":
                action = Settings.ACTION_BATTERY_SAVER_SETTINGS;
                break;
            case "location":
                action = Settings.ACTION_LOCATION_SOURCE_SETTINGS;
                break;
            case "accessibility":
                action = Settings.ACTION_ACCESSIBILITY_SETTINGS;
                break;
            default:
                action = Settings.ACTION_SETTINGS;
                break;
        }
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            TapPointer.announce("Opening settings");
            return "Opened settings.";
        } catch (Exception e) {
            return "Could not open that settings page.";
        }
    }
}
