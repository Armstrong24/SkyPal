package com.skydive.mini;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Device speech input for SkyPal.
 *
 * Primary path: Android's built-in SpeechRecognizer with the user's chosen
 * language (English (India) by default), which is tuned for Indian English
 * accents by the phone's speech service and needs no downloaded model files.
 *
 * Fallback path: when the device has no speech recognizer, or the recognizer
 * reports a network/server error and the user has saved a Groq key, recording
 * is handed to {@link CloudStt} (Groq Whisper). Keys stay on the device and
 * are entered by the user in Settings (BYOK); none are bundled with the app.
 *
 * Noisy-room handling (2.13): on no-match / speech-timeout the recogniser is
 * retried once per locale (saved language first, then en-US, then en-IN)
 * with a "did not catch that" prompt, and the best-scoring transcript is
 * picked with the recogniser confidence scores when the phone provides them. The mic RMS level is reported so the UI can
 * show Listening / Noisy / Too quiet. Note: the device recogniser cannot take
 * our processed AudioRecord audio, so noise suppression there is limited to
 * the phone's own front-end; the processed PCM/WAV path feeds Whisper only.
 *
 * Listener contract matches the previous offline engine: one-shot commands,
 * wake-word sessions ("Hey SkyPal"), partial results, stop and cancel.
 */
public final class DeviceStt {

    public interface Listener {
        void onReady();

        void onPartial(String text);

        void onFinal(String text);

        void onStopped();

        void onError(String message);

        default void onWake(String command) {
        }

        /** Reprompt (e.g. after a failed noisy attempt) - same audience as onPartial. */
        default void onPrompt(String prompt) {
        }

        /** Mic level changed: AudioLevel.prompt(...) text for the UI. */
        default void onVoiceLevel(String prompt) {
        }
    }

    private static final String TAG = "DeviceStt";
    private static final long WAKE_RESTART_DELAY_MS = 900;
    private static final long FOCUS_RESTART_DELAY_MS = 300;
    private static final long STOP_FINISH_DELAY_MS = 700;
    private static final long RETRY_DELAY_MS = 350;
    /** One reprompt per locale attempt (2 locales => up to 3 tries total). */
    static final int MAX_NO_MATCH_ATTEMPTS = 3;

    private static final String[] WAKE_PHRASES = {
            "hey sky pal", "hey skypal",
            "hello sky pal", "hello skypal",
            "okay sky pal", "okay skypal",
            "ok sky pal", "ok skypal",
            "hi sky pal", "hi skypal",
            "sky pal", "skypal"
    };

    private final Context ctx;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();

    private SpeechRecognizer recognizer;
    private CloudStt cloudStt;
    private volatile Listener listener;
    private volatile boolean active = false;
    private volatile boolean released = false;
    private volatile boolean wakeMode = false;
    private volatile boolean stopRequested = false;
    private volatile boolean cancelRequested = false;
    private volatile boolean sessionLive = false;
    private volatile boolean suppressNextError = false;
    private volatile List<String> localeAttempts;
    private volatile int localeAttemptIndex = 0;
    private volatile int noMatchAttempts = 0;
    private volatile String lastLevelPrompt = "";

    private final Runnable wakeRestart = () -> {
        synchronized (lock) {
            if (released || cancelRequested || stopRequested || !active || !wakeMode) {
                return;
            }
        }
        startSession();
    };

    private final Runnable focusRestart = () -> {
        synchronized (lock) {
            if (released || cancelRequested || stopRequested || !active) {
                return;
            }
        }
        startSession();
    };

    private final Runnable stopFinish = () -> finishStopped();

    public DeviceStt(Context context) {
        this.ctx = context.getApplicationContext();
        this.prefs = new Prefs(this.ctx);
    }

    /** No model to preload any more; kept so call sites stay simple. */
    public void prepare() {
        // The device recognizer is created lazily on the first session.
    }

    public boolean isActive() {
        return active;
    }

    /** Start one command session. Ends on the first final transcript, or on stop(). */
    public void start(Listener l) {
        startInternal(l, false);
    }

