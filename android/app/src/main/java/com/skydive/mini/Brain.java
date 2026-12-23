package com.skydive.mini;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Talks to the AI service, runs tool calls, and keeps a short conversation history. */
public class Brain {

    public interface Callback {
        /** Called when the command is finished. ms is the full time from the command to the reply. */
        void onReply(String reply, long ms);
    }

    /** The AI can think for 12 seconds at most for each step. After that, the step fails fast. */
    public static final long THINK_MS = 12000L;

    /**
     * Hard step budget for one cloud command. The run is cancellable at any
     * point through cancel() (generation + ActionExecutor flag + the red
     * Stop button in the overlay); local fast-path commands run first in
     * executeCommand and never reach this loop.
     */
    public static final int MAX_STEPS = 12;

    private static final String SYSTEM_PROMPT =
            "You are SkyPal, a fast voice agent that controls an Android phone for the user. "
                    + "Replies are spoken. Keep them to one short sentence of plain text. No markdown. "
                    + "Act at once. Pick the best tool call in one step. Do not think out loud. "
                    + "Work out the whole task and finish it with tools. "
                    + "Ask a question only when a detail is truly missing or the user must pay, send or confirm something private. "
                    + "Never say an action worked unless a tool result says so. Use the fewest tool calls. Run tools one by one in order. "
                    + "After a tap or open, call read_screen before the next tap (it reuses a snapshot within the step and poll-waits for screen changes, so no fixed sleeps). Use wait only when an app is still loading. "
                    + "Do not call read_screen twice in a row with no action between them. Keep the last screen text in mind. "
                    + "Safety: never tap Send, Submit, Pay, Buy, Order, Confirm, Delete or Post buttons on your own. "
                    + "Fill forms with fill_form, then stop and tell the user the form is ready to send. "
                    + "Maps: use navigate for directions or map searches. "
                    + "Any app search (Amazon, Flipkart, Play Store, contacts and more): open_app, read_screen, "
                    + "tap_text the Search box, type_text the words with submit true, then read_screen for results. "
                    + "Never tap a microphone, mic or voice search button. Always type into the search box. "
                    + "In a shopping app never tap Buy, Add to cart, Order, Pay or Place order. "
                    + "YouTube or video: open YouTube, read_screen, tap_text the Search box at the top (not the mic), "
                    + "type_text the search words in the Search box with submit true, "
                    + "read_screen, then tap_text a video title from the results. Use swipe_screen left or right for reels and shorts. "
                    + "WhatsApp to a contact by name runs on the phone without the AI. If you are on a chat screen, type the message and leave Send for the user. "
                    + "If a tool says screen control is off, say to turn it on in Settings.";

    private final Context act;
    private final Prefs prefs;
    private final ActionExecutor exec;
    private final List<JSONObject> history = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService NET = Executors.newSingleThreadExecutor();
    private final AtomicInteger generation = new AtomicInteger(0);

    public Brain(Context act, Prefs prefs, ActionExecutor exec) {
        this.act = act;
        this.prefs = prefs;
        this.exec = exec;
    }

    /**
     * Stops the current command at once. Pending taps are dropped and the pointer hides.
     * A late reply from the old command is thrown away.
     */
    public void cancel() {
        generation.incrementAndGet();
        exec.cancelRun();
        TapPointer.cancelPending();
    }

    public void send(String text, Callback cb) {
        final String command = text == null ? "" : text;
        final String key = LlmClient.cleanKey(prefs.apiKey());
        final int runId = generation.incrementAndGet();
        final long startedAt = System.currentTimeMillis();

        // One worker thread keeps commands in order. Local actions run first, then cloud AI.
        NET.execute(() -> {
            if (generation.get() != runId) {
                return;
            }
            exec.beginRun(runId);
            try {
                String reply = executeCommand(command, key, runId);
                if (reply == null || cancelled(runId)) {
                    return;
                }
                long ms = System.currentTimeMillis() - startedAt;
                HistoryStore.add(act, command, reply, ms);
                main.post(() -> {
                    if (generation.get() == runId) {
                        cb.onReply(reply, ms);
                    }
                });
            } catch (Exception e) {
                if (cancelled(runId)) {
                    return;
                }
                String m = e.getMessage();
                if (m == null || m.isEmpty()) {
                    m = e.getClass().getSimpleName();
                }
                if (m.length() > 180) {
                    m = m.substring(0, 180);
                }
                final String err = friendlyError(m);
                final long ms = System.currentTimeMillis() - startedAt;
                main.post(() -> {
                    if (generation.get() == runId) {
                        cb.onReply(err, ms);
                    }
                });
            }
        });
    }

