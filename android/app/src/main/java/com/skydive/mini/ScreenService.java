package com.skydive.mini;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Optional accessibility service. It lets the assistant read the visible text on the screen
 * and tap items. It does nothing until the user turns it on and gives a command.
 *
 * Every tap, type, scroll and swipe also moves the pearl pointer, so the user can see
 * where SkyPal is working. The pointer rides in the accessibility overlay and takes no input.
 */
public class ScreenService extends AccessibilityService {

    public static final String OFF_MSG =
            "Screen control is off. Open Settings, tap Open Accessibility settings, then turn on SkyPal screen control.";

    private static ScreenService instance;
    private Handler mainHandler;
    /** Last screen text snapshot, reused briefly within one step (2.13). */
    private static volatile String cachedScreenText;
    private static volatile long cachedScreenTextAtMs;
    private static int screenWidth = 1080;
    private static int screenHeight = 1920;

    public static boolean isRunning() {
        return instance != null;
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        mainHandler = new Handler(Looper.getMainLooper());
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenWidth = Math.max(1, dm.widthPixels);
        screenHeight = Math.max(1, dm.heightPixels);
        instance = this;
        TapPointer.attach(this);
    }

    @Override
    public void onDestroy() {
        TapPointer.detach();
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No passive reading of events. The service only reads the screen on a user command.
    }

    @Override
    public void onInterrupt() {
    }

    private static boolean onMain() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private static String errorText(Throwable t) {
        String m = t == null ? null : t.getMessage();
        return m == null || m.isEmpty() ? "unknown error" : m;
    }

    private static String awaitResult(CountDownLatch latch, String[] result, long ms, String timeoutMsg) {
        try {
            if (!latch.await(ms, TimeUnit.MILLISECONDS)) {
                return timeoutMsg;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Stopped.";
        }
        return result[0] != null ? result[0] : timeoutMsg;
    }

    private static String runOnMainString(ScreenService s, Callable<String> work,
                                          long timeoutMs, String timeoutMsg) {
        if (s.mainHandler == null) {
            return "Screen control is not ready.";
        }
        if (onMain()) {
            try {
                return work.call();
            } catch (Throwable t) {
                return "Could not use the screen: " + errorText(t);
            }
        }
        final String[] out = {null};
        final CountDownLatch latch = new CountDownLatch(1);
        boolean posted = s.mainHandler.post(() -> {
            try {
                out[0] = work.call();
            } catch (Throwable t) {
                out[0] = "Could not use the screen: " + errorText(t);
            } finally {
                latch.countDown();
            }
        });
        if (!posted) {
            return "Screen control is not ready.";
        }
        return awaitResult(latch, out, timeoutMs, timeoutMsg);
    }

    /** Returns the visible text of the active window, or null when the service is off. */
    public static String getScreenText() {
        ScreenService s = instance;
        if (s == null) {
            return null;
        }
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                return "I cannot see the screen right now.";
            }
            StringBuilder sb = new StringBuilder();
            Set<String> seen = new HashSet<>();
            collect(root, sb, seen, new int[]{0}, 0);
            if (sb.length() == 0) {
                return "The screen has no readable text.";
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "Could not read the screen: " + e.getMessage();
        }
    }

    /**
     * Screen text with a short-lived cache. Brain steps read the screen right
     * after an action; reusing the snapshot for a few hundred ms avoids a
     * second tree walk, while maxAgeMs <= 0 always takes a fresh snapshot.
     */
    public static String getScreenTextCached(long maxAgeMs) {
        String cached = cachedScreenText;
        if (maxAgeMs > 0 && cached != null
                && SystemClock.uptimeMillis() - cachedScreenTextAtMs <= maxAgeMs) {
            return cached;
        }
        String fresh = getScreenText();
        cachedScreenText = fresh;
        cachedScreenTextAtMs = SystemClock.uptimeMillis();
        return fresh;
    }

