package com.skydive.mini;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Sends a short 16 kHz mono PCM recording to Groq Whisper and returns the text.
 * Whisper large-v3-turbo understands many English accents well. Returns null on any failure,
 * so the caller can fall back to the offline recognizer.
 */
public final class GroqWhisper {

    private static final String TAG = "GroqWhisper";
    private static final String URL_TEXT = "https://api.groq.com/openai/v1/audio/transcriptions";
    private static final String MODEL = "whisper-large-v3-turbo";
    private static final String PROMPT =
            "SkyPal voice commands in English, often with an Indian accent. Words may mix Hindi and "
                    + "English: kholo, chalao, band karo, bhejo, dhundho. Example words: Hey SkyPal, "
                    + "WhatsApp, YouTube, Google Maps, Paytm, PhonePe, Zomato, Swiggy, Instagram, "
                    + "navigate to, set a timer for 10 minutes, open the flashlight, play music.";

    private GroqWhisper() {
    }

    /** pcm is 16-bit little-endian mono at 16 kHz. Returns text, or null on error. */
    public static String transcribe(byte[] pcm, String apiKey, String voiceLang) {
        if (pcm == null || pcm.length < 3200) {
            return null;
        }
        String key = LlmClient.cleanKey(apiKey);
        if (key.isEmpty()) {
            return null;
        }
        byte[] wav = addWavHeader(pcm, 16000);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(URL_TEXT).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            // Short timeouts: a slow network must not freeze the bot. On error the caller
            // uses the offline words, which are ready at the same time.
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(3000);
            conn.setRequestProperty("Authorization", "Bearer " + key);
            String boundary = "----SkyPalBoundary" + System.currentTimeMillis();
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

            ByteArrayOutputStream body = new ByteArrayOutputStream();
            writeField(body, boundary, "model", MODEL);
            writeField(body, boundary, "response_format", "json");
            writeField(body, boundary, "temperature", "0");
            writeField(body, boundary, "prompt", PROMPT);
            String lang = voiceLang == null ? "" : voiceLang.trim().toLowerCase();
            if (lang.startsWith("en")) {
                writeField(body, boundary, "language", "en");
            }
            body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.write("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                    .getBytes(StandardCharsets.UTF_8));
            body.write("Content-Type: audio/wav\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(wav);
            body.write("\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            try (DataOutputStream out = new DataOutputStream(conn.getOutputStream())) {
                out.write(body.toByteArray());
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(is);
            if (code < 200 || code >= 300) {
                Log.e(TAG, "HTTP " + code + ": " + resp);
                return null;
            }
            JSONObject obj = new JSONObject(resp);
            String text = obj.optString("text", "").trim();
            return text.isEmpty() ? null : text;
        } catch (Exception e) {
            Log.e(TAG, "Speech upload failed", e);
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignore) {
                }
            }
        }
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] addWavHeader(byte[] pcm, int sampleRate) {
        int dataLen = pcm.length;
        ByteBuffer b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        b.putInt(36 + dataLen);
        b.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        b.putInt(16);
        b.putShort((short) 1); // PCM
        b.putShort((short) 1); // mono
        b.putInt(sampleRate);
        b.putInt(sampleRate * 2);
        b.putShort((short) 2);
        b.putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII));
        b.putInt(dataLen);
        b.put(pcm);
        return b.array();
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
