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

/** Talks to the AI service, runs tool calls, and keeps a short conversation history. */
public class Brain {

    public interface Callback {
        void onReply(String reply);
    }

    private static final String SYSTEM_PROMPT =
            "You are SkyPal, a fast voice agent that uses an Android phone like the user does. "
                    + "Replies are spoken. Keep them to one short sentence of plain text. No markdown. "
                    + "The user talks in normal English. Work out the whole task and finish it with tools. "
                    + "Ask a question only when a detail is truly missing or the user must pay or confirm something private. "
                    + "Never say an action worked unless a tool result says so. Use the fewest tool calls. Run tools one by one in order. "
                    + "After a tap or open, call read_screen before the next tap. Use wait only when an app is still loading. "
                    + "Do not call read_screen twice in a row with no action between them. Keep the last screen text in mind. "
                    + "Safety: never tap Send, Submit, Pay, Buy, Order, Confirm, Delete or Post buttons on your own. "
                    + "Fill forms with fill_form, then stop and tell the user the form is ready to send. "
                    + "Maps: use navigate for directions or map searches. "
                    + "YouTube or video: open YouTube, read_screen, type_text the search words in the Search box with submit true, "
                    + "read_screen, then tap_text a video title from the results. Use swipe_screen left or right for reels and shorts. "
                    + "WhatsApp to a contact runs on the phone without the AI. If you are on a chat screen, type the message and leave Send for the user. "
                    + "If a tool says screen control is off, say to turn it on in Settings.";

    private final Context act;
    private final Prefs prefs;
    private final ActionExecutor exec;
    private final List<JSONObject> history = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService NET = Executors.newSingleThreadExecutor();

    public Brain(Context act, Prefs prefs, ActionExecutor exec) {
        this.act = act;
        this.prefs = prefs;
        this.exec = exec;
    }

    public void send(String text, Callback cb) {
        final String key = LlmClient.cleanKey(prefs.apiKey());

        // 0. "Open calculator and 12 times 8": show the taps on the phone screen.
        // Fast local WhatsApp to a contact by name (no AI round trips).
        String[] waContact = LocalCommands.parseWhatsAppContact(text);
        if (waContact != null) {
            NET.execute(() -> {
                String reply = exec.whatsappContact(waContact[0], waContact[1]);
                addHistory("user", text);
                addHistory("assistant", reply);
                final String r = reply;
                main.post(() -> cb.onReply(r));
            });
            return;
        }

        final String calcExpr = MathEval.calculatorExpression(text);
        if (calcExpr != null) {
            NET.execute(() -> {
                String reply;
                if (ScreenService.isRunning()) {
                    String typed = exec.calculator(calcExpr);
                    if (typed.startsWith("I typed")) {
                        reply = typed;
                    } else {
                        String ans = MathEval.trySolve(text);
                        reply = (ans != null ? ans + " " : "") + typed;
                    }
                } else {
                    String ans = MathEval.trySolve(text);
                    reply = (ans != null ? ans + " " : "")
                            + "Screen control is off, so I cannot tap the calculator. Turn it on in Settings.";
                }
                addHistory("user", text);
                addHistory("assistant", reply);
                main.post(() -> cb.onReply(reply));
            });
            return;
        }

        // 1. Free local router: fast phone actions, no key and no network needed.
        String local = LocalCommands.tryHandle(text, exec);
        if (local != null) {
            addHistory("user", text);
            addHistory("assistant", local);
            cb.onReply(local);
            return;
        }

        // 2. No key: explain the limit in one short reply.
        if (key.isEmpty()) {
            cb.onReply("I can open apps, set alarms and timers, and do other phone actions with no key. "
                    + "For questions and longer tasks, open Settings and paste a free API key.");
            return;
        }

        // 3. Cloud AI with tools, on a background thread.
        NET.execute(() -> {
            try {
                List<JSONObject> msgs = new ArrayList<>();
                msgs.add(new JSONObject().put("role", "system").put("content", SYSTEM_PROMPT));
                synchronized (history) {
                    msgs.addAll(history);
                }
                msgs.add(new JSONObject().put("role", "user").put("content", text));
                JSONArray tools = ActionExecutor.toolDefs();

                String finalReply = null;
                boolean ranTools = false;
                for (int step = 0; step < 12; step++) {
                    JSONObject msg = chatWithRetry(msgs, key, tools, step);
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
                final String reply = finalReply;
                main.post(() -> cb.onReply(reply));
            } catch (Exception e) {
                String m = e.getMessage();
                if (m == null || m.isEmpty()) {
                    m = e.getClass().getSimpleName();
                }
                if (m.length() > 180) {
                    m = m.substring(0, 180);
                }
                final String err = friendlyError(m);
                main.post(() -> cb.onReply(err));
            }
        });
    }

    /** Calls the AI service. Retries short failures: rate limits, network drops and bad tool JSON. */
    private JSONObject chatWithRetry(List<JSONObject> msgs, String key, JSONArray tools, int step) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return LlmClient.chat(prefs.baseUrl(), key, prefs.model(), new JSONArray(msgs), tools);
            } catch (Exception e) {
                last = e;
                String m = e.getMessage() == null ? "" : e.getMessage();
                String low = m.toLowerCase(Locale.ROOT);
                boolean badToolCall = low.contains("tool_use_failed") || low.contains("failed_generation")
                        || low.contains("invalid tool call") || low.contains("tool call");
                boolean transientErr = low.contains("http 429") || low.contains("http 500")
                        || low.contains("http 502") || low.contains("http 503") || low.contains("http 504")
                        || low.contains("rate limit") || low.contains("too many requests")
                        || low.contains("timed out") || low.contains("timeout")
                        || low.contains("unable to resolve host") || low.contains("failed to connect")
                        || low.contains("connection reset") || low.contains("connection closed")
                        || low.contains("no reply from ai service") || low.contains("empty reply");
                if (!badToolCall && !transientErr) {
                    throw e;
                }
                if (attempt >= 2) {
                    throw e;
                }
                try {
                    Thread.sleep(attempt == 0 ? 1500 : 3500);
                } catch (InterruptedException ignore) {
                }
            }
        }
        throw last != null ? last : new Exception("No reply from AI service");
    }

    private static String friendlyError(String m) {
        String low = m.toLowerCase(Locale.ROOT);
        if (low.contains("http 429") || low.contains("rate limit") || low.contains("too many requests")
                || low.contains("quota")) {
            return "The free AI limit was reached for now. Wait about a minute and try again, or switch to another free provider in Settings. (" + m + ")";
        }
        if (low.contains("http 401") || low.contains("http 403") || low.contains("unauthorized")
                || low.contains("invalid api key") || low.contains("api key not valid")) {
            return "The AI key was refused. Open Settings, check the key, and tap Test connection. (" + m + ")";
        }
        if (low.contains("http 404") || low.contains("model not found") || low.contains("not found")) {
            return "The AI model was not found. Open Settings and check the model name. (" + m + ")";
        }
        if (low.contains("unable to resolve host") || low.contains("failed to connect")
                || low.contains("timeout") || low.contains("timed out") || low.contains("connection")) {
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