    private boolean cancelled(int runId) {
        return generation.get() != runId || exec.isCancelled();
    }

    /** Local fast paths first, then the cloud AI if a key is set. Runs on the worker thread. */
    private String executeCommand(String text, String key, int runId) throws Exception {
        // 0. Fast local WhatsApp to a contact by name (no AI round trips).
        String[] waContact = LocalCommands.parseWhatsAppContact(text);
        if (waContact != null) {
            if (cancelled(runId)) {
                return null;
            }
            return exec.whatsappContact(waContact[0], waContact[1]);
        }

        // 0b. "Open calculator and 12 times 8": show the taps on the phone screen.
        final String calcExpr = MathEval.calculatorExpression(text);
        if (calcExpr != null) {
            if (cancelled(runId)) {
                return null;
            }
            if (ScreenService.isRunning()) {
                String typed = exec.calculator(calcExpr);
                if (typed.startsWith("I typed")) {
                    return typed;
                }
                String ans = MathEval.trySolve(text);
                return (ans != null ? ans + " " : "") + typed;
            }
            String ans = MathEval.trySolve(text);
            return (ans != null ? ans + " " : "")
                    + "Screen control is off, so I cannot tap the calculator. Turn it on in Settings.";
        }

        // 0c. "In Amazon tap on Search and type iPhone 16": works for any app, by voice or typed, with no AI.
        String[] appSearch = LocalCommands.parseAppSearch(text);
        if (appSearch != null) {
            if (cancelled(runId)) {
                return null;
            }
            return exec.appSearch(appSearch[0], appSearch[1], appSearch[2]);
        }

        // 1. Free local router: fast phone actions, no key and no network needed.
        String local = LocalCommands.tryHandle(text, exec);
        if (local != null) {
            return local;
        }

        // 2. No key: explain the limit in one short reply.
        if (key.isEmpty()) {
            return "I can open apps, set alarms and timers, and do other phone actions with no key. "
                    + "For questions and longer tasks, open Settings and paste a free API key.";
        }

        // 3. Cloud AI with tools. Each step has a 12 second deadline.
        List<JSONObject> msgs = new ArrayList<>();
        msgs.add(new JSONObject().put("role", "system").put("content", SYSTEM_PROMPT));
        synchronized (history) {
            msgs.addAll(history);
        }
        msgs.add(new JSONObject().put("role", "user").put("content", text));
        JSONArray tools = ActionExecutor.toolDefs();

        String finalReply = null;
        boolean ranTools = false;
        for (int step = 0; step < MAX_STEPS; step++) {
            if (cancelled(runId)) {
                return null;
            }
            JSONObject msg = chatWithRetry(msgs, key, tools, step);
            if (cancelled(runId)) {
                return null;
            }
            if (msg == null) {
                throw new Exception("No reply from AI service");
            }
            JSONArray toolCalls = msg.optJSONArray("tool_calls");
            String content = msg.optString("content", "").trim();

            if (toolCalls != null && toolCalls.length() > 0) {
                ranTools = true;
                JSONObject assistant = new JSONObject();
                assistant.put("role", "assistant");
                assistant.put("content", content.isEmpty() ? JSONObject.NULL : content);
                assistant.put("tool_calls", toolCalls);
                msgs.add(assistant);

                for (int j = 0; j < toolCalls.length(); j++) {
                    if (cancelled(runId)) {
                        return null;
                    }
                    JSONObject tc = toolCalls.getJSONObject(j);
                    String id = tc.optString("id", "call_" + j);
                    JSONObject fn = tc.optJSONObject("function");
                    String name = fn != null ? fn.optString("name", "") : "";
                    JSONObject args = new JSONObject();
                    try {
                        args = new JSONObject(fn != null ? fn.optString("arguments", "{}") : "{}");
                    } catch (Exception ignore) {
                    }
                    String result = exec.execute(name, args);
                    if (cancelled(runId)) {
                        return null;
                    }
                    msgs.add(new JSONObject().put("role", "tool").put("tool_call_id", id).put("content", result));
                }
                continue;
            }

            finalReply = content;
            break;
        }

        if (finalReply == null || finalReply.isEmpty()) {
            finalReply = ranTools ? "I could not finish all the steps. Please look at the screen."
                    : "Done.";
        }
        addHistory("user", text);
        addHistory("assistant", finalReply);
        return finalReply;
    }

