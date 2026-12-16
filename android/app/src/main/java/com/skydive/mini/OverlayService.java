package com.skydive.mini;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Foreground service that shows a small mic bubble on top of all apps.
 * Tap the bubble to talk. Drag to move it. Hold it to close it.
 * Two small buttons sit next to it: Stop (red) and Hide (eye).
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.skydive.mini.START_FLOATING";
    public static final String ACTION_STOP = "com.skydive.mini.STOP_FLOATING";

    private static final String CHANNEL_ID = "skydive_floating";
    private static final int NOTIF_ID = 41;
    private static final int BUBBLE_DP = 58;
    private static final int SIDE_BTN_DP = 38;

    private static OverlayService instance;

    private Prefs prefs;
    private Brain brain;
    private ActionExecutor executor;
    private CloudStt cloudStt;

    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private LinearLayout container;
    private LinearLayout row;
    private ImageButton bubble;
    private ImageButton btnStop;
    private ImageButton btnHide;
    private TextView pill;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer speech;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean listening = false;
    private boolean transcribing = false;
    private boolean busy = false;
    private boolean hidden = false;
    private boolean retriedSpeech = false;
    private int speechRetries = 0;
    private String lastPartial = "";
    private int savedX = 0;
    private int savedY = 0;

    private final Runnable hidePill = () -> {
        if (pill != null && !listening && !busy) {
            pill.setVisibility(View.GONE);
        }
    };

    public static boolean isRunning() {
        return instance != null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = new Prefs(this);
        executor = new ActionExecutor(this);
        brain = new Brain(this, prefs, executor);
        cloudStt = new CloudStt(this, prefs);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        startInForeground();
        showBubble();
        initTts();
        initSpeech();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // Start (or re-start) listening when the app asked for it.
        main.postDelayed(() -> {
            if (!busy && !listening && !transcribing) {
                if (hidden) {
                    restoreFloating();
                }
                startListening();
            }
        }, 350);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        main.removeCallbacksAndMessages(null);
        stopListeningQuiet();
        if (cloudStt != null) {
            cloudStt.cancel();
        }
        if (speech != null) {
            try {
                speech.destroy();
            } catch (Exception ignore) {
            }
            speech = null;
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignore) {
            }
            tts = null;
        }
        if (container != null && wm != null) {
            try {
                wm.removeView(container);
            } catch (Exception ignore) {
            }
            container = null;
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignore) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- Notification ----------

    private void startInForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Floating mic",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shows the SkyPal floating mic bubble.");
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("SkyPal floating bot is on")
                .setContentText("Tap the bot to talk. Red = stop. Eye = hide.")
                .setOngoing(true);
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    // ---------- Floating bubble ----------

    private void showBubble() {
        container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);

        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // Stop button (left side).
        btnStop = new ImageButton(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(SIDE_BTN_DP), dp(SIDE_BTN_DP));
        slp.rightMargin = dp(6);
        btnStop.setLayoutParams(slp);
        btnStop.setBackgroundResource(R.drawable.bg_stop_circle);
        btnStop.setImageResource(R.drawable.ic_stop);
        btnStop.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnStop.setPadding(dp(9), dp(9), dp(9), dp(9));
        btnStop.setContentDescription("Stop listening");
        btnStop.setAlpha(0.45f);
        if (Build.VERSION.SDK_INT >= 21) {
            btnStop.setElevation(dp(6));
        }
        btnStop.setOnClickListener(v -> stopEverything());

        // Main mic / logo button.
        int size = dp(BUBBLE_DP);
        bubble = new ImageButton(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(size, size);
        bubble.setLayoutParams(blp);
        bubble.setBackgroundResource(R.drawable.bg_bot);
        bubble.setImageResource(R.drawable.ic_bot_face);
        bubble.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(12);
        bubble.setPadding(pad, pad, pad, pad);
        bubble.setContentDescription("SkyPal bot. Tap to talk. Hold to close.");
        if (Build.VERSION.SDK_INT >= 21) {
            bubble.setElevation(dp(8));
        }

        // Hide button (right side).
        btnHide = new ImageButton(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(SIDE_BTN_DP), dp(SIDE_BTN_DP));
        hlp.leftMargin = dp(6);
        btnHide.setLayoutParams(hlp);
        btnHide.setBackgroundResource(R.drawable.bg_glass_circle);
        btnHide.setImageResource(R.drawable.ic_eye_off);
        btnHide.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnHide.setPadding(dp(9), dp(9), dp(9), dp(9));
        btnHide.setContentDescription("Hide the floating mic");
        btnHide.setAlpha(0.8f);
        if (Build.VERSION.SDK_INT >= 21) {
            btnHide.setElevation(dp(6));
        }
        btnHide.setOnClickListener(v -> hideFloating());

        row.addView(btnStop);
        row.addView(bubble);
        row.addView(btnHide);

        pill = new TextView(this);
        pill.setBackgroundResource(R.drawable.bg_pill);
        pill.setTextColor(0xFFF4F7FF);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pill.setPadding(dp(12), dp(6), dp(12), dp(6));
        pill.setGravity(Gravity.CENTER);
        pill.setMaxWidth(dp(280));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(6);
        pill.setLayoutParams(plp);
        pill.setVisibility(View.GONE);

        container.addView(row);
        container.addView(pill);

        bubble.setOnTouchListener(new BubbleTouch());

        int totalW = dp(SIDE_BTN_DP * 2 + BUBBLE_DP + 12);
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        params.x = Math.max(0, (dm.widthPixels - totalW) / 2);
        params.y = dp(28);
        try {
            wm.addView(container, params);
        } catch (Exception e) {
            Toast.makeText(this, "Could not show the floating mic. Allow display over other apps in Settings.",
                    Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        main.postDelayed(() -> showPill("Tap the bot to talk. Red = stop. Eye = hide.", 3500), 200);
    }

    private final class BubbleTouch implements View.OnTouchListener {
        private float downRawX, downRawY;
        private int startX, startY;
        private boolean moved, longFired;
        private final Runnable longPress = () -> {
            if (!moved && !longFired) {
                longFired = true;
                closeFloating();
            }
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = params.x;
                    startY = params.y;
                    moved = false;
                    longFired = false;
                    main.postDelayed(longPress, 650);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downRawX;
                    float dy = e.getRawY() - downRawY;
                    int slop = dp(6);
                    if (!moved && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        moved = true;
                        main.removeCallbacks(longPress);
                    }
                    if (moved && container != null) {
                        DisplayMetrics dm = getResources().getDisplayMetrics();
                        int totalW = dp(SIDE_BTN_DP * 2 + BUBBLE_DP + 12);
                        params.x = clamp(startX + (int) dx, 0,
                                Math.max(0, dm.widthPixels - totalW));
                        params.y = clamp(startY + (int) dy, 0,
                                Math.max(0, dm.heightPixels - dp(BUBBLE_DP + 90)));
                        try {
                            wm.updateViewLayout(container, params);
                        } catch (Exception ignore) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    main.removeCallbacks(longPress);
                    if (!moved && !longFired) {
                        onBubbleTap();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    main.removeCallbacks(longPress);
                    return true;
                default:
                    return false;
            }
        }
    }

    private void onBubbleTap() {
        if (busy) {
            showPill("One moment…", 1200);
            return;
        }
        if (transcribing) {
            showPill("Transcribing…", 1200);
            return;
        }
        if (listening) {
            if (cloudStt != null && cloudStt.isRecording()) {
                transcribing = true;
                cloudStt.stopAndTranscribe();
                showPill("Transcribing…", 0);
                updateControls();
            } else {
                stopListeningQuiet();
                setBubbleListening(false);
                showPill("Stopped. Tap the bot to talk.", 1800);
            }
        } else {
            startListening();
        }
    }

    /** Red stop button: stop listening, stop the upload, stop talking, close the pill. */
    private void stopEverything() {
        stopListeningQuiet();
        if (cloudStt != null) {
            cloudStt.cancel();
        }
        transcribing = false;
        busy = false;
        stopTts();
        if (bubble != null) {
            bubble.setAlpha(1f);
        }
        setBubbleListening(false);
        updateControls();
        if (pill != null) {
            pill.setVisibility(View.GONE);
        }
        showPill("Stopped.", 1400);
    }

    /** Eye button: fade the mic to a small dot. Tap the dot to show it again. */
    private void hideFloating() {
        stopEverything();
        hidden = true;
        savedX = params.x;
        savedY = params.y;
        if (pill != null) {
            pill.setVisibility(View.GONE);
        }
        // Make the big mic untouchable while hidden. A small soft dot shows instead.
        params.flags = params.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (container != null) {
            container.setVisibility(View.GONE);
            try {
                wm.updateViewLayout(container, params);
            } catch (Exception ignore) {
            }
        }
        showFabDot();
    }

    private ImageButton fabDot;

    private void showFabDot() {
        removeFabDot();
        fabDot = new ImageButton(this);
        fabDot.setBackgroundResource(R.drawable.bg_bot);
        fabDot.setImageResource(R.drawable.ic_bot_face);
        fabDot.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        fabDot.setPadding(dp(5), dp(5), dp(5), dp(5));
        fabDot.setAlpha(0.55f);
        fabDot.setContentDescription("Show the floating mic");
        fabDot.setOnClickListener(v -> restoreFloating());
        WindowManager.LayoutParams fp = new WindowManager.LayoutParams(
                dp(30), dp(30),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        fp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        fp.x = clamp(savedX + dp(SIDE_BTN_DP + BUBBLE_DP / 2), 0, Math.max(0, dm.widthPixels - dp(30)));
        fp.y = savedY;
        try {
            wm.addView(fabDot, fp);
        } catch (Exception ignore) {
        }
    }

    private void removeFabDot() {
        if (fabDot != null && wm != null) {
            try {
                wm.removeView(fabDot);
            } catch (Exception ignore) {
            }
        }
        fabDot = null;
    }

    private void restoreFloating() {
        removeFabDot();
        hidden = false;
        if (params != null) {
            params.flags = params.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            params.x = savedX;
            params.y = savedY;
            if (container != null) {
                container.setVisibility(View.VISIBLE);
                try {
                    wm.updateViewLayout(container, params);
                } catch (Exception ignore) {
                }
            }
        }
        showPill("SkyPal is back. Tap the bot to talk.", 1600);
    }

    private void updateControls() {
        boolean active = listening || transcribing || busy;
        if (btnStop != null) {
            btnStop.setAlpha(active ? 1f : 0.45f);
        }
        if (btnHide != null) {
            btnHide.setAlpha(0.8f);
        }
    }

    private void closeFloating() {
        stopListeningQuiet();
        if (cloudStt != null) {
            cloudStt.cancel();
        }
        stopTts();
        removeFabDot();
        Toast.makeText(this, "Floating bot off.", Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    private void setBubbleListening(boolean on) {
        if (bubble != null) {
            bubble.setBackgroundResource(on ? R.drawable.bg_bot_listen : R.drawable.bg_bot);
        }
        updateControls();
    }

    private void showPill(String text, long hideAfterMs) {
        if (pill == null || text == null || hidden) {
            return;
        }
        pill.setText(text);
        pill.setVisibility(View.VISIBLE);
        main.removeCallbacks(hidePill);
        if (hideAfterMs > 0) {
            main.postDelayed(hidePill, hideAfterMs);
        }
    }

    // ---------- Speech input ----------

    private void initSpeech() {
        if (speech != null) {
            try {
                speech.destroy();
            } catch (Exception ignore) {
            }
            speech = null;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(getApplicationContext())) {
            speech = null;
            return;
        }
        try {
            speech = SpeechRecognizer.createSpeechRecognizer(getApplicationContext());
            speech.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    showPill("Listening…", 0);
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                }

                @Override
                public void onError(int error) {
                    listening = false;
                    setBubbleListening(false);
                    String msg;
                    switch (error) {
                        case SpeechRecognizer.ERROR_NO_MATCH:
                        case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                            if (!retriedSpeech) {
                                retriedSpeech = true;
                                showPill("I did not catch that. Listening again…", 0);
                                main.postDelayed(() -> {
                                    if (!busy && !listening) {
                                        beginListening();
                                    }
                                }, 400);
                                return;
                            }
                            if (!lastPartial.isEmpty()) {
                                String t = lastPartial.trim();
                                lastPartial = "";
                                handleUser(t);
                                return;
                            }
                            msg = "I did not catch that. Tap the mic and try again.";
                            break;
                        case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                            msg = "Microphone permission is needed. Open the app and allow it.";
                            break;
                        case SpeechRecognizer.ERROR_NETWORK:
                        case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                        case SpeechRecognizer.ERROR_SERVER:
                        case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:
                            if (speechRetries < 2) {
                                speechRetries++;
                                showPill("Speech service hiccup. Retrying…", 0);
                                main.postDelayed(() -> {
                                    if (!busy && !listening) {
                                        beginListening();
                                    }
                                }, 800);
                                return;
                            }
                            if (!lastPartial.isEmpty()) {
                                String t = lastPartial.trim();
                                lastPartial = "";
                                handleUser(t);
                                return;
                            }
                            msg = "Speech needs a network connection. Try again.";
                            break;
                        case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                            msg = "The speech service is busy. Tap the mic again.";
                            break;
                        default:
                            msg = "Speech stopped (" + error + "). Tap the mic and try again.";
                            break;
                    }
                    showPill(msg, 3500);
                }

                @Override
                public void onResults(Bundle results) {
                    ArrayList<String> list = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    listening = false;
                    setBubbleListening(false);
                    if (list != null && !list.isEmpty()) {
                        String text = list.get(0) == null ? "" : list.get(0).trim();
                        lastPartial = "";
                        if (!text.isEmpty()) {
                            handleUser(text);
                            return;
                        }
                    }
                    showPill("I did not catch that. Tap the mic and try again.", 3500);
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults == null ? null
                            : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty() && list.get(0) != null) {
                        lastPartial = list.get(0).trim();
                        showPill("“" + lastPartial + "”", 0);
                    }
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });
        } catch (Exception e) {
            speech = null;
        }
    }

    private void startListening() {
        retriedSpeech = false;
        speechRetries = 0;
        lastPartial = "";
        if (cloudStt != null && cloudStt.isAvailable()) {
            beginCloudListening();
        } else {
            beginListening();
        }
    }

    private void beginCloudListening() {
        if (busy || listening || transcribing) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showPill("Microphone permission is needed. Open the app and allow it.", 4000);
            return;
        }
        stopTts();
        listening = true;
        setBubbleListening(true);
                    showPill("Listening… tap the bot or the red stop button to stop", 0);
        cloudStt.start(new CloudStt.Listener() {
            @Override
            public void onReady() {
                showPill("Listening… tap the bot or the red stop button to stop", 0);
            }

            @Override
            public void onTranscribed(String text) {
                listening = false;
                transcribing = false;
                setBubbleListening(false);
                if (text != null && !text.isEmpty()) {
                    handleUser(text);
                } else {
                    showPill("I did not catch that. Tap the mic and try again.", 3500);
                }
            }

            @Override
            public void onError(String message) {
                listening = false;
                transcribing = false;
                setBubbleListening(false);
                showPill(message, 4000);
            }
        });
    }

    private void beginListening() {
        if (busy || listening || transcribing) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showPill("Microphone permission is needed. Open the app and allow it.", 4000);
            return;
        }
        stopTts();
        initSpeech();
        if (speech == null) {
            showPill("Speech recognition is not available on this phone.", 4000);
            return;
        }
        String lang = prefs.voiceLang();
        if (lang == null || lang.isEmpty()) {
            lang = Locale.getDefault().toLanguageTag();
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2200);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800);
        try {
            speech.startListening(i);
            listening = true;
            setBubbleListening(true);
            showPill("Listening…", 0);
        } catch (Exception e) {
            listening = false;
            setBubbleListening(false);
            showPill("Could not start the microphone. Tap the mic and try again.", 3500);
        }
    }

    private void stopListeningQuiet() {
        if (speech != null) {
            try {
                speech.stopListening();
                speech.cancel();
            } catch (Exception ignore) {
            }
        }
        listening = false;
        updateControls();
    }

    // ---------- Thinking and talking ----------

    private void handleUser(String text) {
        if (busy) {
            return;
        }
        busy = true;
        transcribing = false;
        bubble.setAlpha(0.55f);
        updateControls();
        showPill("Thinking…", 0);
        brain.send(text, reply -> {
            busy = false;
            bubble.setAlpha(1f);
            updateControls();
            speak(reply);
            showPill(reply, 6000);
        });
    }

    private void initTts() {
        tts = new TextToSpeech(getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                ttsReady = true;
                try {
                    tts.setLanguage(Locale.getDefault());
                } catch (Exception ignore) {
                }
            }
        });
    }

    private void speak(String text) {
        if (!prefs.ttsEnabled() || !ttsReady || tts == null || text == null) {
            return;
        }
        String clean = text.replaceAll("[*_`#>|]", " ").replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) {
            return;
        }
        try {
            tts.setSpeechRate(Math.max(0.5f, Math.min(1.8f, prefs.ttsRate())));
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "skydive");
        } catch (Exception ignore) {
        }
    }

    private void stopTts() {
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignore) {
            }
        }
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
