package com.skydive.mini;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

/** Small OpenAI-compatible chat client. Works with Groq, Gemini, OpenRouter and custom endpoints. */
public class LlmClient {

    /** Cleans a pasted key: removes spaces, newlines, quotes and a leading "Bearer". */
    public static String cleanKey(String raw) {
        if (raw == null) {
            return "";
        }
        String k = raw.replace("\uFEFF", "").replaceAll("\\s+", "").trim();
        k = stripQuotes(k);
        if (k.toLowerCase(Locale.ROOT).startsWith("bearer")) {
            k = stripQuotes(k.substring(6));
        }
        return k;
    }

    /** Cleans a pasted base URL: removes spaces, trailing slashes and a full /chat/completions suffix. */
    public static String cleanBase(String raw) {
        if (raw == null) {
            return "";
        }
        String b = raw.replaceAll("\\s+", "").trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        String suffix = "/chat/completions";
        if (b.toLowerCase(Locale.ROOT).endsWith(suffix)) {
            b = b.substring(0, b.length() - suffix.length());
        }
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b;
    }

    private static String stripQuotes(String k) {
        while (k.length() >= 2 && ((k.startsWith("\"") && k.endsWith("\""))
                || (k.startsWith("'") && k.endsWith("'")))) {
            k = k.substring(1, k.length() - 1);
        }
        return k;
    }

    /** Chat call with no hard deadline. Used by the connection test in Settings. */
    public static JSONObject chat(String baseUrl, String apiKey, String model, JSONArray messages, JSONArray tools)
            throws Exception {
        return chat(baseUrl, apiKey, model, messages, tools, 0L);
    }