    /**
     * Start the wake-word listener ("Hey SkyPal"). Sessions repeat quietly
     * until the wake phrase is heard, the user focuses a command, or the
     * session is stopped/cancelled.
     */
    public void startWake(Listener l) {
        startInternal(l, true);
    }

    private void startInternal(Listener l, boolean wake) {
        synchronized (lock) {
            if (released || active) {
                return;
            }
            listener = l;
            wakeMode = wake;
            stopRequested = false;
            cancelRequested = false;
            active = true;
            localeAttempts = localeAttempts(resolveLanguageTag());
            localeAttemptIndex = 0;
            noMatchAttempts = 0;
            lastLevelPrompt = "";
        }
        main.post(this::startSession);
    }

    /** Switches an active wake listener to one command utterance. */
    public void focusCommand() {
        synchronized (lock) {
            if (released || !active) {
                return;
            }
            wakeMode = false;
            suppressNextError = true;
            sessionLive = false;
        }
        main.removeCallbacks(wakeRestart);
        main.post(() -> {
            if (recognizer != null) {
                try {
                    recognizer.cancel();
                } catch (Exception ignore) {
                }
            }
            main.postDelayed(focusRestart, FOCUS_RESTART_DELAY_MS);
        });
    }

    /** Finish the current utterance: sends the final transcript if one arrives, else onStopped(). */
    public void stop() {
        CloudStt cloud;
        synchronized (lock) {
            if (!active) {
                return;
            }
            stopRequested = true;
            cloud = cloudStt;
        }
        if (cloud != null && cloud.isRecording()) {
            cloud.stopAndTranscribe();
            return;
        }
        main.post(() -> {
            if (recognizer != null) {
                try {
                    recognizer.stopListening();
                } catch (Exception ignore) {
                }
            }
            main.removeCallbacks(stopFinish);
            main.postDelayed(stopFinish, STOP_FINISH_DELAY_MS);
        });
    }

    /** Stop immediately. No transcript is sent. */
    public void cancel() {
        CloudStt cloud;
        synchronized (lock) {
            cancelRequested = true;
            stopRequested = false;
            active = false;
            sessionLive = false;
            listener = null;
            cloud = cloudStt;
            cloudStt = null;
        }
        main.removeCallbacks(wakeRestart);
        main.removeCallbacks(focusRestart);
        main.removeCallbacks(stopFinish);
        if (cloud != null) {
            cloud.cancel();
        }
        main.post(() -> {
            if (recognizer != null) {
                try {
                    recognizer.cancel();
                } catch (Exception ignore) {
                }
            }
        });
    }

    /** Drop the recognizer. The instance should not be reused afterwards. */
    public void release() {
        synchronized (lock) {
            released = true;
            active = false;
            sessionLive = false;
            listener = null;
            cloudStt = null;
        }
        main.removeCallbacks(wakeRestart);
        main.removeCallbacks(focusRestart);
        main.removeCallbacks(stopFinish);
        main.post(() -> {
            if (recognizer != null) {
                try {
                    recognizer.destroy();
                } catch (Exception ignore) {
                }
                recognizer = null;
            }
        });
    }

    // ---------- Session handling (main thread) ----------

