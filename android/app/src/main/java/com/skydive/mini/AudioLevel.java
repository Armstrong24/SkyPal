package com.skydive.mini;

/**
 * Pure mic-level and voice-activity maths, kept free of Android calls so it
 * can be unit-tested on a plain computer.
 *
 * The phone SpeechRecognizer reports RMS in dB (roughly -2 to +10 on most
 * phones). The hand-rolled AudioRecord path in ProcessedAudioRecorder uses
 * 16-bit PCM, where RMS is on the 0..32768 scale. Both are mapped onto the
 * same three states the UI shows: too quiet (speak up / hold the phone
 * closer), listening (good level), and noisy (background louder than voice).
 */
public final class AudioLevel {

    public enum Level { TOO_QUIET, LISTENING, NOISY }

    /** PCM RMS below this is effectively silence. */
    public static final double QUIET_RMS_MAX = 300.0;
    /** PCM RMS at or above this counts as likely speech for endpointing. */
    public static final double VOICE_RMS_MIN = 600.0;
    /** PCM RMS above this is mostly background noise. */
    public static final double NOISY_RMS_MIN = 9000.0;

    private AudioLevel() {
    }

    /** Root-mean-square of the first count signed 16-bit samples. */
    public static double rms(short[] samples, int count) {
        if (samples == null || count <= 0) {
            return 0.0;
        }
        int n = Math.min(count, samples.length);
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            double v = samples[i];
            sum += v * v;
        }
        return Math.sqrt(sum / n);
    }

    /** Classify a PCM RMS value (0..32768 scale). */
    public static Level classifyPcm(double rms) {
        if (rms < QUIET_RMS_MAX) {
            return Level.TOO_QUIET;
        }
        if (rms > NOISY_RMS_MIN) {
            return Level.NOISY;
        }
        return Level.LISTENING;
    }

    /** Classify a SpeechRecognizer RMS-dB value (roughly -2..+10 scale). */
    public static Level classifyDb(float rmsDb) {
        if (rmsDb < 0.5f) {
            return Level.TOO_QUIET;
        }
        if (rmsDb > 6.5f) {
            return Level.NOISY;
        }
        return Level.LISTENING;
    }

    /** Short state word shown in the pill / status line. */
    public static String label(Level level) {
        if (level == Level.TOO_QUIET) {
            return "Too quiet";
        }
        if (level == Level.NOISY) {
            return "Noisy";
        }
        return "Listening";
    }

    /** One-line hint shown with the state, so the user knows what to fix. */
    public static String prompt(Level level) {
        if (level == Level.TOO_QUIET) {
            return "Too quiet - hold the phone closer and speak up.";
        }
        if (level == Level.NOISY) {
            return "Noisy here - hold the phone closer, tap the mic to finish.";
        }
        return "Listening...";
    }

    /** True when this frame looks like speech rather than room tone. */
    public static boolean isVoice(double rms) {
        return rms >= VOICE_RMS_MIN;
    }

    /**
     * Endpointing rule for the processed recorder: once real speech has been
     * heard, end the clip after hangoverMs without voice (and never before
     * minRecordMs has elapsed, so short commands are not cut off).
     */
    public static boolean shouldEnd(long nowMs, long startedMs, long lastVoiceMs,
                                    boolean heardVoice, long minRecordMs, long hangoverMs) {
        if (!heardVoice) {
            return false;
        }
        if (nowMs - startedMs < minRecordMs) {
            return false;
        }
        return nowMs - lastVoiceMs >= hangoverMs;
    }
}
