package com.skydive.mini;

/**
 * Pure mic-level and voice-activity maths, kept free of Android calls so it
 * can be unit-tested on a plain computer.
 *
 * Two raw scales feed this class:
 * - The phone SpeechRecognizer reports RMS in dB (roughly -2 to +10 on most
 *   phones, and on some phones it barely moves at all).
 * - The hand-rolled AudioRecord path uses 16-bit PCM, converted here to
 *   dBFS (0 at full scale, about -90 for silence).
 *
 * v2.13 classified every recogniser callback on its own against fixed
 * thresholds, so the label flickered Listening/Too quiet frame to frame and
 * said "too quiet" whenever a phone reported RMS under 0.5 dB - including
 * while the user spoke close to the mic on phones whose RMS stays near 0.
 * v2.14 adds {@link Tracker}: exponentially smoothed level, a learned noise
 * floor, hysteresis between states, debounced state changes (a new state
 * must persist ~700 ms before the UI shows it), and a "too quiet" verdict
 * only after sustained near-floor energy with evidence the level actually
 * responds. Speaking close to the mic therefore registers clearly, while a
 * phone whose RMS never moves simply stays on Listening instead of nagging.
 */
public final class AudioLevel {

    public enum Level { TOO_QUIET, LISTENING, NOISY }

    /** PCM RMS below this is effectively silence (legacy static rule). */
    public static final double QUIET_RMS_MAX = 300.0;
    /** PCM RMS at/above this counts as likely speech, legacy rule. */
    public static final double VOICE_RMS_MIN = 600.0;
    /** PCM RMS above this is mostly background noise (legacy static rule). */
    public static final double NOISY_RMS_MIN = 9000.0;

    /** Segment count of the level bar shown beside the state word. */
    public static final int SEGMENTS = 5;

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

    /** Convert a 16-bit PCM RMS value (0..32768) to dBFS (0 = full scale). */
    public static double rmsToDbFs(double rms) {
        double r = Math.max(1.0, rms) / 32768.0;
        return 20.0 * Math.log10(r);
    }

    /** Classify a PCM RMS value (0..32768 scale). Legacy fixed rule. */
    public static Level classifyPcm(double rms) {
        if (rms < QUIET_RMS_MAX) {
            return Level.TOO_QUIET;
        }
        if (rms > NOISY_RMS_MIN) {
            return Level.NOISY;
        }
        return Level.LISTENING;
    }

    /** Classify a SpeechRecognizer RMS-dB value. Legacy fixed rule. */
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