    private void startSession() {
        synchronized (lock) {
            if (released || cancelRequested || !active || sessionLive || listener == null) {
                return;
            }
            if (cloudStt != null) {
                return;
            }
        }
        try {
            if (recognizer == null) {
                if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                    fallbackOrError("Voice input is not available on this phone. Type your command instead.");
                    return;
                }
                recognizer = SpeechRecognizer.createSpeechRecognizer(ctx);
                recognizer.setRecognitionListener(recognitionListener);
            }
            synchronized (lock) {
                sessionLive = true;
            }
            recognizer.startListening(buildIntent());
        } catch (Exception e) {
            synchronized (lock) {
                sessionLive = false;
            }
            Log.e(TAG, "Could not start listening", e);
            fallbackOrError("Voice input could not start. Type your command, or tap try again.");
        }
    }

    private Intent buildIntent() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentLocale());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L);
        return intent;
    }

    private String resolveLanguageTag() {
        String saved = "";
        try {
            saved = prefs.voiceLang();
        } catch (Exception ignore) {
        }
        return resolveLanguageTag(saved, Locale.getDefault().toLanguageTag());
    }

    /**
     * User choice wins; an empty choice means the phone language; the final
     * fallback is English (India), SkyPal's default accent.
     */
    private String currentLocale() {
        List<String> attempts = localeAttempts;
        if (attempts == null || attempts.isEmpty()) {
            return resolveLanguageTag();
        }
        int i = Math.min(Math.max(0, localeAttemptIndex), attempts.size() - 1);
        return attempts.get(i);
    }

    /**
     * Locales to try, in order: the resolved language first, then en-US,
     * then en-IN (deduped). The default is en-IN, so Indian English gets the
     * first try and en-US is the fallback; a saved non-English choice still
     * goes first, with English as backup.
     */
    static List<String> localeAttempts(String primary) {
        List<String> out = new ArrayList<>();
        String first = (primary == null || primary.trim().isEmpty()) ? "en-IN" : primary.trim();
        addIfNew(out, first);
        addIfNew(out, "en-US");
        addIfNew(out, "en-IN");
        return out;
    }

    private static void addIfNew(List<String> out, String tag) {
        if (tag != null && !tag.isEmpty() && !out.contains(tag)) {
            out.add(tag);
        }
    }

    /** True while one more no-match reprompt is allowed. */
    static boolean shouldRetryNoMatch(int attemptsDone, int maxAttempts) {
        return attemptsDone < maxAttempts;
    }

    /**
     * Pick the transcript to use: the highest-confidence non-blank result
     * when the recogniser gave confidences worth trusting, otherwise the
     * first non-blank result (the recogniser's own ranking).
     */
    static String pickBest(List<String> results, float[] confidences) {
        if (results == null || results.isEmpty()) {
            return "";
        }
        int bestIdx = -1;
        float bestConf = -1f;
        for (int i = 0; i < results.size(); i++) {
            String t = results.get(i);
            if (t == null || t.trim().isEmpty()) {
                continue;
            }
            if (bestIdx < 0) {
                bestIdx = i;
            }
            if (confidences != null && i < confidences.length && confidences[i] > bestConf) {
                bestConf = confidences[i];
                bestIdx = i;
            }
        }
        if (bestIdx < 0) {
            return "";
        }
        if (confidences != null && confidences.length > 0 && bestConf >= 0.35f) {
            return results.get(bestIdx).trim();
        }
        for (String t : results) {
            if (t != null && !t.trim().isEmpty()) {
                return t.trim();
            }
        }
        return "";
    }

    static String resolveLanguageTag(String saved, String deviceTag) {
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        if (deviceTag != null && !deviceTag.trim().isEmpty()) {
            return deviceTag.trim();
        }
        return "en-IN";
    }

    private final RecognitionListener recognitionListener = new RecognitionListener() {
        @Override
        public void onReadyForSpeech(Bundle params) {
            Listener l = listener;
            if (l != null && active && !cancelRequested) {
                l.onReady();
            }
        }

        @Override
        public void onBeginningOfSpeech() {
        }

        @Override
        public void onRmsChanged(float rmsdB) {
            if (!active || cancelRequested || wakeMode) {
                return;
            }
            String prompt = AudioLevel.prompt(AudioLevel.classifyDb(rmsdB));
            if (prompt.equals(lastLevelPrompt)) {
                return;
            }
            lastLevelPrompt = prompt;
            Listener l = listener;
            if (l != null) {
                l.onVoiceLevel(prompt);
            }
        }

        @Override
        public void onBufferReceived(byte[] buffer) {
        }

        @Override
        public void onEndOfSpeech() {
        }

        @Override
        public void onError(int error) {
            sessionLive = false;
            handleError(error);
        }

        @Override
        public void onResults(Bundle results) {
            sessionLive = false;
            handleFinal(bestText(results));
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            if (!active || cancelRequested || wakeMode) {
                return;
            }
            String text = bestText(partialResults);
            Listener l = listener;
            if (l != null && !text.isEmpty()) {
                l.onPartial(text);
            }
        }

        @Override
        public void onEvent(int eventType, Bundle params) {
        }
    };

    private void handleFinal(String text) {
        Listener l;
        boolean wake;
        boolean stop;
        synchronized (lock) {
            if (released || cancelRequested) {
                return;
            }
            l = listener;
            wake = wakeMode;
            stop = stopRequested;
        }
        if (l == null) {
            finishStopped();
            return;
        }
        String clean = text == null ? "" : text.trim();
        if (!wake) {
            synchronized (lock) {
                active = false;
                noMatchAttempts = 0;
                localeAttemptIndex = 0;
            }
            if (clean.isEmpty()) {
                if (stop) {
                    finishStopped();
                } else {
                    l.onFinal(clean);
                }
            } else {
                // Includes the tap-to-finish case: stopRequested still
                // delivers the spoken command.
                l.onFinal(clean);
            }
            return;
        }
        String rest = commandAfterWake(clean);
        if (rest == null) {
            if (stop) {
                finishStopped();
            } else {
                // Not the wake phrase: quietly listen again.
                main.removeCallbacks(wakeRestart);
                main.postDelayed(wakeRestart, WAKE_RESTART_DELAY_MS);
            }
            return;
        }
        if (stop && rest.isEmpty()) {
            finishStopped();
            return;
        }
        try {
            l.onWake(rest);
        } catch (Exception ignore) {
        }
        if (!rest.isEmpty()) {
            synchronized (lock) {
                active = false;
                wakeMode = false;
            }
            l.onFinal(rest);
        } else {
            synchronized (lock) {
                wakeMode = false;
            }
            main.removeCallbacks(wakeRestart);
            main.postDelayed(focusRestart, FOCUS_RESTART_DELAY_MS);
        }
    }

    private void handleError(int error) {
        Listener l;
        boolean wake;
        boolean suppress;
        synchronized (lock) {
            if (released || cancelRequested) {
                return;
            }
            l = listener;
            wake = wakeMode;
            suppress = suppressNextError;
            suppressNextError = false;
            if (stopRequested) {
                // finishStopped runs from stop()'s delayed runnable.
                return;
            }
            if (suppress) {
                return;
            }
            boolean noMatch = error == SpeechRecognizer.ERROR_NO_MATCH
                    || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
            if (wake && (noMatch || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) {
                // Keep listening for the wake phrase after a short pause;
                // cycle locales so a noisy room gets a second accent try.
                if (noMatch && localeAttempts != null && !localeAttempts.isEmpty()) {
                    localeAttemptIndex = (localeAttemptIndex + 1) % localeAttempts.size();
                }
                main.removeCallbacks(wakeRestart);
                main.postDelayed(wakeRestart, WAKE_RESTART_DELAY_MS);
                return;
            }
            if (!wake && noMatch && !stopRequested
                    && shouldRetryNoMatch(noMatchAttempts, MAX_NO_MATCH_ATTEMPTS)) {
                // Noisy-room retry: next locale, or same locale once more,
                // with a clearer prompt instead of giving up at once.
                noMatchAttempts++;
                if (localeAttempts != null && localeAttemptIndex + 1 < localeAttempts.size()) {
                    localeAttemptIndex++;
                }
                active = true;
                main.post(() -> {
                    Listener cb = listener;
                    if (cb != null && !cancelRequested) {
                        cb.onPrompt("I did not catch that - hold the phone closer and try again.");
                    }
                });
                main.removeCallbacks(focusRestart);
                main.postDelayed(focusRestart, RETRY_DELAY_MS);
                return;
            }
            active = false;
        }
        if (l == null) {
            return;
        }
        if (!wake && (error == SpeechRecognizer.ERROR_NO_MATCH
                || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
            l.onFinal("");
            return;
        }
        if (!wake && (error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                || error == SpeechRecognizer.ERROR_NETWORK
                || error == SpeechRecognizer.ERROR_SERVER
                || error == SpeechRecognizer.ERROR_CLIENT)) {
            fallbackOrError(errorMessage(error));
            return;
        }
        l.onError(errorMessage(error));
    }

    private void fallbackOrError(String recognizerMessage) {
        Listener l;
        synchronized (lock) {
            if (released || cancelRequested || stopRequested) {
                return;
            }
            l = listener;
        }
        if (l == null) {
            return;
        }
        String key = "";
        try {
            key = prefs.speechApiKey();
        } catch (Exception ignore) {
        }
        if (key == null || key.trim().isEmpty()) {
            synchronized (lock) {
                active = false;
            }
            l.onError(recognizerMessage);
            return;
        }
        // Device recognizer could not help: record and transcribe with the
        // user's own Groq Whisper key (CloudStt). The user taps stop, or the
        // recorder auto-stops, to send the clip.
        CloudStt cloud = new CloudStt(ctx, prefs);
        synchronized (lock) {
            cloudStt = cloud;
            active = true;
        }
        cloud.start(new CloudStt.Listener() {
            @Override
            public void onReady() {
                Listener cb = listener;
                if (cb != null) {
                    cb.onReady();
                }
            }

            @Override
            public void onVoiceLevel(String prompt) {
                Listener cb = listener;
                if (cb != null && !cancelRequested) {
                    cb.onVoiceLevel(prompt);
                }
            }

            @Override
            public void onTranscribed(String text) {
                synchronized (lock) {
                    cloudStt = null;
                    active = false;
                }
                Listener cb = listener;
                if (cb != null && !cancelRequested) {
                    cb.onFinal(text == null ? "" : text.trim());
                }
            }

            @Override
            public void onError(String message) {
                synchronized (lock) {
                    cloudStt = null;
                    active = false;
                }
                Listener cb = listener;
                if (cb != null && !cancelRequested) {
                    cb.onError(message);
                }
            }
        });
    }

    private void finishStopped() {
        Listener l;
        synchronized (lock) {
            if (released || cancelRequested) {
                return;
            }
            main.removeCallbacks(stopFinish);
            l = listener;
            active = false;
            sessionLive = false;
            listener = null;
        }
        if (l != null) {
            l.onStopped();
        }
    }

    private static String bestText(Bundle results) {
        if (results == null) {
            return "";
        }
        ArrayList<String> extras = results.getStringArrayList(RecognizerIntent.EXTRA_RESULTS);
        if (extras == null || extras.isEmpty()) {
            return "";
        }
        float[] confidences = null;
        try {
            // SpeechRecognizer returns scores under EXTRA_CONFIDENCE_SCORES
            // ("confidence"); try the legacy key too. Absent on many phones,
            // in which case pickBest keeps the recogniser's own ranking.
            confidences = results.getFloatArray(RecognizerIntent.EXTRA_CONFIDENCE_SCORES);
            if (confidences == null) {
                confidences = results.getFloatArray("confidence");
            }
        } catch (Exception ignore) {
        }
        return pickBest(extras, confidences);
    }

    private static String errorMessage(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO:
                return "Microphone audio problem. Please try again.";
            case SpeechRecognizer.ERROR_CLIENT:
                return "Voice input was interrupted. Tap the mic and try again.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Microphone permission is needed. Allow it, then tap the mic again.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "Voice input needs a network connection. Type your command, or check your connection and try again.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "Voice input is busy. Wait a moment and try again.";
            case SpeechRecognizer.ERROR_SERVER:
                return "Voice input service had a problem. Type your command, or try again.";
            default:
                return "I did not catch that. Tap the mic and try again.";
        }
    }

    // ---------- Wake phrase helpers (pure, unit-testable) ----------

    static String normalizeForWake(String text) {
        if (text == null) {
            return "";
        }
        String low = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ");
        return low.trim().replaceAll("\\s+", " ");
    }

    /**
     * Returns the command text after a wake phrase, "" if the wake phrase was
     * spoken on its own, or null when no wake phrase is present.
     */
    static String commandAfterWake(String text) {
        String n = normalizeForWake(text);
        if (n.isEmpty()) {
            return null;
        }
        for (String phrase : WAKE_PHRASES) {
            int at = n.indexOf(phrase);
            if (at  >= 0) {
                String rest = n.substring(at + phrase.length()).trim();
                return rest;
            }
        }
        return null;
    }
}
