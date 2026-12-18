package com.skydive.mini;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Optional accessibility service. It lets the assistant read the visible text on the screen
 * and tap items. It does nothing until the user turns it on and gives a command.
 */
public class ScreenService extends AccessibilityService {

    public static final String OFF_MSG =
            "Screen control is off. Open Settings, tap Open Accessibility settings, then turn on SkyPal screen control.";

    private static ScreenService instance;
    private Handler mainHandler;

    public static boolean isRunning() {
        return instance != null;
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        mainHandler = new Handler(Looper.getMainLooper());
        instance = this;
    }

    @Override
    public void onDestroy() {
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

    /** Taps the on-screen item with the given text. */
    public static String clickText(String query) {
        ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return "No text was given to tap.";
        }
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

            AccessibilityNodeInfo cur = match;
            for (int i = 0; i < 6 && cur != null; i++) {
                if (cur.isClickable()) {
                    if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return "Tapped \"" + query + "\".";
                    }
                    break;
                }
                cur = cur.getParent();
            }

            Rect r = new Rect();
            match.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) {
                return "Found \"" + query + "\" but could not tap it.";
            }
            Path path = new Path();
            path.moveTo(r.exactCenterX(), r.exactCenterY());
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, 60);
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            boolean ok = s.dispatchGesture(gesture, null, null);
            return ok ? "Tapped \"" + query + "\"." : "Could not tap \"" + query + "\".";
        } catch (Exception e) {
            return "Could not tap: " + e.getMessage();
        }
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

    /**
     * Taps the first on-screen item whose exact text or content description is one of the
     * labels. Used to press calculator keys. Safe to call from a background thread.
     */
    public static boolean tapAny(String... labels) {
        final ScreenService s = instance;
        if (s == null || labels == null) {
            return false;
        }
        final boolean[] done = {false};
        final Runnable work = () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root == null) {
                    return;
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
                    if (match != null && performClick(s, match)) {
                        done[0] = true;
                        return;
                    }
                }
            } catch (Exception ignore) {
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            work.run();
            return done[0];
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return false;
        }
        CountDownLatch latch = new CountDownLatch(1);
        h.post(() -> {
            try {
                work.run();
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignore) {
        }
        return done[0];
    }

    private static boolean performClick(ScreenService s, AccessibilityNodeInfo match) {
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
                new GestureDescription.StrokeDescription(path, 0, 60);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return s.dispatchGesture(gesture, null, null);
    }

    /**
     * Types text into the text box on the current screen. If fieldHint is not empty, first taps
     * the text box or button that matches the hint (for example "Search" or "Message").
     * If submit is true, presses the keyboard enter/search action after typing.
     */
    public static String typeText(String text, String fieldHint, boolean submit) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        if (text == null || text.isEmpty()) {
            return "No text was given to type.";
        }
        final String[] result = {null};
        final CountDownLatch latch = new CountDownLatch(1);
        final Runnable work = () -> {
            try {
                result[0] = doType(s, text, fieldHint, submit);
            } catch (Exception e) {
                result[0] = "Could not type: " + e.getMessage();
            } finally {
                latch.countDown();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            work.run();
            return result[0];
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        h.post(work);
        try {
            latch.await(7, TimeUnit.SECONDS);
        } catch (InterruptedException ignore) {
        }
        return result[0] != null ? result[0] : "Typing took too long. Try again.";
    }

    private static String doType(ScreenService s, String text, String fieldHint, boolean submit) {
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null) {
            return "I cannot see the screen right now.";
        }
        String hint = fieldHint == null ? "" : fieldHint.trim().toLowerCase(Locale.ROOT);
        if (!hint.isEmpty()) {
            AccessibilityNodeInfo field = findField(root, hint);
            if (field != null) {
                performClick(s, field);
                try {
                    Thread.sleep(550);
                } catch (InterruptedException ignore) {
                }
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
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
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

    private static AccessibilityNodeInfo findField(AccessibilityNodeInfo node, String q, int depth) {
        if (node == null || depth > 40) {
            return null;
        }
        String t = node.getText() == null ? "" : node.getText().toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        String d = node.getContentDescription() == null ? "" : node.getContentDescription().toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        String h = "";
        try {
            h = node.getHintText() == null ? "" : node.getHintText().toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        } catch (Exception ignore) {
        }
        if (t.equals(q) || d.equals(q) || h.equals(q)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findField(node.getChild(i), q, depth + 1);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo findField(AccessibilityNodeInfo root, String q) {
        AccessibilityNodeInfo exact = findField(root, q, 0);
        if (exact != null) {
            return exact;
        }
        AccessibilityNodeInfo loose = find(root, q, 0, false);
        return loose != null ? loose : null;
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth, AccessibilityNodeInfo[] first, boolean wantFocused) {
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

    /** Scrolls the current screen up or down. "down" shows more content below. */
    public static String scroll(String direction) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        final boolean forward = direction == null || !direction.trim().equalsIgnoreCase("up");
        final String[] result = {null};
        final CountDownLatch latch = new CountDownLatch(1);
        final Runnable work = () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root == null) {
                    result[0] = "I cannot see the screen right now.";
                    return;
                }
                AccessibilityNodeInfo target = forward
                        ? findScrollable(root, 0, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        : findScrollable(root, 0, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                if (target == null) {
                    result[0] = "Nothing on this screen can be scrolled.";
                    return;
                }
                boolean ok = target.performAction(forward
                        ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                result[0] = ok ? "Scrolled " + (forward ? "down" : "up") + "."
                        : "Could not scroll the screen.";
            } catch (Exception e) {
                result[0] = "Could not scroll: " + e.getMessage();
            } finally {
                latch.countDown();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            work.run();
            return result[0];
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        h.post(work);
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException ignore) {
        }
        return result[0] != null ? result[0] : "Scrolling took too long.";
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
    public static String swipe(String direction) {
        final ScreenService s = instance;
        if (s == null) {
            return OFF_MSG;
        }
        String d = direction == null ? "" : direction.trim().toLowerCase(Locale.ROOT);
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
        final String[] result = {null};
        final CountDownLatch latch = new CountDownLatch(1);
        Runnable work = () -> {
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
                        new GestureDescription.StrokeDescription(path, 0, 220);
                GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
                boolean ok = s.dispatchGesture(gesture, null, null);
                result[0] = ok ? "Swiped " + d + "." : "Could not swipe the screen.";
            } catch (Exception e) {
                result[0] = "Could not swipe: " + e.getMessage();
            } finally {
                latch.countDown();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            work.run();
            return result[0];
        }
        Handler h = s.mainHandler;
        if (h == null) {
            return "Screen control is not ready.";
        }
        h.post(work);
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException ignore) {
        }
        return result[0] != null ? result[0] : "Swipe took too long.";
    }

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
        if (Looper.myLooper() == Looper.getMainLooper()) {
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
        } catch (InterruptedException ignore) {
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
        switch (a) {
            case "back":
                code = GLOBAL_ACTION_BACK;
                break;
            case "home":
                code = GLOBAL_ACTION_HOME;
                break;
            case "recents":
                code = GLOBAL_ACTION_RECENTS;
                break;
            case "notifications":
                code = GLOBAL_ACTION_NOTIFICATIONS;
                break;
            default:
                return "Unknown screen action: " + action;
        }
        return s.performGlobalAction(code) ? "Done." : "Could not do that right now.";
    }
}
