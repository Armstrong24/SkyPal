package com.skydive.mini;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Optional streaming speech-to-text via the Gemini Live API
 * (model gemini-transcribe-live-1, the dedicated transcription model).
 *
 * Protocol (official docs, ai.google.dev/gemini-api/docs/live-api and
 * /docs/live-api/live-transcribe, checked Dec 2026):
 * - WebSocket: wss://generativelanguage.googleapis.com/ws/
 *   google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=KEY
 * - First message: {"setup":{"model":"models/gemini-transcribe-live-1",
 *   "generationConfig":{"responseModalities":["TEXT"]},
 *   "inputAudioTranscription":{"languageCodes":[...]}}}
 *   Server replies {"setupComplete":{}}.
 * - Audio up: {"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000",
 *   "data":BASE64}}} with raw 16-bit little-endian mono PCM at 16 kHz,
 *   about 100 ms per chunk. No WAV header.
 * - Hybrid VAD: when on-phone silence is detected, send
 *   {"realtimeInput":{"audioStreamEnd":true}} for fast finalisation;
 *   server automatic activity detection is the fallback.
 * - Server down: serverContent.interimInputTranscription.text (partials
 *   while talking), serverContent.inputTranscription.text (finalised
 *   segment when speech ends), serverContent.turnComplete (turn done).
 * - Limits: transcribe-live sessions run up to 10 minutes; free tier is
 *   rate-limited and can change (also content may be used to improve
 *   products on the free tier). Paid per-token billing applies beyond it.
 *
 * BYOK only: the API key is the user's own, saved encrypted via Prefs
 * (KeyVault). Nothing is bundled. Any failure is reported to the caller
 * (DeviceStt), which falls back to the phone recogniser / Groq Whisper.
 * Audio leaves the phone only while a command session the user started
 * with a tap is running; the wake-word path never uses this class.
 */
public final class GeminiLiveStt {

    public interface Listener {
        void onReady();

        void onPartial(String text);

        void onTranscribed(String text);

        void onError(String message);

        default void onVoiceLevel(String prompt) {
        }

        default void onMicLevel(AudioLevel.Level level, int segments, float level01, String prompt) {
        }
    }

    private static final String TAG = "GeminiLiveStt";
    static final String MODEL = "gemini-transcribe-live-1";
    static final String WS_BASE = "wss://generativelanguage.googleapis.com/ws/"
            + "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=";

    /** Silence after speech before we ask the server to finalise (~900 ms). */
    static final long END_SILENCE_MS = 900L;
    /** After tap-to-finish, wait at most this long for the final segment. */
    static final long FINAL_WAIT_MS = 2500L;
    /** Setup must complete within this long, else fall back. */
    static final long SETUP_TIMEOUT_MS = 12000L;
    /** Transcribe-live sessions cap at 10 min; stop ours at 9 min. */
    static final long MAX_SESSION_MS = 9L * 60L * 1000L;

    private final Context ctx;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile Listener listener;
    private volatile boolean finished = false;
    private volatile boolean setupDone = false;
    private volatile boolean endSent = false;
    private volatile long startedAtMs = 0L;

    private OkHttpClient client;
    private WebSocket ws;
    private ProcessedAudioRecorder recorder;
    private final AudioLevel.Tracker tracker = new AudioLevel.Tracker(true);
    private final Deque<byte[]> preSetupChunks = new ArrayDeque<>();
    private final StringBuilder finalBuffer = new StringBuilder();
    private volatile String lastInterim = "";
    private long lastLevelSentMs = 0L;

    private final Runnable setupTimeout = () -> {
        if (!finished && !setupDone) {
            fail("Gemini Live did not connect in time. Using the phone recogniser instead.");
        }
    };
    private final Runnable finalTimeout = () -> {
        if (finished) {
            return;
        }
        String text = currentText();
        if (!text.isEmpty()) {
            finishTranscribed(text);
        } else {
            fail("I did not catch that. Using the phone recogniser - tap the mic and try again.");
        }
    };

