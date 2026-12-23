package com.skydive.mini;

import android.content.Context;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Optional cloud speech-to-text using Groq Whisper. It records audio locally, then uploads
 * it to the Groq Whisper endpoint and returns the transcript. This avoids the phone's
 * built-in speech service, which often fails with "needs network" or background noise.
 *
 * The recorder prefers {@link ProcessedAudioRecorder} (16 kHz WAV with echo
 * cancellation, gain control, noise suppression and voice-activity ending)
 * when the user has saved their own Groq key (BYOK; no key is bundled). If
 * that front-end cannot start, MediaRecorder AAC is used as before.
 */
public class CloudStt {

    public interface Listener {
        void onReady();
        void onTranscribed(String text);
        void onError(String message);

        /** Mic level state for the UI, e.g. AudioLevel.prompt(...) text. */
        default void onVoiceLevel(String prompt) {
        }

        default void onMicLevel(AudioLevel.Level level, int segments, float level01, String prompt) {
        }
    }

    private static final String TAG = "CloudStt";
    private static final long MAX_RECORD_MS = 15000;

    private final Context ctx;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());

    private MediaRecorder recorder;
    private ProcessedAudioRecorder processed;
    private File audioFile;
    private boolean recording = false;
    private Listener activeListener;
    private Runnable autoStop;

    public CloudStt(Context ctx, Prefs prefs) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = prefs;
    }

    public boolean isAvailable() {
        String key = prefs.speechApiKey();
        return key != null && !key.trim().isEmpty();
    }

    public boolean isRecording() {
        return recording;
    }

    public void start(Listener listener) {
        if (recording) {
            return;
        }
        if (!isAvailable()) {
            listener.onError("Cloud speech needs a Groq API key. Add one in Settings.");
            return;
        }
        activeListener = listener;
        // Preferred path: processed WAV through AudioRecord + platform effects.
        processed = new ProcessedAudioRecorder();
        File wav = new File(ctx.getCacheDir(), "skydive_stt.wav");
        final boolean[] started = {false};
        processed.start(wav, new ProcessedAudioRecorder.Listener() {
            @Override
            public void onReady() {
                started[0] = true;
                audioFile = wav;
                recording = true;
                listener.onReady();
                scheduleAutoStop();
            }

            @Override
            public void onLevel(double rms, AudioLevel.Level level) {
                listener.onVoiceLevel(AudioLevel.prompt(level));
            }

            @Override
            public void onLevelDetailed(double rmsDbFs, AudioLevel.Level level,
                                         int segments, float level01) {
                // Smoothed/adaptive/debounced label + segment bar (v2.14).
                String text = AudioLevel.prompt(level, segments);
                listener.onVoiceLevel(text);
                listener.onMicLevel(level, segments, level01, text);
            }

            @Override
            public void onAutoStop() {
                main.post(() -> {
                    if (recording) {
                        stopAndTranscribe();
                    }
                });
            }

            @Override
            public void onError(String message) {
                if (!started[0]) {
                    // Processed front-end unavailable: MediaRecorder fallback.
                    processed = null;
                    startMediaRecorder(listener);
                } else {
                    recording = false;
                    listener.onError(message);
                }
            }
        });
        if (!processed.isRecording() && !started[0]) {
            // createRecord() failed synchronously inside start(); its
            // onError above normally fires, this is only a safety net.
            if (processed != null) {
                processed = null;
                startMediaRecorder(listener);
            }
        }
    }

    private void scheduleAutoStop() {
        autoStop = () -> {
            if (recording) {
                stopAndTranscribe();
            }
        };
        main.postDelayed(autoStop, MAX_RECORD_MS);
    }

    private void startMediaRecorder(Listener listener) {
        try {
            audioFile = new File(ctx.getCacheDir(), "skydive_stt.m4a");
            if (audioFile.exists()) {
                audioFile.delete();
            }
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setOutputFile(audioFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            listener.onReady();
            scheduleAutoStop();
        } catch (Exception e) {
            recording = false;
            cleanupRecorder();
            listener.onError("Could not start the microphone. " + e.getMessage());
        }
    }

    public void stopAndTranscribe() {
        if (!recording) {
            return;
        }
        recording = false;
        if (autoStop != null) {
            main.removeCallbacks(autoStop);
            autoStop = null;
        }
        final File f = audioFile;
        final Listener l = activeListener;
        activeListener = null;
        cleanupRecorder();
        if (f == null || !f.exists() || f.length() < 512) {
            if (l != null) {
                l.onError("No speech captured. Try again.");
            }
            return;
        }
        new Thread(() -> {
            String text = upload(f);
            main.post(() -> {
                if (l == null) {
                    return;
                }
                if (text == null || text.trim().isEmpty()) {
                    l.onError("I did not catch that. Try again.");
                } else {
                    l.onTranscribed(text.trim());
                }
            });
        }).start();
    }

    public void cancel() {
        if (recording) {
            recording = false;
            if (autoStop != null) {
                main.removeCallbacks(autoStop);
                autoStop = null;
            }
            cleanupRecorder();
            if (audioFile != null) {
                audioFile.delete();
            }
        }
        activeListener = null;
    }

    private void cleanupRecorder() {
        if (processed != null) {
            try {
                processed.stop();
            } catch (Exception ignore) {
            }
            processed = null;
        }
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (Exception ignore) {
            }
            try {
                recorder.release();
            } catch (Exception ignore) {
            }
            recorder = null;
        }
    }

    private String upload(File f) {
        HttpURLConnection conn = null;
        try {
            String base = "https://api.groq.com/openai/v1";
            URL url = new URL(base + "/audio/transcriptions");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            String boundary = "----SkydiveBoundary" + System.currentTimeMillis();
            conn.setRequestProperty("Authorization", "Bearer " + prefs.speechApiKey().trim());
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

            DataOutputStream out = new DataOutputStream(conn.getOutputStream());

            // model field
            out.writeBytes("--" + boundary + "\r\n");
            out.writeBytes("Content-Disposition: form-data; name=\"model\"\r\n\r\n");
            out.writeBytes("whisper-large-v3-turbo\r\n");

            // language hint
            String lang = prefs.voiceLang();
            if (lang != null && !lang.isEmpty()) {
                out.writeBytes("--" + boundary + "\r\n");
                out.writeBytes("Content-Disposition: form-data; name=\"language\"\r\n\r\n");
                out.writeBytes(lang.split("-")[0] + "\r\n");
            }

            // file field
            boolean wav = f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".wav");
            out.writeBytes("--" + boundary + "\r\n");
            out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\""
                    + (wav ? "speech.wav" : "speech.m4a") + "\"\r\n");
            out.writeBytes("Content-Type: " + (wav ? "audio/wav" : "audio/mp4") + "\r\n\r\n");
            FileInputStream fis = new FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            fis.close();
            out.writeBytes("\r\n");
            out.writeBytes("--" + boundary + "--\r\n");
            out.flush();
            out.close();

            int code = conn.getResponseCode();
            BufferedReader br;
            if (code >= 200 && code < 300) {
                br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            } else {
                br = new BufferedReader(new InputStreamReader(conn.getErrorStream()));
            }
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            br.close();
            String body = sb.toString();
            if (code < 200 || code >= 300) {
                Log.e(TAG, "STT HTTP " + code + " " + body);
                return null;
            }
            return extractText(body);
        } catch (Exception e) {
            Log.e(TAG, "STT upload failed", e);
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

    private String extractText(String json) {
        // Minimal JSON parse: find "text" : "..."
        int idx = json.indexOf("\"text\"");
        if (idx < 0) {
            return null;
        }
        int colon = json.indexOf(":", idx);
        if (colon < 0) {
            return null;
        }
        int q1 = json.indexOf("\"", colon);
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
                } else if (c == '"') {
                    sb.append('"');
                } else if (c == '\\') {
                    sb.append('\\');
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
}
