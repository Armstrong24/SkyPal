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
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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

import java.util.Locale;

/**
 * Foreground service that shows a small mic bubble on top of all apps.
 * Tap the bubble to talk. Drag to move it. Hold it to close it.
 * Two small buttons sit next to it: Stop (red) and Hide (eye).
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.skydive.mini.START_FLOATING";
    public static final String ACTION_ARM = "com.skydive.mini.ARM_WAKE";
    public static final String ACTION_STOP = "com.skydive.mini.STOP_FLOATING";

    private static final String CHANNEL_ID = "skydive_floating";
    private static final int NOTIF_ID = 41;
    private static final int BUBBLE_DP = 58;
    private static final int SIDE_BTN_DP = 38;

    private static OverlayService instance;

    private Prefs prefs;
    private Brain brain;
    private ActionExecutor executor;
    private OfflineStt offlineStt;

    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private LinearLayout container;
    private LinearLayout row;
    private ImageButton bubble;
    private ImageButton btnStop;
    private ImageButton btnHide;
    private TextView pill;

    private final Handler main = new Handler(Looper.getMainLooper());
    private ToneGenerator tones;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean listening = false;
    private boolean transcribing = false;
    private boolean busy = false;
    private boolean hidden = false;
    private boolean wakeActive = false;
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
        offlineStt = new OfflineStt(this);
        offlineStt.prepare();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        startInForeground();
        showBubble();
        initTts();
        try {
            tones = new ToneGenerator(AudioManager.STREAM_MUSIC, 55);
        } catch (Exception ignore) {
            tones = null;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_ARM.equals(action) || action == null) {
            // Wake-word mode: keep the microphone ready and wait for "Hey SkyPal".
            if (hidden) {
                restoreFloatingQuiet();
            }
            if (action != null) {
                showPill("Say \"Hey SkyPal\" to talk.", 3000);
            }
            resumeWakeSoon();
            return START_STICKY;
        }
        // ACTION_START: the user tapped the big mic. Listen for one command now.
        main.postDelayed(() -> {
            if (!busy && !listening && !transcribing) {
                if (hidden) {
                    restoreFloating();
                }
                startListening();
            }
        }, 350);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        main.removeCallbacksAndMessages(null);
        stopListeningQuiet();
        if (tones != null) {
            try {
                tones.release();
            } catch (Exception ignore) {
            }
            tones = null;
        }
        if (offlineStt != null) {
            offlineStt.cancel();
            offlineStt.release();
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
                .setContentText("Tap the bot or say Hey SkyPal. Red = stop. Eye = hide.")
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
        main.postDelayed(() -> showPill("Tap the bot or say \"Hey SkyPal\". Red = stop. Eye = hide.", 3500), 200);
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
        if (listening) {
            offlineStt.stop();
        } else {
            startListening();
        }
    }

    /** Red stop button: stop listening, stop the upload, stop talking, close the pill. */
    private void stopEverything() {
        stopListeningQuiet();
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
        resumeWakeSoon();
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

    private void restoreFloatingQuiet() {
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
    }

    private void restoreFloating() {
        restoreFloatingQuiet();
        showPill("SkyPal is back. Tap the bot or say \"Hey SkyPal\".", 1600);
        resumeWakeSoon();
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

    // ---------- Speech input and wake word ----------

    private final Runnable resumeWake = () -> maybeStartWake();

    private void resumeWakeSoon() {
        main.removeCallbacks(resumeWake);
        main.postDelayed(resumeWake, 900);
    }

    private void maybeStartWake() {
        if (busy || listening || transcribing || wakeActive) {
            return;
        }
        if (prefs == null || !prefs.wakeWordEnabled()) {
            return;
        }
        if (offlineStt == null || offlineStt.isActive()) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        wakeActive = true;
        offlineStt.startWake(sttListener);
    }

    private final OfflineStt.Listener sttListener = new OfflineStt.Listener() {
        @Override
        public void onReady() {
            if (listening) {
                showPill("Listening… finish your command, then pause. Tap the red button to finish now.", 0);
            }
        }

        @Override
        public void onWake(String command) {
            wakeActive = false;
            listening = true;
            beep(ToneGenerator.TONE_PROP_BEEP);
            if (hidden) {
                restoreFloatingQuiet();
            }
            stopTts();
            setBubbleListening(true);
            if (command == null || command.trim().isEmpty()) {
                showPill("Listening…", 0);
            }
        }

        @Override
        public void onPartial(String text) {
            if (!listening || text == null || text.isEmpty()) {
                return;
            }
            lastPartial = text;
            showPill("“" + text + "”", 0);
        }

        @Override
        public void onFinal(String text) {
            listening = false;
            transcribing = false;
            wakeActive = false;
            lastPartial = "";
            setBubbleListening(false);
            String clean = text == null ? "" : text.trim();
            if (!clean.isEmpty()) {
                handleUser(clean);
            } else {
                showPill("I did not catch that. Tap the mic and try again.", 3500);
                resumeWakeSoon();
            }
        }

        @Override
        public void onStopped() {
            listening = false;
            transcribing = false;
            wakeActive = false;
            lastPartial = "";
            setBubbleListening(false);
            if (!busy) {
                showPill("Stopped. Tap the bot to talk.", 1800);
            }
            resumeWakeSoon();
        }

        @Override
        public void onError(String message) {
            listening = false;
            transcribing = false;
            wakeActive = false;
            lastPartial = "";
            setBubbleListening(false);
            showPill(message == null ? "Offline speech could not start. Tap the mic and try again." : message, 4000);
            resumeWakeSoon();
        }
    };

    private void startListening() {
        lastPartial = "";
        beginListening();
    }

    private void beginListening() {
        if (busy || listening) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showPill("Microphone permission is needed. Open the app and allow it.", 4000);
            return;
        }
        stopTts();
        main.removeCallbacks(resumeWake);
        boolean wakeWasActive = wakeActive;
        wakeActive = false;
        listening = true;
        setBubbleListening(true);
        if (wakeWasActive || (offlineStt != null && offlineStt.isActive())) {
            showPill("Listening…", 0);
            offlineStt.focusCommand();
            return;
        }
        showPill("Starting offline speech…", 0);
        offlineStt.start(sttListener);
    }

    private void stopListeningQuiet() {
        main.removeCallbacks(resumeWake);
        if (offlineStt != null) {
            offlineStt.cancel();
        }
        wakeActive = false;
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
        brain.send(text, (reply, ms) -> {
            busy = false;
            bubble.setAlpha(1f);
            updateControls();
            beep(ToneGenerator.TONE_PROP_BEEP2);
            speak(reply);
            String timing = String.format(Locale.US, "%.1fs", ms / 1000f);
            showPill(reply + "  ·  " + timing, 6000);
            resumeWakeSoon();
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

    /** Short soft tone, like MuseDive's cue tones: one on wake, a different one when the task ends. */
    private void beep(int type) {
        if (tones == null) {
            return;
        }
        try {
            tones.startTone(type, 120);
        } catch (Exception ignore) {
        }
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