    /**
     * Polls until the visible screen text changes from right now, or the
     * timeout passes. Replaces fixed sleeps after taps: fast apps continue
     * at once, slow ones still get the full budget. Returns true on change.
     */
    public static boolean waitForScreenChange(long timeoutMs) {
        if (instance == null) {
            return false;
        }
        String baseline = getScreenTextCached(0);
        long end = SystemClock.uptimeMillis() + Math.max(0L, timeoutMs);
        while (true) {
            String now = getScreenTextCached(0);
            if (now == null ? baseline != null : !now.equals(baseline)) {
                return true;
            }
            if (SystemClock.uptimeMillis() >= end) {
                return false;
            }
            try {
                Thread.sleep(80L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static void collect(AccessibilityNodeInfo node, StringBuilder sb, Set<String> seen, int[] count, int depth) {
        if (node == null || depth > 40 || count[0] > 700 || sb.length() > 3000) {
            return;
        }
        count[0]++;
        addText(sb, seen, node.getText());
        addText(sb, seen, node.getContentDescription());
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collect(child, sb, seen, count, depth + 1);
            }
        }
    }

    private static void addText(StringBuilder sb, Set<String> seen, CharSequence cs) {
        if (cs == null) {
            return;
        }
        String s = cs.toString().replaceAll("\\s+", " ").trim();
        if (s.isEmpty() || s.length() > 300) {
            return;
        }
        if (seen.add(s)) {
            sb.append(s).append('\n');
        }
    }

    /** Taps the on-screen item with the given text. The pearl pointer shows the spot. */
    public static String clickText(final String query) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        final String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return "No text was given to tap.";
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        if (onMain()) {
            return clickTextImmediate(s, query, q);
        }
        final String[] result = {"The tap was stopped."};
        final CountDownLatch latch = new CountDownLatch(1);
        h.post(() -> startClickText(s, query, q, result, latch));
        return awaitResult(latch, result, 6000L, "The tap took too long. Try again.");
    }

    private static void startClickText(final ScreenService s, final String query, final String q,
                                       final String[] result, final CountDownLatch latch) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                result[0] = "I cannot see the screen right now.";
                latch.countDown();
                return;
            }
            AccessibilityNodeInfo match = find(root, q, 0, true);
            if (match == null) {
                match = find(root, q, 0, false);
            }
            if (match == null) {
                result[0] = "Could not find \"" + query + "\" on the screen.";
                latch.countDown();
                return;
            }
            AccessibilityNodeInfo aim = clickableTarget(match);
            Rect r = new Rect();
            aim.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) {
                result[0] = "Found \"" + query + "\" but could not tap it.";
                latch.countDown();
                return;
            }
            final AccessibilityNodeInfo node = match;
            final String okMsg = "Tapped \"" + query + "\".";
            final String badMsg = "Could not tap \"" + query + "\".";
            TapPointer.tap(r.exactCenterX(), r.exactCenterY(), "Tap \"" + query + "\"",
                    () -> result[0] = performClickNow(s, node) ? okMsg : badMsg,
                    latch::countDown);
        } catch (Throwable t) {
            result[0] = "Could not tap: " + errorText(t);
            latch.countDown();
        }
    }

    private static String clickTextImmediate(ScreenService s, String query, String q) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                return "I cannot see the screen right now.";
            }
            AccessibilityNodeInfo match = find(root, q, 0, true);
            if (match == null) {
                match = find(root, q, 0, false);
            }
            if (match == null) {
                return "Could not find \"" + query + "\" on the screen.";
            }
            AccessibilityNodeInfo aim = clickableTarget(match);
            Rect r = new Rect();
            aim.getBoundsInScreen(r);
            boolean ok = performClickNow(s, match);
            if (ok && r.width() > 0 && r.height() > 0) {
                TapPointer.showAt(TapPointer.TAP, r.exactCenterX(), r.exactCenterY(),
                        "Tap \"" + query + "\"");
            }
            return ok ? "Tapped \"" + query + "\"." : "Could not tap \"" + query + "\".";
        } catch (Exception e) {
            return "Could not tap: " + e.getMessage();
        }
    }

    private static AccessibilityNodeInfo clickableTarget(AccessibilityNodeInfo match) {
        AccessibilityNodeInfo cur = match;
        for (int i = 0; i < 6 && cur != null; i++) {
            if (cur.isClickable()) {
                return cur;
            }
            cur = cur.getParent();
        }
        return match;
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String q, int depth, boolean exact) {
        if (node == null || depth > 40) {
            return null;
        }
        if (matches(node, q, exact)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            AccessibilityNodeInfo r = find(child, q, depth + 1, exact);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static boolean matches(AccessibilityNodeInfo n, String q, boolean exact) {
        String t = n.getText() == null ? "" : n.getText().toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        if (exact) {
            return t.equals(q) || d.equals(q);
        }
        return t.contains(q) || d.contains(q);
    }

    private static boolean performClickNow(ScreenService s, AccessibilityNodeInfo match) {
        AccessibilityNodeInfo cur = match;
        for (int i = 0; i < 6 && cur != null; i++) {
            if (cur.isClickable()) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                break;
            }
            cur = cur.getParent();
        }
        Rect r = new Rect();
        match.getBoundsInScreen(r);
        if (r.width() <= 0 || r.height() <= 0) {
            return false;
        }
        Path path = new Path();
        path.moveTo(r.exactCenterX(), r.exactCenterY());
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, 55);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return s.dispatchGesture(gesture, null, null);
    }

    /**
     * Taps the first on-screen item whose exact text or content description is one of the
     * labels. Used to press calculator keys and search fields. Safe to call from any thread.
     */
    public static boolean tapAny(final String... labels) {
        final ScreenService s = instance;
        if (s == null || labels == null) {
            return false;
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return false;
        }
        if (onMain()) {
            return tapAnyImmediate(s, labels);
        }
        final boolean[] out = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        h.post(() -> startTapAny(s, labels, out, latch));
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out[0];
    }

    private static boolean tapAnyImmediate(ScreenService s, String... labels) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                return false;
            }
            for (String label : labels) {
                if (label == null) {
                    continue;
                }
                String q = label.trim().toLowerCase(Locale.ROOT);
                if (q.isEmpty()) {
                    continue;
                }
                AccessibilityNodeInfo match = find(root, q, 0, true);
                if (match != null && !isVoiceNode(match) && performClickNow(s, match)) {
                    return true;
                }
            }
        } catch (Exception ignore) {
        }
        return false;
    }

    private static void startTapAny(final ScreenService s, final String[] labels,
                                    final boolean[] out, final CountDownLatch latch) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                latch.countDown();
                return;
            }
            for (String label : labels) {
                if (label == null) {
                    continue;
                }
                final String q = label.trim().toLowerCase(Locale.ROOT);
                if (q.isEmpty()) {
                    continue;
                }
                AccessibilityNodeInfo match = find(root, q, 0, true);
                if (match == null || isVoiceNode(match)) {
                    continue;
                }
                AccessibilityNodeInfo aim = clickableTarget(match);
                Rect r = new Rect();
                aim.getBoundsInScreen(r);
                if (r.width() <= 0 || r.height() <= 0) {
                    continue;
                }
                final AccessibilityNodeInfo node = match;
                final String text = label;
                TapPointer.tap(r.exactCenterX(), r.exactCenterY(), "Tap " + text,
                        () -> out[0] = performClickNow(s, node),
                        latch::countDown);
                return;
            }
        } catch (Throwable ignore) {
        }
        latch.countDown();
    }

    // ---------- Typing ----------

    /**
     * Types text into the text box on the current screen. If fieldHint is not empty, first
     * taps the box or button that matches the hint (for example "Search" or "Message").
     * If submit is true, presses the keyboard enter/search action after typing.
     */
    public static String typeText(final String text, final String fieldHint, final boolean submit) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        if (text == null || text.isEmpty()) {
            return "No text was given to type.";
        }
        if (onMain()) {
            return typeTextImmediate(s, text, fieldHint, submit);
        }
        final String hint = fieldHint == null ? "" : fieldHint.trim().toLowerCase(Locale.ROOT);
        if (!hint.isEmpty()) {
            // If a text box is already on screen, the tap is just a focus step. Do not wait long.
            final boolean hadBox = hasEditable();
            final CountDownLatch tapped = new CountDownLatch(1);
            String stage = runOnMainString(s, () -> scheduleFieldTap(s, hint, tapped),
                    2000L, "Could not tap the field in time.");
            if ("TAPPED".equals(stage)) {
                try {
                    tapped.await(1400L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "Stopped.";
                }
                // Wait only as long as the page needs. It returns at once if the box is ready.
                waitForEditable(hadBox ? 450L : 1100L);
            }
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        final String[] result = {"The typing was stopped."};
        final CountDownLatch typed = new CountDownLatch(1);
        h.post(() -> startType(s, text, submit, result, typed));
        return awaitResult(typed, result, 6500L, "Typing took too long. Try again.");
    }

    private static String scheduleFieldTap(final ScreenService s, String hint, CountDownLatch tapped) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                return "NO_FIELD";
            }
            AccessibilityNodeInfo field = findField(root, hint);
            if (field == null) {
                return "NO_FIELD";
            }
            AccessibilityNodeInfo aim = clickableTarget(field);
            Rect r = new Rect();
            aim.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) {
                return "NO_FIELD";
            }
            final AccessibilityNodeInfo node = field;
            TapPointer.tap(r.exactCenterX(), r.exactCenterY(), "Tap " + hint,
                    () -> performClickNow(s, node), tapped::countDown);
            return "TAPPED";
        } catch (Throwable t) {
            return "NO_FIELD";
        }
    }

    private static void startType(final ScreenService s, final String text, final boolean submit,
                                  final String[] result, final CountDownLatch latch) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                result[0] = "I cannot see the screen right now.";
                latch.countDown();
                return;
            }
            final AccessibilityNodeInfo target = findEditable(root);
            if (target == null) {
                result[0] = "I could not find a text box on the screen.";
                latch.countDown();
                return;
            }
            Rect r = new Rect();
            target.getBoundsInScreen(r);
            String show = text.length() > 26 ? text.substring(0, 25).trim() + "…" : text;
            String label = "Typing \"" + show + "\"" + (submit ? " + Enter" : "");
            if (r.width() > 0 && r.height() > 0) {
                TapPointer.run(TapPointer.TYPE, r.exactCenterX(), r.exactCenterY(), label,
                        () -> result[0] = writeText(target, text, submit),
                        latch::countDown);
            } else {
                result[0] = writeText(target, text, submit);
                latch.countDown();
            }
        } catch (Throwable t) {
            result[0] = "Could not type: " + errorText(t);
            latch.countDown();
        }
    }

    private static String writeText(AccessibilityNodeInfo target, String text, boolean submit) {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        try {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        } catch (Exception ignore) {
        }
        boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        if (!ok) {
            return "I found the text box, but I could not type in it.";
        }
        if (!submit) {
            return "Typed the text.";
        }
        boolean sent = false;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                sent = target.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            } catch (Exception ignore) {
            }
        }
        return sent ? "Typed the text and pressed enter."
                : "Typed the text, but pressing enter did not work. Tap the Search or Send button next.";
    }

    private static String typeTextImmediate(ScreenService s, String text, String fieldHint, boolean submit) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                return "I cannot see the screen right now.";
            }
            String hint = fieldHint == null ? "" : fieldHint.trim().toLowerCase(Locale.ROOT);
            if (!hint.isEmpty()) {
                AccessibilityNodeInfo field = findField(root, hint);
                if (field != null) {
                    performClickNow(s, field);
                    root = s.getRootInActiveWindow();
                    if (root == null) {
                        return "I cannot see the screen right now.";
                    }
                }
            }
            AccessibilityNodeInfo target = findEditable(root);
            if (target == null) {
                return "I could not find a text box on the screen.";
            }
            return writeText(target, text, submit);
        } catch (Exception e) {
            return "Could not type: " + e.getMessage();
        }
    }

    /** True when the given app is the window on screen. */
    public static boolean isAppOnScreen(String packageName) {
        ScreenService s = instance;
        if (s == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        return isAppOnScreen(s, packageName);
    }

    private static boolean isAppOnScreen(ScreenService s, String packageName) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            return root != null && packageName.equals(root.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Waits for a newly opened app to come to the front. This stops SkyPal from acting on
     * the old screen while the new app is still loading. Returns as soon as the app is ready.
     */
    public static boolean waitForApp(String packageName, long timeoutMs) {
        final ScreenService s = instance;
        if (s == null || s.mainHandler == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        if (onMain()) {
            return isAppOnScreen(s, packageName);
        }
        long end = SystemClock.uptimeMillis() + Math.max(0L, timeoutMs);
        while (true) {
            String v = runOnMainString(s, () -> isAppOnScreen(s, packageName) ? "1" : "0", 700L, "0");
            if ("1".equals(v)) {
                return true;
            }
            if (SystemClock.uptimeMillis() >= end) {
                return false;
            }
            try {
                Thread.sleep(70L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** True when the current screen has a visible text box. */
    public static boolean hasEditable() {
        ScreenService s = instance;
        if (s == null) {
            return false;
        }
        return hasEditable(s);
    }

    private static boolean hasEditable(ScreenService s) {
        try {
            return findEditable(s.getRootInActiveWindow()) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Waits until a text box is ready, checking often. This replaces long fixed sleeps
     * after an app opens, so the next step starts as soon as the screen is usable.
     */
    public static boolean waitForEditable(long timeoutMs) {
        final ScreenService s = instance;
        if (s == null || s.mainHandler == null) {
            return false;
        }
        if (onMain()) {
            return hasEditable(s);
        }
        long end = SystemClock.uptimeMillis() + Math.max(0L, timeoutMs);
        while (true) {
            String v = runOnMainString(s, () -> hasEditable(s) ? "1" : "0", 700L, "0");
            if ("1".equals(v)) {
                return true;
            }
            if (SystemClock.uptimeMillis() >= end) {
                return false;
            }
            try {
                Thread.sleep(85L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static String lowerText(CharSequence cs) {
        return cs == null ? "" : cs.toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    private static String viewId(AccessibilityNodeInfo n) {
        try {
            String id = n.getViewIdResourceName();
            return id == null ? "" : id.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private static String hintOf(AccessibilityNodeInfo n) {
        try {
            return lowerText(n.getHintText());
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * True for microphone and voice-search buttons, such as YouTube's "Search with your voice".
     * SkyPal must never tap these when it looks for a search box or other text field.
     */
    private static boolean isVoiceNode(AccessibilityNodeInfo n) {
        if (n == null || n.isEditable()) {
            return false;
        }
        String all = lowerText(n.getText()) + " " + lowerText(n.getContentDescription()) + " "
                + hintOf(n) + " " + viewId(n).replace('_', ' ').replace('/', ' ').replace(':', ' ');
        String[] words = {"voice", "mic", "microphone", "speak", "spoken", "listen", "listening",
                "say", "dictate", "dictation", "audio"};
        for (String w : words) {
            if (all.matches(".*\\b" + w + "\\b.*")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Scores a node as the text field or button for a hint such as "search" or "message".
     * Exact labels and search resource ids score high. Wide bars near the top get a bonus,
     * so a search bar wins over a small icon. Voice buttons always score -1.
     */
    private static int fieldScore(AccessibilityNodeInfo n, String q) {
        if (n == null || isVoiceNode(n)) {
            return -1;
        }
        String t = lowerText(n.getText());
        String d = lowerText(n.getContentDescription());
        String h = hintOf(n);
        String id = viewId(n);
        boolean searchHint = q.equals("search") || q.equals("search box") || q.equals("search bar");
        String idKey = q.replace(' ', '_');
        int score = -1;
        if (t.equals(q) || d.equals(q)) {
            score = 140;
        } else if (searchHint && id.contains("search") && n.isEditable()) {
            score = 135;
        } else if (h.equals(q)) {
            score = 130;
        } else if (searchHint && id.contains("search")) {
            score = 115;
        } else if (!id.isEmpty() && (id.endsWith(":" + idKey) || id.endsWith("/" + idKey)
                || id.endsWith("_" + idKey) || id.contains(idKey))) {
            score = 110;
        } else if (!h.isEmpty() && (h.startsWith(q) || h.contains(q))) {
            score = 100;
        } else if (t.startsWith(q) || d.startsWith(q)) {
            score = 85;
        } else if (t.contains(q) || d.contains(q)) {
            score = 60;
        }
        if (score < 0) {
            return -1;
        }
        if (n.isEditable()) {
            score += 55;
        }
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (r.width() <= 0 || r.height() <= 0) {
            score -= 40;
        } else {
            if (r.width() >= screenWidth * 0.45f) {
                score += 30;
            }
            if (r.exactCenterY() < screenHeight * 0.32f) {
                score += 12;
            }
        }
        if (n.isClickable()) {
            score += 10;
        }
        if (n.isVisibleToUser()) {
            score += 10;
        }
        return score;
    }

    private static AccessibilityNodeInfo findField(AccessibilityNodeInfo node, String q, int depth,
                                                   AccessibilityNodeInfo[] best, int[] bestScore) {
        if (node == null || depth > 40) {
            return best[0];
        }
        int score = fieldScore(node, q);
        if (score > bestScore[0]) {
            bestScore[0] = score;
            best[0] = node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            findField(node.getChild(i), q, depth + 1, best, bestScore);
        }
        return best[0];
    }

    private static AccessibilityNodeInfo findField(AccessibilityNodeInfo root, String q) {
        if (root == null || q == null || q.isEmpty()) {
            return null;
        }
        AccessibilityNodeInfo[] best = {null};
        int[] bestScore = {-1};
        findField(root, q, 0, best, bestScore);
        return bestScore[0] > 0 ? best[0] : null;
    }

    /**
     * Finds the best node for the hint with the scored finder and taps it with the pointer.
     * Use this instead of a blind text match for search boxes and other fields.
     */
    public static boolean tapField(final String hint) {
        final ScreenService s = instance;
        if (s == null || s.mainHandler == null || hint == null || hint.trim().isEmpty()) {
            return false;
        }
        final String q = hint.trim().toLowerCase(Locale.ROOT);
        final boolean[] out = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        s.mainHandler.post(() -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                AccessibilityNodeInfo field = findField(root, q);
                if (field == null) {
                    latch.countDown();
                    return;
                }
                AccessibilityNodeInfo aim = clickableTarget(field);
                Rect r = new Rect();
                aim.getBoundsInScreen(r);
                if (r.width() <= 0 || r.height() <= 0) {
                    latch.countDown();
                    return;
                }
                final AccessibilityNodeInfo node = field;
                TapPointer.tap(r.exactCenterX(), r.exactCenterY(), "Tap " + hint,
                        () -> out[0] = performClickNow(s, node), latch::countDown);
            } catch (Throwable t) {
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out[0];
    }

    /**
     * Taps a wide search bar near the top of the screen by its layout. Many apps, including
     * YouTube, show the search bar there with no exact "Search" label on the bar itself.
     */
    public static boolean tapSearchBar() {
        final ScreenService s = instance;
        if (s == null || s.mainHandler == null) {
            return false;
        }
        final boolean[] out = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        s.mainHandler.post(() -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                AccessibilityNodeInfo bar = findSearchBar(root, 0, new AccessibilityNodeInfo[]{null},
                        new int[]{-1});
                if (bar == null) {
                    latch.countDown();
                    return;
                }
                AccessibilityNodeInfo aim = clickableTarget(bar);
                Rect r = new Rect();
                aim.getBoundsInScreen(r);
                if (r.width() <= 0 || r.height() <= 0) {
                    latch.countDown();
                    return;
                }
                final AccessibilityNodeInfo node = bar;
                TapPointer.tap(r.exactCenterX(), r.exactCenterY(), "Tap Search",
                        () -> out[0] = performClickNow(s, node), latch::countDown);
            } catch (Throwable t) {
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out[0];
    }

    private static AccessibilityNodeInfo findSearchBar(AccessibilityNodeInfo node, int depth,
                                                       AccessibilityNodeInfo[] best, int[] bestScore) {
        if (node == null || depth > 40) {
            return best[0];
        }
        if (!isVoiceNode(node)) {
            String t = lowerText(node.getText());
            String d = lowerText(node.getContentDescription());
            String h = hintOf(node);
            String id = viewId(node);
            boolean looksSearch = id.contains("search") || t.contains("search") || d.contains("search")
                    || h.contains("search");
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            boolean wideTop = r.width() >= screenWidth * 0.38f && r.height() > 0
                    && r.height() < screenHeight * 0.22f
                    && r.exactCenterY() < screenHeight * 0.35f;
            if (looksSearch && wideTop && (node.isClickable() || clickableTarget(node).isClickable())) {
                int score = r.width()
                        - (node.isEditable() ? 0 : 120)
                        + (t.contains("search") || d.contains("search") || h.contains("search") ? 200 : 0)
                        + (id.contains("search") ? 300 : 0)
                        - (int) Math.max(0, r.exactCenterY());
                if (score > bestScore[0]) {
                    bestScore[0] = score;
                    best[0] = node;
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            findSearchBar(node.getChild(i), depth + 1, best, bestScore);
        }
        return best[0];
    }

    /**
     * If a voice-input screen is open (no text box, only "Speak now" or "Listening"), press
     * back so SkyPal can use the real search box. Returns true when it went back.
     */
    public static boolean closeVoiceInput() {
        ScreenService s = instance;
        if (s == null || hasEditable()) {
            return false;
        }
        String text = getScreenText();
        if (text == null) {
            return false;
        }
        String low = text.toLowerCase(Locale.ROOT);
        boolean voice = low.contains("speak now") || low.contains("say what you want")
                || (low.contains("listening") && (low.contains("search") || low.contains("voice")));
        if (!voice) {
            return false;
        }
        boolean ok = s.performGlobalAction(GLOBAL_ACTION_BACK);
        if (ok) {
            // Poll for the search box instead of one fixed sleep.
            waitForEditable(600L);
        }
        return ok;
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth,
                                                      AccessibilityNodeInfo[] first, boolean wantFocused) {
        if (node == null || depth > 40) {
            return null;
        }
        if (node.isEditable() && node.isVisibleToUser()) {
            if (node.isFocused()) {
                return node;
            }
            if (first[0] == null) {
                first[0] = node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditable(node.getChild(i), depth + 1, first, wantFocused);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo root) {
        if (root == null) {
            return null;
        }
        AccessibilityNodeInfo[] first = {null};
        AccessibilityNodeInfo focused = findEditable(root, 0, first, true);
        return focused != null ? focused : first[0];
    }

    // ---------- Scroll and swipe ----------

    /** Scrolls the current screen up or down. "down" shows more content below. */
    public static String scroll(final String direction) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        final boolean forward = direction == null || !direction.trim().equalsIgnoreCase("up");
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        if (onMain()) {
            return scrollImmediate(s, forward);
        }
        final String[] result = {"The scroll was stopped."};
        final CountDownLatch latch = new CountDownLatch(1);
        h.post(() -> startScroll(s, forward, result, latch));
        return awaitResult(latch, result, 6000L, "Scrolling took too long.");
    }

    private static void startScroll(final ScreenService s, final boolean forward,
                                    final String[] result, final CountDownLatch latch) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                result[0] = "I cannot see the screen right now.";
                latch.countDown();
                return;
            }
            final int action = forward
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
            final AccessibilityNodeInfo target = findScrollable(root, 0, action);
            if (target == null) {
                result[0] = "Nothing on this screen can be scrolled.";
                latch.countDown();
                return;
            }
            Rect r = new Rect();
            target.getBoundsInScreen(r);
            final String okMsg = "Scrolled " + (forward ? "down" : "up") + ".";
            Runnable act = () -> result[0] = target.performAction(action) ? okMsg : "Could not scroll the screen.";
            if (r.width() > 0 && r.height() > 0) {
                TapPointer.tap(r.exactCenterX(), r.exactCenterY(),
                        "Scroll " + (forward ? "down" : "up"), act, latch::countDown);
            } else {
                act.run();
                latch.countDown();
            }
        } catch (Throwable t) {
            result[0] = "Could not scroll: " + errorText(t);
            latch.countDown();
        }
    }

    private static String scrollImmediate(ScreenService s, boolean forward) {
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) {
                return "I cannot see the screen right now.";
            }
            AccessibilityNodeInfo target = forward
                    ? findScrollable(root, 0, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    : findScrollable(root, 0, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            if (target == null) {
                return "Nothing on this screen can be scrolled.";
            }
            boolean ok = target.performAction(forward
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            return ok ? "Scrolled " + (forward ? "down" : "up") + "."
                    : "Could not scroll the screen.";
        } catch (Exception e) {
            return "Could not scroll: " + e.getMessage();
        }
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node, int depth, int action) {
        if (node == null || depth > 40) {
            return null;
        }
        if (node.isScrollable() && node.isVisibleToUser()) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findScrollable(node.getChild(i), depth + 1, action);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    /** Swipes the screen. Use left or right for reels, shorts and video feeds. */
    public static String swipe(final String direction) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        final String d = direction == null ? "" : direction.trim().toLowerCase(Locale.ROOT);
        final float dx;
        final float dy;
        switch (d) {
            case "left":
                dx = -1f;
                dy = 0f;
                break;
            case "right":
                dx = 1f;
                dy = 0f;
                break;
            case "up":
                dx = 0f;
                dy = -1f;
                break;
            case "down":
                dx = 0f;
                dy = 1f;
                break;
            default:
                return "Unknown swipe direction: " + direction;
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        if (onMain()) {
            return swipeImmediate(s, d, dx, dy);
        }
        final String[] result = {"The swipe was stopped."};
        final CountDownLatch latch = new CountDownLatch(1);
        h.post(() -> startSwipe(s, d, dx, dy, result, latch));
        return awaitResult(latch, result, 6000L, "Swipe took too long.");
    }

    private static void startSwipe(final ScreenService s, final String d, float dx, float dy,
                                   final String[] result, final CountDownLatch latch) {
        try {
            DisplayMetrics dm = s.getResources().getDisplayMetrics();
            float cx = dm.widthPixels / 2f;
            float cy = dm.heightPixels / 2f;
            float spanX = dm.widthPixels * 0.32f;
            float spanY = dm.heightPixels * 0.28f;
            final float sx = cx - dx * spanX;
            final float sy = cy - dy * spanY;
            final float ex = cx + dx * spanX;
            final float ey = cy + dy * spanY;
            TapPointer.swipe(sx, sy, ex, ey, "Swipe " + d, () -> {
                Path path = new Path();
                path.moveTo(sx, sy);
                path.lineTo(ex, ey);
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, 0, 210);
                GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
                boolean ok = s.dispatchGesture(gesture, null, null);
                result[0] = ok ? "Swiped " + d + "." : "Could not swipe the screen.";
            }, latch::countDown);
        } catch (Throwable t) {
            result[0] = "Could not swipe: " + errorText(t);
            latch.countDown();
        }
    }

    private static String swipeImmediate(ScreenService s, String d, float dx, float dy) {
        try {
            DisplayMetrics dm = s.getResources().getDisplayMetrics();
            float cx = dm.widthPixels / 2f;
            float cy = dm.heightPixels / 2f;
            float spanX = dm.widthPixels * 0.32f;
            float spanY = dm.heightPixels * 0.28f;
            Path path = new Path();
            path.moveTo(cx - dx * spanX, cy - dy * spanY);
            path.lineTo(cx + dx * spanX, cy + dy * spanY);
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, 210);
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            boolean ok = s.dispatchGesture(gesture, null, null);
            return ok ? "Swiped " + d + "." : "Could not swipe the screen.";
        } catch (Exception e) {
            return "Could not swipe: " + e.getMessage();
        }
    }

    // ---------- Forms ----------

    /** Fills visible text boxes on the current screen. It never taps a send or submit button. */
    public static String fillForm(final JSONArray fields) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        if (fields == null || fields.length() == 0) {
            return "No form fields were given.";
        }
        final String[] result = {null};
        final CountDownLatch latch = new CountDownLatch(1);
        Runnable work = () -> {
            try {
                result[0] = doFillForm(s, fields);
            } catch (Exception e) {
                result[0] = "Could not fill the form: " + e.getMessage();
            } finally {
                latch.countDown();
            }
        };
        if (onMain()) {
            work.run();
            return result[0];
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        h.post(work);
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Stopped.";
        }
        return result[0] != null ? result[0] : "Filling the form took too long.";
    }

    private static String doFillForm(ScreenService s, JSONArray fields) {
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null) {
            return "I cannot see the screen right now.";
        }
        List<AccessibilityNodeInfo> boxes = new ArrayList<>();
        collectEditables(root, boxes, 0);
        if (boxes.isEmpty()) {
            return "I could not find any text boxes on the screen.";
        }
        boolean[] used = new boolean[boxes.size()];
        int filled = 0;
        StringBuilder missing = new StringBuilder();
        for (int i = 0; i < fields.length(); i++) {
            JSONObject item = fields.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String label = item.optString("field", "").trim();
            String value = item.optString("value", "");
            AccessibilityNodeInfo target = null;
            for (int b = 0; b < boxes.size(); b++) {
                if (!used[b] && !label.isEmpty() && nodeMatches(boxes.get(b), label)) {
                    target = boxes.get(b);
                    used[b] = true;
                    break;
                }
            }
            if (target == null) {
                for (int b = 0; b < boxes.size(); b++) {
                    if (!used[b]) {
                        target = boxes.get(b);
                        used[b] = true;
                        break;
                    }
                }
            }
            if (target == null) {
                if (missing.length() > 0) {
                    missing.append(", ");
                }
                missing.append(label.isEmpty() ? ("box " + (i + 1)) : label);
                continue;
            }
            Rect r = new Rect();
            target.getBoundsInScreen(r);
            String showLabel = label.isEmpty() ? ("box " + (i + 1)) : label;
            if (r.width() > 0 && r.height() > 0) {
                TapPointer.showAt(TapPointer.TYPE, r.exactCenterX(), r.exactCenterY(), "Fill " + showLabel);
            }
            try {
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            } catch (Exception ignore) {
            }
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
            if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                filled++;
            }
            try {
                Thread.sleep(120);
            } catch (InterruptedException ignore) {
            }
        }
        String msg = "Filled " + filled + " of " + fields.length() + " boxes.";
        if (missing.length() > 0) {
            msg += " No empty box was left for: " + missing + ".";
        }
        return msg + " I did not tap Send, Submit or any final button.";
    }

    private static void collectEditables(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 40 || out.size() > 40) {
            return;
        }
        if (node.isEditable() && node.isVisibleToUser()) {
            out.add(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectEditables(node.getChild(i), out, depth + 1);
        }
    }

    private static boolean nodeMatches(AccessibilityNodeInfo node, String q) {
        String query = q.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        String[] vals = new String[3];
        vals[0] = node.getText() == null ? "" : node.getText().toString();
        vals[1] = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
        try {
            vals[2] = node.getHintText() == null ? "" : node.getHintText().toString();
        } catch (Exception ignore) {
            vals[2] = "";
        }
        for (String v : vals) {
            String n = v.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
            if (!n.isEmpty() && (n.equals(query) || n.contains(query) || query.contains(n))) {
                return true;
            }
        }
        return false;
    }

    /** Runs a global navigation action: back, home, recents or notifications. */
    public static String globalAction(String action) {
        ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        int code;
        String label;
        switch (a) {
            case "back":
                code = GLOBAL_ACTION_BACK;
                label = "Going back";
                break;
            case "home":
                code = GLOBAL_ACTION_HOME;
                label = "Going home";
                break;
            case "recents":
                code = GLOBAL_ACTION_RECENTS;
                label = "Recent apps";
                break;
            case "notifications":
                code = GLOBAL_ACTION_NOTIFICATIONS;
                label = "Opening notifications";
                break;
            default:
                return "Unknown screen action: " + action;
        }
        TapPointer.showAt(TapPointer.OPEN, -1, -1, label);
        return s.performGlobalAction(code) ? "Done." : "Could not do that right now.";
    }
}
