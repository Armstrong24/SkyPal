package com.skydive.mini;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Front-end audio recorder for the Groq Whisper fallback path.
 *
 * Records 16 kHz mono PCM with AudioRecord, starting speech (VOICE_COMMUNICATION)
 * when the phone exposes it and falling back to the plain mic source. Where the
 * device offers them, the platform effects AcousticEchoCanceler,
 * AutomaticGainControl and NoiseSuppressor are enabled for the recording
 * session; every effect is best-effort, so a phone without them still records.
 *
 * Energy-based voice activity ends a clip after the speaker pauses, and a
 * level callback reports RMS so the UI can show act level state
 * (too quiet / listening / noisy). Output is a WAV file, which Whisper
 * accepts directly.
 *
 * Important limit: Android's built-in SpeechRecognizer does not accept a
 * sound source of our choosing, so this processed audio can only feed the
 * Whisper fallback, not the device recogniser. For the device path the
 * level meter plus retry prompts are what we can offer, and tap-to-talk
 * stays the reliable fallback in very loud rooms.
 */
public final class ProcessedAudioRecorder {

    public interface Listener {
        void onReady();

        void onLevel(double rms, AudioLevel.Level level);

        /** Smoothed, debounced level with segment bar value (v2.14). */
        default void onLevelDetailed(double rmsDbFs, AudioLevel.Level level,
                                     int segments, float level01) {
        }

        /** Raw 16-bit little-endian PCM chunk for streaming consumers. */
        default void onPcm(byte[] data16, int length, double rms) {
        }

        /** Speech ended (or the session cap hit): the clip is ready to send. */
        void onAutoStop();

        void onError(String message);
    }

    private static final String TAG = "ProcessedAudio";
    public static final int SAMPLE_RATE = 16000;
    static final long MIN_RECORD_MS = 700;
    /** Silence after speech before a clip ends (listen-until-stop, v2.14). */
    static final long HANGOVER_MS = 900;
    static final long MAX_RECORD_MS = 15000;
    private static final int BUFFER_SAMPLES = 1024;

    private volatile boolean recording;
    private AudioRecord rec;
    private AcousticEchoCanceler echoCanceler;
    private AutomaticGainControl gainControl;
    private NoiseSuppressor noiseSuppressor;
    private Thread thread;
    private File outFile;
    private Listener listener;
    private volatile boolean streamingMode = false;
    private AudioLevel.Tracker tracker = new AudioLevel.Tracker(true);

    /** Streaming consumers (Gemini Live) own endpointing; recorder must not auto-stop. */
    public void setStreamingMode(boolean streaming) {
        this.streamingMode = streaming;
    }

    public AudioLevel.Tracker tracker() {
        return tracker;
    }

    public boolean isRecording() {
        return recording;
    }

    public void start(File wavFile, Listener l) {
        if (recording) {
            return;
        }
        this.outFile = wavFile;
        this.listener = l;
        this.tracker = new AudioLevel.Tracker(true);
        try {
            if (wavFile != null && wavFile.exists()) {
                wavFile.delete();
            }
        } catch (Exception ignore) {
        }
        AudioRecord created = createRecord();
        if (created == null) {
            if (l != null) {
                l.onError("Could not start the processed microphone.");
            }
            return;
        }
        rec = created;
        enableEffects(rec.getAudioSessionId());
        recording = true;
        thread = new Thread(this::recordLoop, "skypal-audio");
        thread.setDaemon(true);
        thread.start();
        if (l != null) {
            l.onReady();
        }
    }

