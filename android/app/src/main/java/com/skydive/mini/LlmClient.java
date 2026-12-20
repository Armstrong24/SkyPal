package com.skydive.mini;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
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
import java.util.concurrent.atomic.AtomicReference;

/** Small OpenAI-compatible chat client. Works with Groq, Gemini, OpenRouter, FreeAI and custom endpoints. */
public class LlmClient {

    private static final String UA = "SkyPal/2.11 (Android)";
    private static final int MAX_PARAM_RETRIES = 6;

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

    /**
     * Cleans a pasted base URL. Adds https:// when the scheme is missing, removes spaces and
     * trailing slashes, removes a full /chat/completions suffix, and fixes common FreeAI URLs.
     */
    public static String cleanBase(String raw) {
        if (raw == null) {
            return "";
        }
        String b = raw.replace("\uFEFF", "").replaceAll("\\s+", "").trim();
        if (b.isEmpty()) {
            return "";
        }
        if (!b.contains("://")) {
            String low = b.toLowerCase(Locale.ROOT);
            if (low.startsWith("localhost") || low.startsWith("127.") || low.startsWith("10.")
                    || low.startsWith("192.168.") || low.startsWith("172.16.")) {
                b = "http://" + b;
            } else {
                b = "https://" + b;
            }
        }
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
        int se = b.indexOf("://");
        if (se <= 0) {
            return b;
        }
        String scheme = b.substring(0, se);
        String rest = b.substring(se + 3);
        int slash = rest.indexOf('/');
        String host = (slash < 0 ? rest : rest.substring(0, slash)).toLowerCase(Locale.ROOT);
        String path = slash < 0 ? "" : rest.substring(slash);
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (isFreeAiHost(host)) {
            scheme = "https";
            if (path.toLowerCase(Locale.ROOT).endsWith("/models")) {
                path = path.substring(0, path.length() - "/models".length());
            }
            if (!path.startsWith("/api/v1")) {
                path = "/api/v1";
            }
        }
        return scheme + "://" + host + path;
    }

    /** Cleans a pasted model name. Keeps exact model IDs from a model list. */
    public static String cleanModel(String raw) {
        if (raw == null) {
            return "";
        }
        String m = raw.replace("\uFEFF", "").trim();
        if (m.isEmpty()) {
            return "";
        }
        String low = m.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String compact = low.replaceAll("[\\s_]+", "-");
        if (compact.matches("(?:subq-)?savant-(?:1[._-]?4|latest)")) {
            return compact.endsWith("latest") ? "subq-savant-latest" : "subq-savant-1.4";
        }
        if (compact.matches("auto-(?:coding|chat|reasoning)-free")) {
            return compact.replaceFirst("^auto-", "auto/").replaceFirst("-free$", ":free");
        }
        return m;
    }

    private static String stripQuotes(String k) {
        while (k.length() >= 2 && ((k.startsWith("\"") && k.endsWith("\""))
                || (k.startsWith("'") && k.endsWith("'")))) {
            k = k.substring(1, k.length() - 1);
        }
        return k;
    }

    private static String hostOf(String base) {
        int se = base.indexOf("://");
        if (se < 0) {
            return "";
        }
        String rest = base.substring(se + 3);
        int slash = rest.indexOf('/');
        return (slash < 0 ? rest : rest.substring(0, slash)).toLowerCase(Locale.ROOT);
    }

    private static boolean isFreeAiHost(String host) {
        return host != null && (host.equals("freeai.com") || host.equals("www.freeai.com")
                || host.endsWith(".freeai.com"));
    }

    private static boolean isFreeAiBase(String base) {
        return isFreeAiHost(hostOf(base));
    }

    private static boolean isSubqModel(String model) {
        String s = model == null ? "" : model.toLowerCase(Locale.ROOT);
        return s.contains("subq") || s.contains("savant");
    }

    /** Returns the base URL plus a backup host for FreeAI when the main host cannot be reached. */
    private static List<String> candidateBases(String base) {
        List<String> out = new ArrayList<>();
        out.add(base);
        if (isFreeAiBase(base)) {
            if (hostOf(base).equals("www.freeai.com")) {
                out.add("https://freeai.com/api/v1");
            } else {
                out.add("https://www.freeai.com/api/v1");
            }
        }
        return out;
    }

    /** Chat call with no hard deadline. Used by the connection test in Settings. */
    public static JSONObject chat(String baseUrl, String apiKey, String model, JSONArray messages, JSONArray tools)
            throws Exception {
        return chat(baseUrl, apiKey, model, messages, tools, 0L);
    }