    public GeminiLiveStt(Context context, Prefs prefs) {
        this.ctx = context.getApplicationContext();
        this.prefs = prefs;
    }

    public boolean isAvailable() {
        String key = prefs.geminiApiKey();
        return key != null && !key.trim().isEmpty();
    }

    public void start(Listener l) {
        String key = prefs.geminiApiKey();
        if (key == null || key.trim().isEmpty()) {
            if (l != null) {
                l.onError("Gemini Live needs your own Gemini API key. Add it in Settings.");
            }
            return;
        }
        listener = l;
        finished = false;
        setupDone = false;
        endSent = false;
        startedAtMs = System.currentTimeMillis();
        synchronized (preSetupChunks) {
            preSetupChunks.clear();
        }
        finalBuffer.setLength(0);
        lastInterim = "";

        client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build();
        Request request = new Request.Builder().url(WS_BASE + key.trim()).build();
        ws = client.newWebSocket(request, wsListener);
        main.postDelayed(setupTimeout, SETUP_TIMEOUT_MS);

        // Mic: processed front-end (echo canceller/AGC/noise suppressor),
        // streaming raw PCM chunks to the socket. No WAV file is written.
        recorder = new ProcessedAudioRecorder();
        recorder.setStreamingMode(true);
        recorder.start(null, new ProcessedAudioRecorder.Listener() {
            @Override
            public void onReady() {
            }

            @Override
            public void onLevel(double rms, AudioLevel.Level level) {
            }

            @Override
            public void onPcm(byte[] data16, int length, double rms) {
                handlePcm(data16, length, rms);
            }

            @Override
            public void onAutoStop() {
                // Streaming mode: GeminiLiveStt owns endpointing.
            }

            @Override
            public void onError(String message) {
                fail("Microphone could not start for Gemini Live.");
            }
        });
        if (recorder != null && !recorder.isRecording()) {
            // createRecord failed synchronously; onError also fires, fail() is idempotent.
            fail("Microphone could not start for Gemini Live.");
        }
    }

    /** Tap-to-finish: ask the server to finalise, then deliver whatever we have. */
    public void stopAndTranscribe() {
        if (finished) {
            return;
        }
        sendAudioStreamEnd();
        main.removeCallbacks(finalTimeout);
        main.postDelayed(finalTimeout, FINAL_WAIT_MS);
    }

    public void cancel() {
        finished = true;
        main.removeCallbacks(setupTimeout);
        main.removeCallbacks(finalTimeout);
        cleanup();
        listener = null;
    }

    // ---------- outgoing audio ----------

    private void handlePcm(byte[] data16, int length, double rms) {
        if (finished) {
            return;
        }
        long now = System.currentTimeMillis();
        AudioLevel.Level level = tracker.update(AudioLevel.rmsToDbFs(rms), now);
        if (now - lastLevelSentMs >= 150) {
            lastLevelSentMs = now;
            Listener l = listener;
            if (l != null) {
                String text = AudioLevel.prompt(level, tracker.segments());
                int segs = tracker.segments();
                float lvl = tracker.level01();
                main.post(() -> {
                    l.onVoiceLevel(text);
                    l.onMicLevel(level, segs, lvl, text);
                });
            }
        }
        if (startedAtMs > 0 && now - startedAtMs >= MAX_SESSION_MS) {
            String text = currentText();
            if (!text.isEmpty()) {
                finishTranscribed(text);
            } else {
                fail("Gemini Live session limit reached. Tap the mic and try again.");
            }
            return;
        }
        // Client VAD (hybrid): ~900 ms of silence after speech -> finalise fast.
        if (setupDone && !endSent && tracker.heardSpeech()
                && now - tracker.lastSpeechMs() >= END_SILENCE_MS) {
            sendAudioStreamEnd();
        }
        byte[] copy = new byte[length];
        System.arraycopy(data16, 0, copy, 0, Math.min(length, data16.length));
        WebSocket socket = ws;
        if (setupDone && socket != null) {
            socket.send(buildAudioJson(Base64.encodeToString(copy, Base64.NO_WRAP)));
        } else {
            synchronized (preSetupChunks) {
                if (preSetupChunks.size() < 300) {
                    preSetupChunks.add(copy);
                }
            }
        }
    }

