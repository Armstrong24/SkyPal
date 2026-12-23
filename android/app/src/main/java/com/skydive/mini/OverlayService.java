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
    private static final int BUBBLE_DP = 62;
    private static final int SIDE_BTN_DP = 34;
    private static final int DOCK_PAD_DP = 8;
    private static final int DOCK_GAP_DP = 6;

    private static OverlayService instance;

    private Prefs prefs;
    private Brain brain;
    private ActionExecutor executor;
    private DeviceStt deviceStt;

    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private LinearLayout container;
    private LinearLayout row;
    private BotOrbView bubble;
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
    private Runnable pendingExec = null;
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
        deviceStt = new DeviceStt(this);
        deviceStt.prepare();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        startInForeground();
        showBubble();
        TapPointer.setStepListener(label -> main.post(() -> {
            if (!hidden) {
                showPill(label, 1600);
            }
        }));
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
        }, 120);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        TapPointer.setStepListener(null);
        if (brain != null) {
            brain.cancel();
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
        if (deviceStt != null) {
            deviceStt.cancel();
            deviceStt.release();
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
                .setContentText("Tap the orb or say Hey SkyPal. The pearl pointer shows each tap.")
                .setOngoing(true);
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    // ---------- Floating bubble ----------

    private int dockWidth() {
        return dp(SIDE_BTN_DP * 2 + BUBBLE_DP + DOCK_PAD_DP * 2 + DOCK_GAP_DP * 2);
    }

    private void showBubble() {
        container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);

        // One compact glass dock holds the stop button, the orb and the hide button.
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_float_dock);
        row.setPadding(dp(DOCK_PAD_DP), dp(6), dp(DOCK_PAD_DP), dp(6));
        if (Build.VERSION.SDK_INT >= 21) {
            row.setElevation(dp(12));
        }

        // Stop button (left side).
        btnStop = new ImageButton(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(SIDE_BTN_DP), dp(SIDE_BTN_DP));
        slp.rightMargin = dp(DOCK_GAP_DP);
        btnStop.setLayoutParams(slp);
        btnStop.setBackgroundResource(R.drawable.bg_stop_glass);
        btnStop.setImageResource(R.drawable.ic_stop);
        btnStop.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnStop.setPadding(dp(8), dp(8), dp(8), dp(8));
        btnStop.setContentDescription("Stop");
        btnStop.setAlpha(0.8f);
        if (Build.VERSION.SDK_INT >= 21) {
            btnStop.setElevation(dp(4));
        }
        btnStop.setOnClickListener(v -> stopEverything());

        // Main orb: tap to talk, drag to move, hold to close.
        bubble = new BotOrbView(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(BUBBLE_DP), dp(BUBBLE_DP));
        bubble.setLayoutParams(blp);
        bubble.setContentDescription("SkyPal orb. Tap to talk. Hold to close.");
        bubble.setMode(BotOrbView.MODE_IDLE);
        if (Build.VERSION.SDK_INT >= 21) {
            bubble.setElevation(dp(8));
        }
        bubble.setOnTouchListener(new BubbleTouch());

        // Hide button (right side).
        btnHide = new ImageButton(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(SIDE_BTN_DP), dp(SIDE_BTN_DP));
        hlp.leftMargin = dp(DOCK_GAP_DP);
        btnHide.setLayoutParams(hlp);
        btnHide.setBackgroundResource(R.drawable.bg_glass_circle);
        btnHide.setImageResource(R.drawable.ic_eye_off);
        btnHide.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnHide.setPadding(dp(8), dp(8), dp(8), dp(8));
        btnHide.setContentDescription("Hide the floating orb");
        btnHide.setAlpha(0.9f);
        if (Build.VERSION.SDK_INT >= 21) {
            btnHide.setElevation(dp(4));
        }
        btnHide.setOnClickListener(v -> hideFloating());

        row.addView(btnStop);
        row.addView(bubble);
        row.addView(btnHide);

        pill = new TextView(this);
        pill.setBackgroundResource(R.drawable.bg_pill);
        pill.setTextColor(0xFFF4F7FF);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pill.setPadding(dp(14), dp(7), dp(14), dp(7));
        pill.setGravity(Gravity.CENTER);
        pill.setMaxWidth(dp(300));
        pill.setElevation(dp(8));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8);
        pill.setLayoutParams(plp);
        pill.setVisibility(View.GONE);

        container.addView(row);
        container.addView(pill);

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        params.x = Math.max(0, (dm.widthPixels - dockWidth()) / 2);
        params.y = dp(20);
        try {
            wm.addView(container, params);
        } catch (Exception e) {
            Toast.makeText(this, "Could not show the floating orb. Allow display over other apps in Settings.",
                    Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        main.postDelayed(() -> showPill("Tap me or say \"Hey SkyPal\".", 3200), 220);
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
                        params.x = clamp(startX + (int) dx, 0,
                                Math.max(0, dm.widthPixels - dockWidth()));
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
        if (pendingExec != null) {
            showPill("Got it — doing it…", 1000);
            return;
        }
        if (busy) {
            showPill("One moment…", 1200);
            return;
        }
        if (listening) {
            deviceStt.stop();
        } else {
            startListening();
        }
    }

    /** Red stop button: stop listening, stop the running task, stop talking, close the pill. */
    private void stopEverything() {
        if (pendingExec != null) {
            main.removeCallbacks(pendingExec);
            pendingExec = null;
        }
        if (brain != null) {
            brain.cancel();
        }
        stopListeningQuiet();
        transcribing = false;
        busy = false;
        stopTts();
        if (bubble != null) {
            bubble.setAlpha(1f);
        }
        setBubbleMode(BotOrbView.MODE_IDLE);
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

    private BotOrbView fabDot;

    private void showFabDot() {
        removeFabDot();
        fabDot = new BotOrbView(this);
        fabDot.setMode(BotOrbView.MODE_IDLE);
        fabDot.setAlpha(0.72f);
        fabDot.setContentDescription("Show the floating orb");
        fabDot.setOnClickListener(v -> restoreFloating());
        WindowManager.LayoutParams fp = new WindowManager.LayoutParams(
                dp(38), dp(38),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        fp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        fp.x = clamp(savedX + (dockWidth() - dp(38)) / 2, 0,
                Math.max(0, dm.widthPixels - dp(38)));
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
            btnStop.setAlpha(active ? 1f : 0.78f);
            btnStop.setContentDescription(active ? "Stop the current task" : "Stop");
        }
        if (btnHide != null) {
            btnHide.setAlpha(0.9f);
        }
    }

    private void closeFloating() {
        stopListeningQuiet();
        stopTts();
        removeFabDot();
        Toast.makeText(this, "Floating bot off.", Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    private void setBubbleMode(int mode) {
        if (bubble != null) {
            bubble.setMode(mode);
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
        if (deviceStt == null || deviceStt.isActive()) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        wakeActive = true;
        deviceStt.startWake(sttListener);
    }

    private final DeviceStt.Listener sttListener = new DeviceStt.Listener() {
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
            setBubbleMode(BotOrbView.MODE_LISTEN);
            if (command == null || command.trim().isEmpty()) {
                showPill("Listening…", 0);
            }
        }

        @Override
        public void onPrompt(String prompt) {
            if (listening && prompt != null && !prompt.isEmpty()) {
                showPill(prompt, 0);
            }
        }

        @Override
        public void onVoiceLevel(String prompt) {
            // Show level state only while no partial transcript is on show.
            if (listening && (lastPartial == null || lastPartial.isEmpty())
                    && prompt != null && !prompt.isEmpty()) {
                showPill(prompt, 0);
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
        public void onEndpoint(String text) {
            // User stopped talking: clear "Got it — doing it" transition,
            // then onFinal runs the command (v2.14 listen-until-stop).
            if (text != null && !text.trim().isEmpty()) {
                beep(ToneGenerator.TONE_PROP_BEEP);
                if (bubble != null) {
                    setBubbleMode(BotOrbView.MODE_BUSY);
                }
                showPill("Got it — doing it…", 0);
            }
        }

        @Override
        public void onFinal(String text) {
            listening = false;
            transcribing = false;
            wakeActive = false;
            lastPartial = "";
            setBubbleMode(BotOrbView.MODE_IDLE);
            String clean = text == null ? "" : text.trim();
            if (!clean.isEmpty()) {
                // Brief, visible beat on "Got it — doing it…" so the user
                // sees listening correctly ended before actions start.
                if (pendingExec != null) {
                    main.removeCallbacks(pendingExec);
                }
                pendingExec = () -> {
                    pendingExec = null;
                    handleUser(clean);
                };
                main.postDelayed(pendingExec, 350);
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
            if (!busy) {
                setBubbleMode(BotOrbView.MODE_IDLE);
                showPill("Stopped. Tap the orb to talk.", 1800);
            }
            resumeWakeSoon();
        }

        @Override
        public void onError(String message) {
            listening = false;
            transcribing = false;
            wakeActive = false;
            lastPartial = "";
            if (!busy) {
                setBubbleMode(BotOrbView.MODE_IDLE);
                showPill(message == null ? "Voice input could not start. Tap the orb and try again." : message, 4000);
            }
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
        setBubbleMode(BotOrbView.MODE_LISTEN);
        if (wakeWasActive || (deviceStt != null && deviceStt.isActive())) {
            showPill("Listening…", 0);
            deviceStt.focusCommand();
            return;
        }
        showPill("Starting voice input…", 0);
        deviceStt.start(sttListener);
    }

    private void stopListeningQuiet() {
        if (pendingExec != null) {
            main.removeCallbacks(pendingExec);
            pendingExec = null;
        }
        main.removeCallbacks(resumeWake);
        if (deviceStt != null) {
            deviceStt.cancel();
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
        if (bubble != null) {
            bubble.setAlpha(0.94f);
        }
        setBubbleMode(BotOrbView.MODE_BUSY);
        updateControls();
        showPill("Working…", 0);
        brain.send(text, (reply, ms) -> {
            busy = false;
            if (bubble != null) {
                bubble.setAlpha(1f);
            }
            setBubbleMode(BotOrbView.MODE_IDLE);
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