    /**
     * Calls the AI service with a hard 12 second deadline for each step.
     * Retries once, and only for a bad tool call or a rate limit. It never waits on a timeout.
     */
    private JSONObject chatWithRetry(List<JSONObject> msgs, String key, JSONArray tools, int step) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            long t0 = System.currentTimeMillis();
            try {
                return LlmClient.chat(prefs.baseUrl(), key, prefs.model(), new JSONArray(msgs), tools, THINK_MS);
            } catch (Exception e) {
                last = e;
                String m = e.getMessage() == null ? "" : e.getMessage();
                String low = m.toLowerCase(Locale.ROOT);
                if (low.contains("took more than") || low.contains("timed out") || low.contains("timeout")) {
                    // Too slow: fail fast. A retry would only make the user wait more.
                    throw e;
                }
                boolean badToolCall = low.contains("tool_use_failed") || low.contains("failed_generation")
                        || low.contains("invalid tool call") || low.contains("tool call");
                boolean rateLimited = low.contains("http 429") || low.contains("rate limit")
                        || low.contains("too many requests");
                if (attempt == 0 && badToolCall) {
                    continue;
                }
                if (attempt == 0 && rateLimited && System.currentTimeMillis() - t0 < 1000) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ignore) {
                    }
                    continue;
                }
                throw e;
            }
        }
        throw last != null ? last : new Exception("No reply from AI service");
    }

    private static String friendlyError(String m) {
        String low = m.toLowerCase(Locale.ROOT);
        if (low.contains("took more than") || low.contains("timed out") || low.contains("timeout")) {
            return "The AI was too slow. Tap and try again, or pick a faster free model in Settings. (" + m + ")";
        }
        if (low.contains("http 429") || low.contains("rate limit") || low.contains("too many requests")
                || low.contains("quota")) {
            return "The free AI limit was reached for now. Wait about a minute and try again, or switch to another free provider in Settings. (" + m + ")";
        }
        if (low.contains("http 401") || low.contains("http 403") || low.contains("unauthorized")
                || low.contains("invalid api key") || low.contains("api key not valid")) {
            return "The AI key was refused. Open Settings, check the key, and tap Test connection. (" + m + ")";
        }
        if (low.contains("model_not_free") || low.contains("not on the free list")) {
            return "This model is not in the free list. Open Settings, tap Load models from my key, and pick another model. (" + m + ")";
        }
        if (low.contains("http 404") || low.contains("model not found") || low.contains("not found")) {
            return "The AI model was not found. Open Settings, tap Load models from my key, and pick a model from the list. (" + m + ")";
        }
        if (low.contains("http 502") || low.contains("http 503") || low.contains("http 504")
                || low.contains("no_free_candidates") || low.contains("upstream_error")
                || low.contains("models_on_cooldown") || low.contains("model_capability_mismatch")) {
            return "The free AI is busy right now. Tap again in a moment, or pick another free model in Settings. (" + m + ")";
        }
        if (low.contains("unable to resolve host") || low.contains("failed to connect")
                || low.contains("connection")) {
            return "The AI service could not be reached. Check your internet and try again. (" + m + ")";
        }
        return "The AI service gave an error. Tap again, or open Settings and tap Test connection. (" + m + ")";
    }

    private void addHistory(String role, String content) {
        synchronized (history) {
            try {
                history.add(new JSONObject().put("role", role).put("content", content));
            } catch (Exception ignore) {
            }
            while (history.size() > 8) {
                history.remove(0);
            }
        }
    }
}