    private void sendAudioStreamEnd() {
        if (endSent || finished) {
            return;
        }
        endSent = true;
        WebSocket socket = ws;
        if (setupDone && socket != null) {
            socket.send("{\"realtimeInput\":{\"audioStreamEnd\":true}}");
        }
    }

    private void flushPreSetup() {
        WebSocket socket = ws;
        if (socket == null) {
            return;
        }
        synchronized (preSetupChunks) {
            byte[] chunk;
            while ((chunk = preSetupChunks.poll()) != null) {
                socket.send(buildAudioJson(Base64.encodeToString(chunk, Base64.NO_WRAP)));
            }
        }
    }

    // ---------- incoming messages ----------

    private final WebSocketListener wsListener = new WebSocketListener() {
        @Override
        public void onOpen(WebSocket webSocket, Response response) {
            String lang = "";
            try {
                lang = prefs.voiceLang();
            } catch (Exception ignore) {
            }
            webSocket.send(buildSetupJson(lang));
        }

        @Override
        public void onMessage(WebSocket webSocket, String text) {
            handleMessage(text);
        }

        @Override
        public void onMessage(WebSocket webSocket, ByteString bytes) {
            handleMessage(bytes.utf8());
        }

        @Override
        public void onClosing(WebSocket webSocket, int code, String reason) {
            try {
                webSocket.close(1000, null);
            } catch (Exception ignore) {
            }
        }

        @Override
        public void onFailure(WebSocket webSocket, Throwable t, Response response) {
            Log.w(TAG, "Gemini Live socket failed", t);
            if (!finished) {
                fail("Gemini Live connection failed. Using the phone recogniser instead.");
            }
        }
    };

    private void handleMessage(String json) {
        if (json == null || finished) {
            return;
        }
        if (!setupDone && hasSetupComplete(json)) {
            setupDone = true;
            main.removeCallbacks(setupTimeout);
            flushPreSetup();
            Listener l = listener;
            if (l != null) {
                main.post(l::onReady);
            }
            return;
        }
        String interim = extractFieldText(json, "interimInputTranscription");
        if (interim != null && !interim.trim().isEmpty()) {
            lastInterim = interim.trim();
            String preview = appendSegment(finalBuffer.toString(), "");
            String shown = preview.isEmpty() ? lastInterim : preview + " " + lastInterim;
            Listener l = listener;
            if (l != null) {
                main.post(() -> l.onPartial(shown.trim()));
            }
        }
        String segment = extractFieldText(json, "inputTranscription");
        if (segment != null) {
            synchronized (finalBuffer) {
                String merged = appendSegment(finalBuffer.toString(), segment);
                finalBuffer.setLength(0);
                finalBuffer.append(merged);
            }
            lastInterim = "";
        }
        if (hasTurnComplete(json)) {
            String text = currentText();
            if (!text.isEmpty()) {
                finishTranscribed(text);
            }
        }
    }

    private String currentText() {
        String base = finalBuffer.toString().trim();
        if (!base.isEmpty()) {
            return base;
        }
        return lastInterim == null ? "" : lastInterim.trim();
    }

    private void finishTranscribed(String text) {
        if (finished) {
            return;
        }
        finished = true;
        main.removeCallbacks(setupTimeout);
        main.removeCallbacks(finalTimeout);
        Listener l = listener;
        listener = null;
        cleanup();
        if (l != null) {
            String clean = text == null ? "" : text.trim();
            main.post(() -> l.onTranscribed(clean));
        }
    }

    private void fail(String message) {
        if (finished) {
            return;
        }
        finished = true;
        main.removeCallbacks(setupTimeout);
        main.removeCallbacks(finalTimeout);
        Listener l = listener;
        listener = null;
        cleanup();
        if (l != null) {
            main.post(() -> l.onError(message));
        }
    }