    /** Level-bar text such as "Listening ||||." with filled/empty blocks. */
    public static String segmentBar(int segments) {
        int filled = Math.max(0, Math.min(SEGMENTS, segments));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SEGMENTS; i++) {
            sb.append(i < filled ? '\u25AE' : '\u25AF');
        }
        return sb.toString();
    }

    /** State word plus segment bar plus hint, e.g. "Listening [bar] ...". */
    public static String prompt(Level level, int segments) {
        if (level == Level.TOO_QUIET) {
            return "Too quiet " + segmentBar(segments) + " - hold the phone closer and speak up.";
        }
        if (level == Level.NOISY) {
            return "Noisy " + segmentBar(segments) + " - hold the phone closer, tap the mic to finish.";
        }
        return "Listening " + segmentBar(segments) + "...";
    }

    /** True when this frame looks like speech rather than room tone (legacy). */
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

    /**
     * Stateful level tracker: smoothing + adaptive noise floor + hysteresis
     * + debounce. Feed it one raw level per audio frame (dBFS for PCM mode,
     * recogniser dB otherwise) with a millisecond clock; read back a stable
     * state that cannot flicker frame to frame.
     */
    public static final class Tracker {

        /** A changed state must persist this long before the UI shows it. */
        public static final long DEBOUNCE_MS = 700L;
        /** Returning to Listening on detected speech is quicker. */
        public static final long SPEECH_DEBOUNCE_MS = 300L;
        /** Near-floor energy must last this long before "Too quiet". */
        public static final long QUIET_SUSTAINED_MS = 900L;
        /** dB above the learned floor that counts as entering speech. */
        public static final double SPEECH_ENTER_DB = 4.0;
        /** dB above the floor below which speech is considered paused (hysteresis). */
        public static final double SPEECH_EXIT_DB = 2.0;

        private final boolean pcmMode;
        private final double absSpeechMinDb;
        private final double absNoisyFloorDb;

        private boolean init = false;
        private double smoothedDb = 0.0;
        private double floorDb = 0.0;
        private double peakDb = 0.0;
        private long prevMs = 0L;
        private long sessionStartMs = 0L;
        private long lastSpeechMs = -1L;
        private boolean heardSpeech = false;
        private boolean inSpeech = false;

        private Level state = Level.LISTENING;
        private Level pending = null;
        private long pendingSinceMs = 0L;

        /** @param pcmMode true for dBFS levels, false for recogniser dB. */
        public Tracker(boolean pcmMode) {
            this.pcmMode = pcmMode;
            this.absSpeechMinDb = pcmMode ? -55.0 : -3.0;
            this.absNoisyFloorDb = pcmMode ? -24.0 : 6.0;
        }

        /** Feed one frame; returns the current debounced state. */
        public synchronized Level update(double rawDb, long nowMs) {
            if (!init) {
                init = true;
                smoothedDb = rawDb;
                floorDb = rawDb;
                peakDb = rawDb;
                prevMs = nowMs;
                sessionStartMs = nowMs;
            } else {
                long dt = nowMs - prevMs;
                if (dt < 0) {
                    dt = 0;
                }
                if (dt > 500) {
                    dt = 500;
                }
                prevMs = nowMs;
                double tau = rawDb > smoothedDb ? 110.0 : 260.0;
                double a = 1.0 - Math.exp(-dt / tau);
                smoothedDb += a * (rawDb - smoothedDb);
                if (smoothedDb < floorDb) {
                    double af = 1.0 - Math.exp(-dt / 150.0);
                    floorDb += af * (smoothedDb - floorDb);
                } else {
                    double af = 1.0 - Math.exp(-dt / 9000.0);
                    floorDb += af * (smoothedDb - floorDb);
                }
                if (smoothedDb > peakDb) {
                    peakDb = smoothedDb;
                } else {
                    double ap = 1.0 - Math.exp(-dt / 3000.0);
                    peakDb += ap * (smoothedDb - peakDb);
                }
            }

            double above = smoothedDb - floorDb;
            if (above >= SPEECH_EXIT_DB && smoothedDb >= absSpeechMinDb) {
                lastSpeechMs = nowMs;
            }
            if (!inSpeech && above >= SPEECH_ENTER_DB && smoothedDb >= absSpeechMinDb) {
                inSpeech = true;
                heardSpeech = true;
                lastSpeechMs = nowMs;
            } else if (inSpeech && above < SPEECH_EXIT_DB) {
                inSpeech = false;
            }
            if (inSpeech) {
                lastSpeechMs = nowMs;
            }

            Level target = targetState(nowMs, above);
            if (target == state) {
                pending = null;
            } else {
                if (target != pending) {
                    pending = target;
                    pendingSinceMs = nowMs;
                }
                long need = target == Level.LISTENING ? SPEECH_DEBOUNCE_MS : DEBOUNCE_MS;
                if (nowMs - pendingSinceMs >= need) {
                    state = target;
                    pending = null;
                }
            }
            return state;
        }

        private Level targetState(long nowMs, double above) {
            if (inSpeech) {
                return Level.LISTENING;
            }
            if (above < SPEECH_ENTER_DB && floorDb >= absNoisyFloorDb) {
                return Level.NOISY;
            }
            long quietSince = heardSpeech && lastSpeechMs >= 0 ? lastSpeechMs : sessionStartMs;
            boolean sustained = nowMs - quietSince >= QUIET_SUSTAINED_MS;
            if (sustained && above < SPEECH_EXIT_DB) {
                if (pcmMode) {
                    if (smoothedDb <= -48.0) {
                        return Level.TOO_QUIET;
                    }
                } else {
                    // Only blame the user when this phone's RMS demonstrably
                    // responds to loudness; a stuck RMS meter stays Listening.
                    if (peakDb - floorDb >= 4.0) {
                        return Level.TOO_QUIET;
                    }
                }
            }
            return Level.LISTENING;
        }

        public synchronized Level state() {
            return state;
        }

        public synchronized double smoothedDb() {
            return smoothedDb;
        }

        public synchronized double floorDb() {
            return floorDb;
        }

        /** Smoothed level above the learned noise floor, in dB. */
        public synchronized double aboveFloorDb() {
            return smoothedDb - floorDb;
        }

        public synchronized boolean heardSpeech() {
            return heardSpeech;
        }

        public synchronized boolean inSpeech() {
            return inSpeech;
        }

        public synchronized long lastSpeechMs() {
            return lastSpeechMs;
        }

        /** True while speech was seen within gapMs (endpointing helper). */
        public synchronized boolean speechActive(long nowMs, long gapMs) {
            return inSpeech || (heardSpeech && lastSpeechMs >= 0 && nowMs - lastSpeechMs <= gapMs);
        }

        /** Voice-above-floor strength as 0..1, for bars and meters. */
        public synchronized float level01() {
            double span = pcmMode ? 28.0 : 10.0;
            double v = (smoothedDb - floorDb) / span;
            if (v < 0.0) {
                v = 0.0;
            }
            if (v > 1.0) {
                v = 1.0;
            }
            return (float) v;
        }

        /** Filled segments (0..SEGMENTS) for the level bar. */
        public synchronized int segments() {
            return Math.round(level01() * SEGMENTS);
        }
    }
}
