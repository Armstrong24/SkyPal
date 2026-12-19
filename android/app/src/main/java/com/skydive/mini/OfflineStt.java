package com.skydive.mini;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.EndpointConfig;
import com.k2fsa.sherpa.onnx.EndpointRule;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizerResult;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Fully offline, low-latency speech input for SkyPal.
 *
 * Audio path: VOICE_COMMUNICATION microphone, 16 kHz mono PCM16, with the phone's
 * NoiseSuppressor and AcousticEchoCanceler attached to the audio session.
 * Silence/noise gate: Silero VAD (sherpa-onnx). Only speech frames (plus a small
 * pre-roll and a short tail) go to the streaming Zipformer recognizer.
 * Endpointing: fast trailing-silence rules, so the final transcript is ready
 * right after the user stops speaking. Partial and final transcripts go to the
 * attached Listener on the main thread.
 */
public final class OfflineStt {

    public interface Listener {
        void onReady();
        void onPartial(String text);
        void onFinal(String text);
        void onStopped();
        void onError(String message);
        default void onWake(String command) {
        }
    }

    private static final String TAG = "OfflineStt";

    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = 512; // 32 ms at 16 kHz, also the Silero VAD window
    private static final int PRE_ROLL_FRAMES = 16; // about 0.5 s before speech starts, so the first word is kept
    private static final int PARTIAL_MIN_MS = 80;
    // Wait after the last speech frame before the command runs. A short pause in the middle of a
    // sentence must not cut the command, so the bot waits about 1.1 s of silence. Tap the mic or
    // the red stop button to finish at once.
    private static final int END_SILENCE_MS = 1100;
    private static final int TAIL_MS = 300; // zero padding to flush the last tokens
    private static final int MAX_UTTERANCE_MS = 20000;
    // Cloud speech and offline speech run at the same time. The cloud words win when they
    // arrive inside this short grace window; after that, the offline words are used at once.
    private static final int CLOUD_GRACE_OFFLINE_MS = 1500;
    private static final int CLOUD_GRACE_EMPTY_MS = 3000;

    private static final String[] WAKE_PHRASES = {
            "hey sky pal", "hey skypal", "hi sky pal", "hi skypal",
            "hello sky pal", "hello skypal", "okay sky pal", "okay skypal",
            "ok sky pal", "ok skypal", "sky pal", "skypal"
    };

    private static final String MODEL_DIR_NAME = "stt-models-v2";
    private static final String OLD_MODEL_DIR_NAME = "stt-models-v1";
    // Streaming Zipformer fine-tuned on Indian-accented English (Svarah WER 27.96% with int8
    // greedy search, against 41.03% for the older LibriSpeech-only model).
    private static final String ENCODER_FILE = "encoder-epoch-10-avg-5-chunk-64-left-256.int8.onnx";
    private static final String DECODER_FILE = "decoder-epoch-10-avg-5-chunk-64-left-256.int8.onnx";
    private static final String JOINER_FILE = "joiner-epoch-10-avg-5-chunk-64-left-256.int8.onnx";
    private static final String TOKENS_FILE = "tokens.txt";
    private static final String VAD_FILE = "silero_vad.onnx";
    private static final String[] ASSET_FILES = {
            "silero_vad.onnx",
            "sherpa/" + ENCODER_FILE,
            "sherpa/" + DECODER_FILE,
            "sherpa/" + JOINER_FILE,
            "sherpa/" + TOKENS_FILE
    };
    private static final Object MODEL_LOCK = new Object();

    private final Context ctx;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();

    private OnlineRecognizer recognizer;
    private Vad vad;
    private boolean modelReady = false;
    private boolean preparing = false;
    private String modelError = null;
    private boolean released = false;
    private boolean startWhenReady = false;
    private volatile boolean running = false;
    private volatile boolean stopRequested = false;
    private volatile boolean abortRequested = false;
    private volatile boolean wakeMode = false;
    private volatile boolean resetUtterance = false;
    private volatile Listener listener;
    private Thread worker;
    private Thread modelThread;