    private void cleanup() {
        if (recorder != null) {
            try {
                recorder.cancel();
            } catch (Exception ignore) {
            }
            recorder = null;
        }
        if (ws != null) {
            try {
                ws.close(1000, "done");
            } catch (Exception ignore) {
            }
            ws = null;
        }
        if (client != null) {
            try {
                client.dispatcher().cancelAll();
                client.dispatcher().executorService().shutdown();
            } catch (Exception ignore) {
            }
            client = null;
        }
    }

    // ---------- pure helpers (unit-tested) ----------

    /** Setup message. Empty language = automatic detection ([]). */
    static String buildSetupJson(String languageTag) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"setup\":{\"model\":\"models/").append(MODEL).append("\",");
        sb.append("\"generationConfig\":{\"responseModalities\":[\"TEXT\"]},");
        sb.append("\"inputAudioTranscription\":{\"languageCodes\":");
        String tag = languageTag == null ? "" : languageTag.trim();
        if (tag.isEmpty()) {
            sb.append("[]");
        } else {
            sb.append("[\"").append(tag).append("\"]");
        }
        sb.append(",\"mode\":\"VERBATIM\"}}}");
        return sb.toString();
    }

    static String buildAudioJson(String base64Data) {
        return "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\","
                + "\"data\":\"" + base64Data + "\"}}}";
    }

    static boolean hasSetupComplete(String json) {
        return json != null && json.contains("\"setupComplete\"");
    }

    static boolean hasTurnComplete(String json) {
        if (json == null) {
            return false;
        }
        int idx = json.indexOf("\"turnComplete\"");
        if (idx < 0) {
            return false;
        }
        int colon = json.indexOf(':', idx);
        if (colon < 0) {
            return false;
        }
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        return json.startsWith("true", i);
    }

    /**
     * Extract the "text" string of a transcription field object, e.g.
     * {"serverContent":{"inputTranscription":{"text":"hi","languageCode":"en"}}}
     * Returns null when the field is absent, "" when present but empty.
     * Handles JSON string escapes including \\uXXXX. Pure Java for tests.
     */
    static String extractFieldText(String json, String field) {
        if (json == null || field == null) {
            return null;
        }
        int fIdx = json.indexOf("\"" + field + "\"");
        if (fIdx < 0) {
            return null;
        }
        int tIdx = json.indexOf("\"text\"", fIdx);
        if (tIdx < 0) {
            return null;
        }
        int colon = json.indexOf(':', tIdx);
        if (colon < 0) {
            return null;
        }
        int q1 = json.indexOf('"', colon);
        if (q1 < 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        boolean esc = false;
        for (int i = q1 + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (esc) {
                if (c == 'n') {
                    sb.append('\n');
                } else if (c == 't') {
                    sb.append('\t');
                } else if (c == 'r') {
                    sb.append('\r');
                } else if (c == 'b') {
                    sb.append('\b');
                } else if (c == 'f') {
                    sb.append('\f');
                } else if (c == 'u' && i + 4 < json.length()) {
                    String hex = json.substring(i + 1, i + 5);
                    try {
                        sb.append((char) Integer.parseInt(hex, 16));
                    } catch (NumberFormatException ignore) {
                    }
                    i += 4;
                } else {
                    sb.append(c);
                }
                esc = false;
            } else if (c == '\\') {
                esc = true;
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Append a finalised segment (VERBATIM mode), dropping exact repeats. */
    static String appendSegment(String buffer, String segment) {
        String seg = segment == null ? "" : segment.trim();
        String base = buffer == null ? "" : buffer.trim();
        if (seg.isEmpty()) {
            return base;
        }
        if (base.isEmpty()) {
            return seg;
        }
        if (base.equals(seg) || base.endsWith(seg)) {
            return base;
        }
        return base + " " + seg;
    }
}