    private static AudioRecord createRecord() {
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            return null;
        }
        int bufSize = Math.max(minBuf, BUFFER_SAMPLES * 2 * 2);
        int[] sources = {MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.MIC};
        for (int source : sources) {
            try {
                AudioRecord r = new AudioRecord(source, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    return r;
                }
                try {
                    r.release();
                } catch (Exception ignore) {
                }
            } catch (Exception e) {
                Log.w(TAG, "AudioRecord init failed for source " + source, e);
            }
        }
        return null;
    }

    private void enableEffects(int sessionId) {
        try {
            if (sessionId > 0 && AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId);
                if (echoCanceler != null) {
                    echoCanceler.setEnabled(true);
                }
            }
        } catch (Exception ignore) {
        }
        try {
            if (sessionId > 0 && AutomaticGainControl.isAvailable()) {
                gainControl = AutomaticGainControl.create(sessionId);
                if (gainControl != null) {
                    gainControl.setEnabled(true);
                }
            }
        } catch (Exception ignore) {
        }
        try {
            if (sessionId > 0 && NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId);
                if (noiseSuppressor != null) {
                    noiseSuppressor.setEnabled(true);
                }
            }
        } catch (Exception ignore) {
        }
    }

    private void recordLoop() {
        long started = SystemClock.uptimeMillis();
        long lastLevelSent = 0L;
        FileOutputStream fos = null;
        try {
            if (outFile != null) {
                fos = new FileOutputStream(outFile);
                fos.write(new byte[44]); // placeholder WAV header, rewritten on stop
            }
            rec.startRecording();
            short[] buf = new short[BUFFER_SAMPLES];
            ByteBuffer bytes = ByteBuffer.allocate(BUFFER_SAMPLES * 2).order(ByteOrder.LITTLE_ENDIAN);
            while (recording) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) {
                    continue;
                }
                bytes.clear();
                bytes.asShortBuffer().put(buf, 0, n);
                byte[] chunk = new byte[n * 2];
                System.arraycopy(bytes.array(), 0, chunk, 0, n * 2);
                if (fos != null) {
                    fos.write(chunk, 0, n * 2);
                }
                double rms = AudioLevel.rms(buf, n);
                long now = SystemClock.uptimeMillis();
                // Smoothed, adaptive, debounced level (v2.14): no flicker,
                // no absolute-threshold "too quiet" while speaking close.
                AudioLevel.Level level = tracker.update(AudioLevel.rmsToDbFs(rms), now);
                Listener l0 = listener;
                if (l0 != null) {
                    try {
                        l0.onPcm(chunk, chunk.length, rms);
                    } catch (Exception ignore) {
                    }
                }
                if (listener != null && now - lastLevelSent >= 150) {
                    lastLevelSent = now;
                    listener.onLevel(rms, level);
                    listener.onLevelDetailed(tracker.smoothedDb(), level,
                            tracker.segments(), tracker.level01());
                }
                if (!streamingMode) {
                    boolean ended = AudioLevel.shouldEnd(now, started, tracker.lastSpeechMs(),
                            tracker.heardSpeech(), MIN_RECORD_MS, HANGOVER_MS);
                    boolean capped = now - started >= MAX_RECORD_MS;
                    if (ended || capped) {
                        Listener l = listener;
                        if (l != null) {
                            l.onAutoStop();
                        }
                        return;
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Recording failed", e);
            Listener l = listener;
            if (recording && l != null) {
                l.onError("Recording failed. " + e.getMessage());
            }
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Exception ignore) {
                }
            }
            if (outFile != null && outFile.exists()) {
                writeWavHeader(outFile);
            }
        }
    }

    /** Stop recording and finalise the WAV file. Safe from any thread. */
    public void stop() {
        recording = false;
        Thread t = thread;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(1200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        releaseAudio();
    }

    public void cancel() {
        stop();
        listener = null;
    }

    private void releaseAudio() {
        if (rec != null) {
            try {
                rec.stop();
            } catch (Exception ignore) {
            }
            try {
                rec.release();
            } catch (Exception ignore) {
            }
            rec = null;
        }
        releaseEffect(echoCanceler);
        echoCanceler = null;
        releaseEffect(gainControl);
        gainControl = null;
        releaseEffect(noiseSuppressor);
        noiseSuppressor = null;
        thread = null;
    }

    private static void releaseEffect(android.media.audiofx.AudioEffect fx) {
        if (fx != null) {
            try {
                fx.release();
            } catch (Exception ignore) {
            }
        }
    }

    private static void writeWavHeader(File f) {
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            long dataBytes = raf.length() - 44;
            if (dataBytes < 0) {
                dataBytes = 0;
            }
            ByteArrayOutputStream h = new ByteArrayOutputStream();
            h.write(new byte[]{'R', 'I', 'F', 'F'});
            writeLe32(h, 36 + dataBytes);
            h.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
            writeLe32(h, 16);
            writeLe16(h, 1); // PCM
            writeLe16(h, 1); // mono
            writeLe32(h, SAMPLE_RATE);
            writeLe32(h, SAMPLE_RATE * 2); // byte rate
            writeLe16(h, 2); // block align
            writeLe16(h, 16); // bits per sample
            h.write(new byte[]{'d', 'a', 't', 'a'});
            writeLe32(h, dataBytes);
            raf.seek(0);
            raf.write(h.toByteArray());
        } catch (Exception e) {
            Log.w(TAG, "Could not write WAV header", e);
        }
    }

    private static void writeLe16(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private static void writeLe32(ByteArrayOutputStream out, long v) {
        out.write((int) (v & 0xFF));
        out.write((int) ((v >> 8) & 0xFF));
        out.write((int) ((v >> 16) & 0xFF));
        out.write((int) ((v >> 24) & 0xFF));
    }
}