    /**
     * Chat call with an optional hard deadline in milliseconds.
     * When a model rejects an optional field (for example temperature or tools), the call
     * retries once without that field. This lets every model in the list work.
     */
    public static JSONObject chat(String baseUrl, String apiKey, String model, JSONArray messages, JSONArray tools,
                                  long deadlineMs) throws Exception {
        String base = cleanBase(baseUrl);
        if (base.isEmpty()) {
            throw new Exception("No base URL is set in Settings");
        }
        String m = cleanModel(model);
        if (m.isEmpty()) {
            throw new Exception("No model is set in Settings");
        }
        String key = cleanKey(apiKey);
        if (key.isEmpty()) {
            throw new Exception("No API key is set in Settings");
        }

        final JSONObject body = buildBody(base, m, messages, tools);
        final long deadlineAt = deadlineMs > 0 ? System.currentTimeMillis() + deadlineMs : 0L;
        final AtomicBoolean finished = new AtomicBoolean(false);
        final AtomicBoolean timedOut = new AtomicBoolean(false);
        final AtomicReference<HttpURLConnection> active = new AtomicReference<>();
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
                    disconnect(active.get());
                }
            }, "SkyLlmDeadline");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        try {
            Exception last = null;
            for (int attempt = 0; attempt < MAX_PARAM_RETRIES; attempt++) {
                if (deadlineAt > 0 && System.currentTimeMillis() >= deadlineAt) {
                    throw new Exception(tooSlowMessage(deadlineMs));
                }
                try {
                    return sendChat(base, key, body, deadlineMs, deadlineAt, active, timedOut);
                } catch (ApiException e) {
                    last = e;
                    if (adjustUnsupported(body, e)) {
                        continue;
                    }
                    throw e;
                }
            }
            throw last != null ? last : new Exception("No reply from AI service");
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
            disconnect(active.get());
        }
    }

    private static JSONObject buildBody(String base, String model, JSONArray messages, JSONArray tools)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", messages);
        String low = model.toLowerCase(Locale.ROOT);
        boolean freeAi = isFreeAiBase(base);
        boolean subq = isSubqModel(model);
        if (!freeAi && !subq) {
            body.put("temperature", 0.2);
        }
        if (subq) {
            // Savant fixes temperature at 1 and reasons before it answers. Low effort is fastest.
            body.put("reasoning_effort", "low");
        } else if (base.contains("groq.com") && low.contains("gpt-oss")) {
            body.put("reasoning_effort", "low");
        } else {
            body.put("max_tokens", freeAi ? 800 : 350);
        }
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        return body;
    }

    private static void disconnect(HttpURLConnection conn) {
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Exception ignore) {
            }
        }
    }

    private static JSONObject sendChat(String base, String key, JSONObject body, long deadlineMs, long deadlineAt,
                                       AtomicReference<HttpURLConnection> active, AtomicBoolean timedOut)
            throws Exception {
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        Exception lastNet = null;
        for (String b : candidateBases(base)) {
            try {
                return postWithRedirects(b, key, payload, deadlineMs, deadlineAt, active, timedOut);
            } catch (ApiException e) {
                throw e;
            } catch (IOException e) {
                if (timedOut.get()) {
                    throw new Exception(tooSlowMessage(deadlineMs));
                }
                lastNet = e;
            }
        }
        if (lastNet != null) {
            throw lastNet;
        }
        throw new Exception("Could not reach the AI service");
    }

    private static JSONObject postWithRedirects(String base, String key, byte[] payload, long deadlineMs,
                                                long deadlineAt, AtomicReference<HttpURLConnection> active,
                                                AtomicBoolean timedOut) throws Exception {
        String current = base + "/chat/completions";
        for (int redirects = 0; redirects < 4; redirects++) {
            if (deadlineAt > 0) {
                long rem = deadlineAt - System.currentTimeMillis();
                if (rem <= 0) {
                    throw new Exception(tooSlowMessage(deadlineMs));
                }
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                if (deadlineMs > 0) {
                    long rem = Math.max(1L, deadlineAt - System.currentTimeMillis());
                    conn.setConnectTimeout((int) Math.min(4000L, rem));
                    conn.setReadTimeout((int) Math.min(20000L, rem + 2000L));
                } else {
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(30000);
                }
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Authorization", "Bearer " + key);
                if (base.contains("openrouter.ai")) {
                    conn.setRequestProperty("HTTP-Referer", "https://skydive.local");
                    conn.setRequestProperty("X-Title", "SkyPal");
                }
                active.set(conn);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload);
                }
                int code = conn.getResponseCode();
                if ((code == 307 || code == 308) && conn.getHeaderField("Location") != null) {
                    String loc = conn.getHeaderField("Location");
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String text = readAll(is);
                if (timedOut.get()) {
                    throw new Exception(tooSlowMessage(deadlineMs));
                }
                if (code < 200 || code >= 300) {
                    throw apiError(code, text);
                }
                JSONObject resp = new JSONObject(text);
                JSONArray choices = resp.optJSONArray("choices");
                if (choices == null || choices.length() == 0) {
                    throw new Exception("Empty reply from the AI service");
                }
                JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                if (msg == null) {
                    throw new Exception("Empty reply from the AI service");
                }
                return msg;
            } finally {
                disconnect(conn);
            }
        }
        throw new Exception("Too many redirects from the AI service");
    }

    /** Removes an optional request field that the chosen model does not accept. */
    private static boolean adjustUnsupported(JSONObject body, ApiException e) {
        if (e.status != 400 && e.status != 422 && e.status != 502 && e.status != 503) {
            return false;
        }
        String code = e.errorCode == null ? "" : e.errorCode.toLowerCase(Locale.ROOT);
        String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
        String raw = e.raw == null ? "" : e.raw.toLowerCase(Locale.ROOT);
        String all = code + " " + msg + " " + raw;
        boolean unsupported = code.contains("unsupported") || code.contains("invalid_parameter")
                || code.contains("model_capability_mismatch")
                || all.contains("unsupported") || all.contains("not supported") || all.contains("does not support")
                || all.contains("do not support") || all.contains("not allowed") || all.contains("unknown parameter")
                || all.contains("unrecognized") || all.contains("extra field") || all.contains("fixed at")
                || all.contains("only the default") || all.contains("not permitted") || all.contains("cannot be used")
                || all.contains("capability_mismatch");
        if (!unsupported) {
            return false;
        }
        String p = e.param == null ? "" : e.param.trim().toLowerCase(Locale.ROOT);
        if (p.isEmpty() || !isOptionalParam(p)) {
            if (all.contains("tool_choice")) {
                p = "tool_choice";
            } else if (all.contains("max_completion_tokens")) {
                p = "max_completion_tokens";
            } else if (all.contains("max_tokens")) {
                p = "max_tokens";
            } else if (all.contains("temperature")) {
                p = "temperature";
            } else if (all.contains("reasoning_effort")) {
                p = "reasoning_effort";
            } else if (all.contains("top_p")) {
                p = "top_p";
            } else if (all.contains("tools") || all.contains("tool_use") || all.contains("tool call")
                    || all.contains("function calling") || all.contains("capability_mismatch")) {
                p = "tools";
            }
        }
        switch (p) {
            case "tool_choice":
                if (body.has("tool_choice")) {
                    body.remove("tool_choice");
                    return true;
                }
                return false;
            case "tools":
            case "functions":
            case "function_call": {
                boolean changed = false;
                if (body.has("tool_choice")) {
                    body.remove("tool_choice");
                    changed = true;
                }
                if (body.has("tools")) {
                    body.remove("tools");
                    changed = true;
                }
                return changed;
            }
            case "max_tokens":
                if (body.has("max_tokens")) {
                    int v = body.optInt("max_tokens", 0);
                    body.remove("max_tokens");
                    if (v > 0 && !body.has("max_completion_tokens")) {
                        try {
                            body.put("max_completion_tokens", v);
                        } catch (Exception ignore) {
                        }
                    }
                    return true;
                }
                return false;
            case "max_completion_tokens":
                if (body.has("max_completion_tokens")) {
                    body.remove("max_completion_tokens");
                    return true;
                }
                return false;
            case "temperature":
                if (body.has("temperature")) {
                    body.remove("temperature");
                    return true;
                }
                return false;
            case "reasoning_effort":
                if (body.has("reasoning_effort")) {
                    body.remove("reasoning_effort");
                    return true;
                }
                return false;
            case "top_p":
                if (body.has("top_p")) {
                    body.remove("top_p");
                    return true;
                }
                return false;
            case "response_format":
                if (body.has("response_format")) {
                    body.remove("response_format");
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    private static boolean isOptionalParam(String p) {
        return p.equals("tools") || p.equals("tool_choice") || p.equals("temperature")
                || p.equals("max_tokens") || p.equals("max_completion_tokens")
                || p.equals("reasoning_effort") || p.equals("top_p")
                || p.equals("parallel_tool_calls") || p.equals("response_format");
    }

    private static String tooSlowMessage(long deadlineMs) {
        long secs = Math.max(1L, Math.round(deadlineMs / 1000.0));
        return "The AI took more than " + secs + " seconds to answer";
    }

    /**
     * Lists the chat model names that this key can use. Tries the standard OpenAI-style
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
            List<String> ids = fetchModelsWithFallback(base + "/models", key, base);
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
                List<String> ids = fetchModelsWithFallback(url, key, null);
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
        throw new Exception("The provider returned no chat models");
    }

    private static List<String> fetchModelsWithFallback(String url, String key, String baseForHeaders)
            throws Exception {
        List<String> urls = new ArrayList<>();
        urls.add(url);
        if (baseForHeaders != null && isFreeAiBase(baseForHeaders)) {
            String alt;
            if (url.contains("://www.freeai.com")) {
                alt = url.replace("://www.freeai.com", "://freeai.com");
            } else {
                alt = url.replace("://freeai.com", "://www.freeai.com");
            }
            if (!alt.equals(url)) {
                urls.add(alt);
            }
        }
        Exception last = null;
        for (String u : urls) {
            try {
                return fetchModels(u, key, baseForHeaders);
            } catch (ApiException e) {
                throw e;
            } catch (IOException e) {
                last = e;
            }
        }
        if (last != null) {
            throw last;
        }
        throw new Exception("Could not reach the AI service");
    }

    private static List<String> fetchModels(String url, String key, String baseForHeaders) throws Exception {
        String current = url;
        for (int redirects = 0; redirects < 4; redirects++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Authorization", "Bearer " + key);
                if (baseForHeaders != null && baseForHeaders.contains("openrouter.ai")) {
                    conn.setRequestProperty("HTTP-Referer", "https://skydive.local");
                    conn.setRequestProperty("X-Title", "SkyPal");
                }
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc != null && !loc.isEmpty()) {
                        current = new URL(new URL(current), loc).toString();
                        continue;
                    }
                }
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String text = readAll(is);
                if (code < 200 || code >= 300) {
                    throw apiError(code, text);
                }
                return parseModelList(text);
            } finally {
                disconnect(conn);
            }
        }
        throw new Exception("Too many redirects from the AI service");
    }

    private static List<String> parseModelList(String text) throws Exception {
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
                if (!id.isEmpty() && isChatModel(id)) {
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
                if (!name.isEmpty() && isChatModel(name)) {
                    ids.add(name);
                }
            }
        }
        List<String> out = new ArrayList<>(ids);
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** Hides speech, image, embedding and safety models that cannot answer a normal chat request. */
    private static boolean isChatModel(String id) {
        String s = id.toLowerCase(Locale.ROOT);
        String[] bad = {
                "whisper", "tts", "text-to-speech", "transcribe", "speech", "playai",
                "embedding", "text-embedding", "/embed", "-embed", "-embed-", "embed-",
                "rerank", "moderation", "dall-e", "gpt-image", "imagen",
                "stable-diffusion", "sdxl", "llama-guard", "guard-3", "guard-4",
                "realtime", "audio-preview", "audio-transcribe", "-audio", "audio-"
        };
        for (String b : bad) {
            if (s.contains(b)) {
                return false;
            }
        }
        if (s.endsWith("-image") || s.contains("-image-")) {
            return false;
        }
        if (s.startsWith("veo-") || s.startsWith("sora-") || s.startsWith("img-")) {
            return false;
        }
        return true;
    }

    private static ApiException apiError(int code, String text) {
        String msg = "HTTP " + code;
        String errCode = "";
        String param = "";
        String reason = "";
        String detail = "";
        try {
            JSONObject err = new JSONObject(text);
            JSONObject e = err.optJSONObject("error");
            if (e != null) {
                detail = e.optString("message", "").trim();
                errCode = e.optString("code", "").trim();
                param = e.optString("param", "").trim();
                reason = e.optString("reason", "").trim();
                if (errCode.isEmpty()) {
                    errCode = e.optString("type", "").trim();
                }
            }
        } catch (Exception ignore) {
            if (text != null && !text.trim().isEmpty()) {
                String t = text.trim().replaceAll("\\s+", " ");
                detail = t.substring(0, Math.min(200, t.length()));
            }
        }
        String full = msg;
        if (!detail.isEmpty()) {
            full += ": " + detail;
        } else if (!reason.isEmpty()) {
            full += ": " + reason;
        }
        if (!errCode.isEmpty() && !full.toLowerCase(Locale.ROOT).contains(errCode.toLowerCase(Locale.ROOT))) {
            full += " [" + errCode + "]";
        }
        return new ApiException(code, full, errCode, param, text, reason);
    }

    private static class ApiException extends Exception {
        final int status;
        final String errorCode;
        final String param;
        final String raw;
        final String reason;

        ApiException(int status, String message, String errorCode, String param, String raw, String reason) {
            super(message);
            this.status = status;
            this.errorCode = errorCode;
            this.param = param;
            this.raw = raw;
            this.reason = reason;
        }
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