    /**
     * Chat call with an optional hard deadline in milliseconds.
     * When deadlineMs is more than 0, the request is cut off at that time and fails fast,
     * so the assistant never "thinks" for a long time before it acts.
     */
    public static JSONObject chat(String baseUrl, String apiKey, String model, JSONArray messages, JSONArray tools,
                                  long deadlineMs) throws Exception {
        String base = cleanBase(baseUrl);
        if (base.isEmpty()) {
            throw new Exception("No base URL is set in Settings");
        }
        if (model == null || model.trim().isEmpty()) {
            throw new Exception("No model is set in Settings");
        }
        String key = cleanKey(apiKey);
        if (key.isEmpty()) {
            throw new Exception("No API key is set in Settings");
        }

        JSONObject body = new JSONObject();
        String m = model.trim();
        body.put("model", m);
        body.put("messages", messages);
        body.put("temperature", 0.2);
        boolean gptOss = m.toLowerCase(Locale.ROOT).contains("gpt-oss");
        if (base.contains("groq.com") && gptOss) {
            // Low reasoning effort makes gpt-oss answer much faster.
            body.put("reasoning_effort", "low");
        } else {
            // Short replies only, so the answer comes back sooner.
            body.put("max_tokens", 350);
        }
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }

        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        final HttpURLConnection conn = (HttpURLConnection) new URL(base + "/chat/completions").openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        if (deadlineMs > 0) {
            conn.setConnectTimeout((int) Math.min(4000L, deadlineMs));
            conn.setReadTimeout((int) Math.min(20000L, deadlineMs + 2000L));
        } else {
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(30000);
        }
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "SkyPal/2.7 (Android)");
        conn.setRequestProperty("Authorization", "Bearer " + key);
        if (base.contains("openrouter.ai")) {
            conn.setRequestProperty("HTTP-Referer", "https://skydive.local");
            conn.setRequestProperty("X-Title", "SkyPal");
        }

        final AtomicBoolean finished = new AtomicBoolean(false);
        final AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = null;
        if (deadlineMs > 0) {
            watchdog = new Thread(() -> {
                try {
                    Thread.sleep(deadlineMs);
                } catch (InterruptedException e) {
                    return;
                }
                if (!finished.get()) {
                    timedOut.set(true);
                    try {
                        conn.disconnect();
                    } catch (Exception ignore) {
                    }
                }
            }, "SkyLlmDeadline");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        try {
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String text = readAll(is);
            if (timedOut.get()) {
                throw new Exception(tooSlowMessage(deadlineMs));
            }
            if (code < 200 || code >= 300) {
                throw new Exception(errorMessage(code, text));
            }
            JSONObject resp = new JSONObject(text);
            JSONArray choices = resp.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new Exception("Empty reply from the AI service");
            }
            return choices.getJSONObject(0).optJSONObject("message");
        } catch (Exception e) {
            if (timedOut.get()) {
                throw new Exception(tooSlowMessage(deadlineMs));
            }
            throw e;
        } finally {
            finished.set(true);
            if (watchdog != null) {
                watchdog.interrupt();
            }
            try {
                conn.disconnect();
            } catch (Exception ignore) {
            }
        }
    }

    private static String tooSlowMessage(long deadlineMs) {
        long secs = Math.max(1L, Math.round(deadlineMs / 1000.0));
        return "The AI took more than " + secs + " seconds to answer";
    }

    /**
     * Lists the model names that this key can use. Tries the standard OpenAI-style
     * /models endpoint first, then the native Gemini model list.
     */
    public static List<String> listModels(String baseUrl, String apiKey) throws Exception {
        String base = cleanBase(baseUrl);
        String key = cleanKey(apiKey);
        if (base.isEmpty()) {
            throw new Exception("No base URL is set in Settings");
        }
        if (key.isEmpty()) {
            throw new Exception("No API key is set in Settings");
        }
        Exception first = null;
        try {
            List<String> ids = fetchModels(base + "/models", key, base);
            if (!ids.isEmpty()) {
                return ids;
            }
        } catch (Exception e) {
            first = e;
        }
        if (base.contains("generativelanguage.googleapis.com")) {
            try {
                String url = "https://generativelanguage.googleapis.com/v1beta/models?key="
                        + URLEncoder.encode(key, "UTF-8");
                List<String> ids = fetchModels(url, key, null);
                if (!ids.isEmpty()) {
                    return ids;
                }
            } catch (Exception e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        if (first != null) {
            throw first;
        }
        throw new Exception("The provider returned no models");
    }

    private static List<String> fetchModels(String url, String key, String baseForHeaders) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "SkyPal/2.7 (Android)");
        conn.setRequestProperty("Authorization", "Bearer " + key);
        if (baseForHeaders != null && baseForHeaders.contains("openrouter.ai")) {
            conn.setRequestProperty("HTTP-Referer", "https://skydive.local");
            conn.setRequestProperty("X-Title", "SkyPal");
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String text = readAll(is);
        if (code < 200 || code >= 300) {
            throw new Exception(errorMessage(code, text));
        }

        TreeSet<String> ids = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        JSONObject resp = new JSONObject(text);
        JSONArray data = resp.optJSONArray("data");
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                JSONObject m = data.optJSONObject(i);
                if (m == null) {
                    continue;
                }
                String id = m.optString("id", "").trim();
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        }
        JSONArray models = resp.optJSONArray("models");
        if (models != null) {
            for (int i = 0; i < models.length(); i++) {
                JSONObject m = models.optJSONObject(i);
                if (m == null) {
                    continue;
                }
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                if (methods != null) {
                    boolean canChat = false;
                    for (int j = 0; j < methods.length(); j++) {
                        if ("generateContent".equals(methods.optString(j))) {
                            canChat = true;
                            break;
                        }
                    }
                    if (!canChat) {
                        continue;
                    }
                }
                String name = m.optString("name", m.optString("id", "")).trim();
                if (name.startsWith("models/")) {
                    name = name.substring("models/".length());
                }
                if (!name.isEmpty()) {
                    ids.add(name);
                }
            }
        }
        List<String> out = new ArrayList<>(ids);
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    private static String errorMessage(int code, String text) {
        String msg = "HTTP " + code;
        try {
            JSONObject err = new JSONObject(text);
            JSONObject e = err.optJSONObject("error");
            if (e != null) {
                msg = e.optString("message", msg);
            }
        } catch (Exception ignore) {
            if (text != null && !text.isEmpty()) {
                msg += ": " + text.substring(0, Math.min(200, text.length()));
            }
        }
        return msg;
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