    public OfflineStt(Context context) {
        this.ctx = context.getApplicationContext();
        this.prefs = new Prefs(this.ctx);
    }

    /** Start loading the offline model in the background. Safe to call more than once. */
    public void prepare() {
        synchronized (lock) {
            prepareLocked();
        }
    }

    private void prepareLocked() {
        if (released || modelReady || preparing || modelError != null) {
            return;
        }
        preparing = true;
        modelThread = new Thread(this::loadModel, "SkySttModel");
        modelThread.start();
    }

    public boolean isActive() {
        synchronized (lock) {
            return running || startWhenReady;
        }
    }

    /** Start one listening session. Ends on the first final transcript, or on stop(). */
    public void start(Listener l) {
        startInternal(l, false);
    }

    /**
     * Start the wake-word listener ("Hey SkyPal"). The microphone stays in one session.
     * When the wake word comes alone, the session switches to listening for one command.
     * When the wake word and the command come together, onWake and onFinal both fire.
     */
    public void startWake(Listener l) {
        startInternal(l, true);
    }

    private void startInternal(Listener l, boolean wake) {
        boolean startNow = false;
        String err = null;
        synchronized (lock) {
            if (released || running || startWhenReady) {
                return;
            }
            listener = l;
            wakeMode = wake;
            if (modelError != null) {
                err = modelError;
                listener = null;
                wakeMode = false;
            } else if (modelReady) {
                startNow = true;
            } else {
                startWhenReady = true;
                prepareLocked();
            }
        }
        if (err != null) {
            final String message = err;
            if (l != null) {
                main.post(() -> l.onError(message));
            }
            return;
        }
        if (startNow) {
            startWorker();
        }
    }

    /** Switches an active wake listener to one command utterance in the same audio session. */
    public void focusCommand() {
        synchronized (lock) {
            if (released) {
                return;
            }
            wakeMode = false;
            if (running) {
                resetUtterance = true;
            }
        }
    }

    /** Stop listening, finish the current utterance, and send its final transcript if any. */
    public void stop() {
        Listener stopped = null;
        synchronized (lock) {
            if (startWhenReady) {
                startWhenReady = false;
                stopped = listener;
                listener = null;
            }
            if (running) {
                stopRequested = true;
            }
        }
        if (stopped != null) {
            final Listener fl = stopped;
            main.post(fl::onStopped);
        }
    }

    /** Stop immediately. No transcript is sent. */
    public void cancel() {
        synchronized (lock) {
            startWhenReady = false;
            stopRequested = true;
            abortRequested = true;
            listener = null;
        }
    }

    /** Free the model and all native memory. */
    public void release() {
        Thread mt;
        Thread w;
        synchronized (lock) {
            released = true;
            startWhenReady = false;
            stopRequested = true;
            abortRequested = true;
            listener = null;
            w = worker;
            mt = modelThread;
        }
        if (w != null) {
            try {
                w.join(800);
            } catch (InterruptedException ignore) {
            }
        }
        if (mt != null) {
            try {
                mt.join(1500);
            } catch (InterruptedException ignore) {
            }
        }
        releaseEngines();
    }

    // ---------- Model setup ----------

    private void loadModel() {
        try {
            deleteRecursive(new File(ctx.getFilesDir(), OLD_MODEL_DIR_NAME));
            ensureModelFiles();
            buildEngines();
        } catch (Throwable t) {
            Log.e(TAG, "Could not load offline speech model", t);
            final String message = "Offline speech model could not load. Reinstall the app and try again.";
            main.post(() -> finishLoading(message));
            return;
        }
        main.post(() -> finishLoading(null));
    }

    private void finishLoading(String error) {
        boolean startNow = false;
        boolean doRelease = false;
        Listener errListener = null;
        synchronized (lock) {
            preparing = false;
            if (released) {
                doRelease = true;
                startWhenReady = false;
            } else if (error != null) {
                modelError = error;
                startWhenReady = false;
                errListener = listener;
                listener = null;
            } else {
                modelReady = true;
                startNow = startWhenReady;
                startWhenReady = false;
            }
        }
        if (doRelease) {
            releaseEngines();
            return;
        }
        if (errListener != null) {
            final Listener fl = errListener;
            final String em = error;
            fl.onError(em);
            return;
        }
        if (startNow) {
            startWorker();
        }
    }

    private File modelDir() {
        return new File(ctx.getFilesDir(), MODEL_DIR_NAME);
    }

    private static String fileNameOf(String assetPath) {
        int i = assetPath.lastIndexOf('/');
        return i >= 0 ? assetPath.substring(i + 1) : assetPath;
    }

    private boolean filesOk(File dir) {
        for (String asset : ASSET_FILES) {
            File f = new File(dir, fileNameOf(asset));
            if (!f.isFile() || f.length() <= 0) {
                return false;
            }
        }
        return true;
    }

    private void ensureModelFiles() throws IOException {
        synchronized (MODEL_LOCK) {
            File dir = modelDir();
            File marker = new File(dir, ".ready");
            if (marker.isFile() && filesOk(dir)) {
                return;
            }
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("Could not create model folder");
            }
            AssetManager am = ctx.getAssets();
            byte[] buf = new byte[64 * 1024];
            for (String asset : ASSET_FILES) {
                String name = fileNameOf(asset);
                File out = new File(dir, name);
                File tmp = new File(dir, name + ".tmp");
                try (InputStream in = am.open(asset);
                     OutputStream os = new FileOutputStream(tmp)) {
                    int r;
                    while ((r = in.read(buf)) != -1) {
                        os.write(buf, 0, r);
                    }
                }
                if (out.exists() && !out.delete()) {
                    throw new IOException("Could not replace " + name);
                }
                if (!tmp.renameTo(out)) {
                    throw new IOException("Could not save " + name);
                }
            }
            try (FileOutputStream m = new FileOutputStream(marker)) {
                m.write(1);
            }
        }
    }

    private void buildEngines() {
        File dir = modelDir();
        String encoder = new File(dir, ENCODER_FILE).getAbsolutePath();
        String decoder = new File(dir, DECODER_FILE).getAbsolutePath();
        String joiner = new File(dir, JOINER_FILE).getAbsolutePath();
        String tokens = new File(dir, TOKENS_FILE).getAbsolutePath();
        String silero = new File(dir, VAD_FILE).getAbsolutePath();

        OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
        transducer.setEncoder(encoder);
        transducer.setDecoder(decoder);
        transducer.setJoiner(joiner);

        OnlineModelConfig modelConfig = new OnlineModelConfig();
        modelConfig.setTransducer(transducer);
        modelConfig.setTokens(tokens);
        modelConfig.setNumThreads(2);
        modelConfig.setProvider("cpu");
        modelConfig.setModelType("zipformer");
        modelConfig.setDebug(false);

        // Patient trailing-silence endpointing: a short pause in the middle of a command must not
        // end it. The command finishes after a full second of silence, or when the user taps stop.
        EndpointConfig endpoint = new EndpointConfig();
        endpoint.setRule1(new EndpointRule(true, 1.6f, 0.4f));
        endpoint.setRule2(new EndpointRule(true, 1.1f, 0.0f));
        endpoint.setRule3(new EndpointRule(false, 0.0f, (MAX_UTTERANCE_MS / 1000f) + 2.0f));

        FeatureConfig featureConfig = new FeatureConfig();
        featureConfig.setSampleRate(SAMPLE_RATE);
        featureConfig.setFeatureDim(80);
        featureConfig.setDither(0.0f);

        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.setFeatConfig(featureConfig);
        config.setModelConfig(modelConfig);
        config.setEndpointConfig(endpoint);
        config.setEnableEndpoint(true);
        config.setDecodingMethod("greedy_search");
        config.setMaxActivePaths(4);

        SileroVadModelConfig sileroConfig = new SileroVadModelConfig();
        sileroConfig.setModel(silero);
        sileroConfig.setThreshold(0.45f);
        sileroConfig.setMinSilenceDuration(0.7f);
        sileroConfig.setMinSpeechDuration(0.2f);
        sileroConfig.setWindowSize(FRAME_SAMPLES);
        sileroConfig.setMaxSpeechDuration(MAX_UTTERANCE_MS / 1000f);

        VadModelConfig vadConfig = new VadModelConfig();
        vadConfig.setSileroVadModelConfig(sileroConfig);
        vadConfig.setSampleRate(SAMPLE_RATE);
        vadConfig.setNumThreads(1);
        vadConfig.setProvider("cpu");
        vadConfig.setDebug(false);

        OnlineRecognizer r = new OnlineRecognizer(null, config);
        Vad v;
        try {
            v = new Vad(null, vadConfig);
        } catch (Throwable t) {
            try {
                r.release();
            } catch (Exception ignore) {
            }
            throw t;
        }
        synchronized (lock) {
            if (released) {
                try {
                    r.release();
                } catch (Exception ignore) {
                }
                try {
                    v.release();
                } catch (Exception ignore) {
                }
                return;
            }
            recognizer = r;
            vad = v;
        }
    }

    private void releaseEngines() {
        OnlineRecognizer r;
        Vad v;
        synchronized (lock) {
            r = recognizer;
            v = vad;
            recognizer = null;
            vad = null;
            modelReady = false;
        }
        if (r != null) {
            try {
                r.release();
            } catch (Exception ignore) {
            }
        }
        if (v != null) {
            try {
                v.release();
            } catch (Exception ignore) {
            }
        }
    }

    // ---------- Audio capture and recognition ----------

    private void startWorker() {
        synchronized (lock) {
            if (released || running || recognizer == null || vad == null) {
                return;
            }
            running = true;
            stopRequested = false;
            abortRequested = false;
            worker = new Thread(this::runAudio, "SkySttAudio");
            worker.start();
        }
    }

    private void runAudio() {
        final Listener l = listener;
        final OnlineRecognizer recog = recognizer;
        final Vad vadEngine = vad;

        AudioRecord rec = null;
        OnlineStream stream = null;
        boolean finalEmitted = false;
        boolean errorReported = false;
        String errorMessage = null;

        try {
            if (recog == null || vadEngine == null) {
                throw new IllegalStateException("Speech model is not ready");
            }
            int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            rec = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(Math.max(minBuf * 2, FRAME_SAMPLES * 2 * 8))
                    .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("Microphone is busy");
            }

            // VOICE_RECOGNITION gives clean speech audio for the recognizer and Whisper.
            // Do not attach echo cancel or noise suppress: on many phones they cut words.

            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("Could not start the microphone");
            }
            stream = recog.createStream("");
            if (l != null) {
                main.post(l::onReady);
            }

            short[] pcm = new short[FRAME_SAMPLES];
            float[] tail = new float[TAIL_MS * SAMPLE_RATE / 1000];
            ArrayDeque<float[]> preRoll = new ArrayDeque<>();
            String cloudKey = prefs.speechApiKey();
            boolean useCloud = cloudKey != null && !cloudKey.isEmpty();
            ByteArrayOutputStream uttPcm = new ByteArrayOutputStream();
            boolean inUtterance = false;
            long lastSpeechAt = 0L;
            long utteranceStart = 0L;
            long lastPartialAt = 0L;
            String lastPartialText = "";

            while (true) {
                if (abortRequested) {
                    break;
                }
                int n = rec.read(pcm, 0, FRAME_SAMPLES);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_DEAD_OBJECT) {
                        throw new IllegalStateException("Microphone stopped");
                    }
                    if (n == AudioRecord.ERROR_INVALID_OPERATION
                            || n == AudioRecord.ERROR_BAD_VALUE
                            || n == AudioRecord.ERROR) {
                        throw new IllegalStateException("Microphone read failed");
                    }
                    continue;
                }
                if (abortRequested) {
                    break;
                }
                float[] samples = new float[n];
                for (int i = 0; i < n; i++) {
                    samples[i] = pcm[i] / 32768.0f;
                }
                long now = SystemClock.uptimeMillis();

                if (resetUtterance) {
                    resetUtterance = false;
                    if (inUtterance) {
                        inUtterance = false;
                        lastPartialText = "";
                        recog.reset(stream);
                        preRoll.clear();
                        uttPcm.reset();
                    }
                }

                // Silero VAD acts as the noise gate.
                vadEngine.acceptWaveform(samples);
                boolean speech = vadEngine.isSpeechDetected();
                drainVadSegments(vadEngine);
                if (speech) {
                    lastSpeechAt = now;
                }

                if (!inUtterance) {
                    preRoll.addLast(samples);
                    while (preRoll.size() > PRE_ROLL_FRAMES) {
                        preRoll.removeFirst();
                    }
                    if (stopRequested) {
                        break;
                    }
                    if (speech) {
                        inUtterance = true;
                        utteranceStart = now;
                        lastSpeechAt = now;
                        lastPartialText = "";
                        uttPcm.reset();
                        for (float[] f : preRoll) {
                            stream.acceptWaveform(f, SAMPLE_RATE);
                            appendPcm(uttPcm, f);
                        }
                        preRoll.clear();
                        decodeReady(recog, stream);
                        String text = resultText(recog, stream);
                        if (!wakeMode && !text.isEmpty()) {
                            lastPartialText = text;
                            lastPartialAt = now;
                            emitPartial(l, text);
                        }
                    }
                    continue;
                }

                // Inside an utterance: feed the speech and the short silence tail to the recognizer.
                stream.acceptWaveform(samples, SAMPLE_RATE);
                appendPcm(uttPcm, samples);
                decodeReady(recog, stream);
                String text = resultText(recog, stream);
                if (!wakeMode && !text.isEmpty() && !text.equals(lastPartialText)
                        && (now - lastPartialAt) >= PARTIAL_MIN_MS) {
                    lastPartialText = text;
                    lastPartialAt = now;
                    emitPartial(l, text);
                }

                boolean endpoint = recog.isEndpoint(stream);
                boolean silenceEnd = !speech && (now - lastSpeechAt) >= END_SILENCE_MS;
                boolean maxLength = (now - utteranceStart) >= MAX_UTTERANCE_MS;
                if (stopRequested || endpoint || silenceEnd || maxLength) {
                    // Flush the last tokens, then emit the final transcript.
                    stream.acceptWaveform(tail, SAMPLE_RATE);
                    decodeReady(recog, stream);
                    String finalText = cleanOfflineText(resultText(recog, stream));
                    byte[] pcmBytes = uttPcm.toByteArray();
                    uttPcm.reset();
                    inUtterance = false;
                    lastPartialText = "";
                    recog.reset(stream);
                    preRoll.clear();
                    if (wakeMode) {
                        // Wake word stays on the phone: no cloud wait, so the bot wakes at once.
                        String wakeCmd = finalText.isEmpty() ? null : extractWakeCommand(finalText);
                        if (wakeCmd == null) {
                            // Not the wake phrase. Keep listening for it.
                            if (stopRequested) {
                                break;
                            }
                            continue;
                        }
                        wakeMode = false;
                        emitWake(l, wakeCmd);
                        if (wakeCmd.isEmpty()) {
                            // Wake word alone: keep the same session and listen for the command.
                            lastPartialText = "";
                            continue;
                        }
                        // The user said the wake word and the command together. Wake is already done.
                        // Use the cloud only to get the command words right for strong accents.
                        String cmd = wakeCmd;
                        if (useCloud) {
                            String cloudText = transcribeCloud(pcmBytes, cloudKey, prefs.voiceLang(), CLOUD_GRACE_OFFLINE_MS);
                            if (cloudText != null && !cloudText.isEmpty()) {
                                String cloudCmd = extractWakeCommand(cloudText);
                                if (cloudCmd != null && !cloudCmd.isEmpty()) {
                                    cmd = cloudCmd;
                                } else if (cloudCmd == null) {
                                    cmd = cloudText;
                                }
                            }
                        }
                        finalEmitted = true;
                        emitFinal(l, cmd);
                        break;
                    }
                    if (useCloud) {
                        // Show the offline words now, so the user sees text at once.
                        // Then replace them with the cloud words, which are better for accents.
                        if (!finalText.isEmpty()) {
                            emitPartial(l, finalText);
                        }
                        // The offline model has no digit tokens. When it shows a missing word marker,
                        // wait longer for the cloud so numbers such as "10 minutes" come through.
                        int grace = (finalText.isEmpty() || finalText.contains("\u2047"))
                                ? CLOUD_GRACE_EMPTY_MS : CLOUD_GRACE_OFFLINE_MS;
                        String cloudText = transcribeCloud(pcmBytes, cloudKey, prefs.voiceLang(), grace);
                        if (cloudText != null && !cloudText.isEmpty()) {
                            finalText = cloudText;
                        }
                    }
                    if (!finalText.isEmpty()) {
                        finalEmitted = true;
                        emitFinal(l, finalText);
                        break;
                    }
                    if (stopRequested) {
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Offline speech input failed", t);
            errorReported = true;
            errorMessage = friendlyError(t);
        } finally {
            closeResources(rec, stream);
        }

        boolean notifyStopped = false;
        Listener stopListener = null;
        synchronized (lock) {
            running = false;
            worker = null;
            wakeMode = false;
            resetUtterance = false;
            if (errorReported) {
                listener = null;
            } else if (!abortRequested && !finalEmitted) {
                stopListener = listener;
                listener = null;
                notifyStopped = true;
            } else {
                listener = null;
            }
        }
        if (errorReported) {
            emitError(l, errorMessage);
        } else if (notifyStopped && stopListener != null) {
            final Listener fl = stopListener;
            main.post(fl::onStopped);
        }
    }

    /**
     * Sends the utterance to Groq Whisper in the background and waits at most waitMs.
     * Returns the cloud text, or null when it is late or failed, so the caller can act at once
     * with the offline words. stop()/cancel() end the wait early.
     */
    private String transcribeCloud(byte[] pcm, final String apiKey, final String voiceLang, int waitMs) {
        final Object mon = new Object();
        final String[] out = {null};
        final boolean[] done = {false};
        Thread t = new Thread(() -> {
            String r = null;
            try {
                r = GroqWhisper.transcribe(pcm, apiKey, voiceLang);
            } catch (Throwable ignore) {
            }
            synchronized (mon) {
                out[0] = r;
                done[0] = true;
                mon.notifyAll();
            }
        }, "SkyCloudStt");
        t.setDaemon(true);
        t.start();
        long end = SystemClock.uptimeMillis() + Math.max(200, waitMs);
        synchronized (mon) {
            while (!done[0]) {
                long left = end - SystemClock.uptimeMillis();
                if (left <= 0 || abortRequested) {
                    return null;
                }
                try {
                    mon.wait(Math.min(left, 60L));
                } catch (InterruptedException e) {
                    return null;
                }
            }
            return out[0];
        }
    }

    private static void decodeReady(OnlineRecognizer recog, OnlineStream stream) {
        int guard = 0;
        while (recog.isReady(stream) && guard++ < 64) {
            recog.decode(stream);
        }
    }

    private static String resultText(OnlineRecognizer recog, OnlineStream stream) {
        try {
            OnlineRecognizerResult r = recog.getResult(stream);
            if (r == null || r.getText() == null) {
                return "";
            }
            return r.getText().trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Removes the model's missing-word marker (U+2047) and extra spaces. */
    private static String cleanOfflineText(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\u2047", " ").replaceAll("\\s+", " ").trim();
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteRecursive(k);
            }
        }
        // Best effort: an old model folder frees space after an app update.
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void drainVadSegments(Vad vad) {
        try {
            while (!vad.empty()) {
                vad.pop();
            }
        } catch (Exception ignore) {
        }
    }

    private void emitPartial(Listener l, String text) {
        if (l != null) {
            main.post(() -> l.onPartial(text));
        }
    }

    private void emitFinal(Listener l, String text) {
        if (l != null) {
            main.post(() -> l.onFinal(text));
        }
    }

    private void emitError(Listener l, String message) {
        if (l != null) {
            main.post(() -> l.onError(message));
        }
    }

    private void emitWake(Listener l, String command) {
        if (l != null) {
            main.post(() -> l.onWake(command));
        }
    }

    private static void appendPcm(ByteArrayOutputStream out, float[] samples) {
        byte[] buf = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            float v = samples[i];
            if (v > 1f) {
                v = 1f;
            } else if (v < -1f) {
                v = -1f;
            }
            int s = (int) (v * 32767f);
            buf[i * 2] = (byte) (s & 0xFF);
            buf[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        out.write(buf, 0, buf.length);
    }

    /** Returns the words after the wake phrase, "" if the wake phrase is alone, or null if absent. */
    static String extractWakeCommand(String text) {
        if (text == null) {
            return null;
        }
        String low = text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (low.isEmpty()) {
            return null;
        }
        for (String p : WAKE_PHRASES) {
            if (low.equals(p)) {
                return "";
            }
            if (low.startsWith(p + " ")) {
                return low.substring(p.length()).trim();
            }
        }
        // Tolerant match for accents and small speech errors.
        String[] toks = low.split(" ");
        int i = 0;
        if (i < toks.length && isWakeGreeting(toks[i])) {
            int joined = joinedWakeEnd(toks[i]);
            if (joined > 0) {
                i = 1;
                return joinRest(toks, i);
            }
            if (i + 1 < toks.length && (isWakeSky(toks[i + 1]) || joinedWakeEnd(toks[i + 1]) > 0)) {
                i++;
            } else {
                return null;
            }
        }
        if (i >= toks.length) {
            return null;
        }
        int joined = joinedWakeEnd(toks[i]);
        if (joined > 0) {
            i++;
            return joinRest(toks, i);
        }
        if (i + 1 < toks.length && isWakeSky(toks[i]) && isWakePal(toks[i + 1])) {
            i += 2;
            return joinRest(toks, i);
        }
        return null;
    }

    private static String joinRest(String[] toks, int from) {
        if (from >= toks.length) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < toks.length; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(toks[i]);
        }
        return sb.toString();
    }

    private static boolean isWakeGreeting(String s) {
        return s.equals("hey") || s.equals("hay") || s.equals("hi") || s.equals("high")
                || s.equals("hello") || s.equals("ok") || s.equals("okay") || s.equals("yo");
    }

    private static boolean isWakeSky(String s) {
        return s.equals("sky") || s.equals("ski") || s.equals("skye") || s.equals("skies")
                || s.equals("sky's") || s.equals("skype");
    }

    private static boolean isWakePal(String s) {
        return s.equals("pal") || s.equals("pall") || s.equals("paul") || s.equals("poll")
                || s.equals("pol") || s.equals("ball") || s.equals("call") || s.equals("pahl")
                || s.equals("paw") || s.equals("pa");
    }

    /** Returns >0 when one word holds greeting + sky + pal, for example "heyskypal". */
    private static int joinedWakeEnd(String tok) {
        String s = tok;
        if (isWakeGreeting(s)) {
            return 0;
        }
        for (String g : new String[]{"hello", "okay", "high", "hey", "hay", "hi", "ok", "yo"}) {
            if (s.startsWith(g) && s.length() > g.length()) {
                s = s.substring(g.length());
                break;
            }
        }
        if (!s.startsWith("sky") && !s.startsWith("ski")) {
            return 0;
        }
        String rest = s.startsWith("sky") ? s.substring(3) : s.substring(3);
        return isWakePal(rest) ? 1 : 0;
    }

    private static void closeResources(AudioRecord rec, OnlineStream stream) {
        if (rec != null) {
            try {
                if (rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop();
                }
            } catch (Exception ignore) {
            }
            try {
                rec.release();
            } catch (Exception ignore) {
            }
        }
        if (stream != null) {
            try {
                stream.release();
            } catch (Exception ignore) {
            }
        }
    }

    private static String friendlyError(Throwable t) {
        String msg = t.getMessage() == null ? "" : t.getMessage().toLowerCase();
        if (msg.contains("busy") || msg.contains("microphone") || msg.contains("record")) {
            return "Could not start the microphone. Close other apps that use it and try again.";
        }
        return "Offline speech could not start. Tap the mic and try again.";
    }
}
