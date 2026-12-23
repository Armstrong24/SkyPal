package com.skydive.mini;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private Prefs prefs;
    private Brain brain;
    private ActionExecutor executor;
    private DeviceStt deviceStt;

    private LinearLayout transcript;
    private ScrollView scroll;
    private TextView status;
    private View statusDot;
    private ProgressBar levelBar;
    private TextView levelLabel;
    private Runnable pendingExec = null;
    private EditText input;
    private BotOrbView btnMic;
    private ImageButton btnSend;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean listening = false;
    private boolean busy = false;
    private String lastPartial = "";
    private boolean startAfterPermission = false;
    private boolean pendingOverlayStart = false;
    private boolean pendingAudioForOverlay = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new Prefs(this);
        executor = new ActionExecutor(this);
        brain = new Brain(this, prefs, executor);
        deviceStt = new DeviceStt(this);

        transcript = findViewById(R.id.transcript);
        scroll = findViewById(R.id.scroll);
        status = findViewById(R.id.status);
        statusDot = findViewById(R.id.statusDot);
        levelBar = findViewById(R.id.levelBar);
        levelLabel = findViewById(R.id.levelLabel);
        input = findViewById(R.id.input);
        btnMic = findViewById(R.id.btnMic);
        btnSend = findViewById(R.id.btnSend);

        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, SettingsActivity.class)));
        findViewById(R.id.btnHistory).setOnClickListener(v -> showHistory());

        btnMic.setOnClickListener(v -> requestFloatingMic());

        bindChip(R.id.chipAmazon, "In Amazon tap on Search and type iPhone 16");
        bindChip(R.id.chipCalculator, "Open calculator and 12 times 8");
        bindChip(R.id.chipYoutube, "Open YouTube and search lofi beats");
        bindChip(R.id.chipTimer, "Set a timer for 5 minutes");
        bindChip(R.id.chipWhats, "Open WhatsApp");

        btnSend.setOnClickListener(v -> sendTyped());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                sendTyped();
                return true;
            }
            return false;
        });

        initTts();

        addBubble("Hi, I'm SkyPal. Tap the orb to float me on your screen. A soft pearl pointer shows every tap, type and swipe, so you can watch what I do.", false);
        if (prefs.apiKey().isEmpty()) {
            addBubble("Phone actions work with no key. Add a free key in Settings for questions and longer tasks.", false);
        }

        if (Intent.ACTION_ASSIST.equals(getIntent().getAction())) {
            getIntent().setAction(null);
            new Handler(Looper.getMainLooper()).postDelayed(this::requestFloatingMic, 450);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_ASSIST.equals(intent.getAction())) {
            intent.setAction(null);
            requestFloatingMic();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingOverlayStart && Settings.canDrawOverlays(this)) {
            pendingOverlayStart = false;
            startFloatingMic();
        }
    }

    // ---------- Floating mic ----------

    private void requestFloatingMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingAudioForOverlay = true;
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.POST_NOTIFICATIONS}, 101);
            } else {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 101);
            }
            return;
        }
        startFloatingMic();
    }

    private void startFloatingMic() {
        if (!Settings.canDrawOverlays(this)) {
            pendingOverlayStart = true;
            new AlertDialog.Builder(this)
                    .setTitle("Allow the floating bot")
                    .setMessage("SkyPal needs the \"Display over other apps\" permission to show the bot on top of other apps. On the next screen, turn on \"Allow display over other apps\" for SkyPal, then come back to the app.")
                    .setPositiveButton("Open settings", (d, w) -> {
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            setStatus("Could not open the permission screen. Open phone Settings, then Apps, then SkyPal.");
                        }
                    })
                    .setNegativeButton("Cancel", (d, w) -> pendingOverlayStart = false)
                    .setOnCancelListener(d -> pendingOverlayStart = false)
                    .show();
            return;
        }
        Intent si = new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_START);
        try {
            startForegroundService(si);
        } catch (Exception e) {
            setStatus("Could not start the floating bot.");
            return;
        }
        setStatus("Floating bot is on. Tap the orb or say Hey SkyPal. The pearl pointer shows each tap.");
    }

    private void bindChip(int id, final String command) {
        View chip = findViewById(id);
        if (chip != null) {
            chip.setOnClickListener(v -> {
                if (busy) {
                    setStatus("One task is still running. Wait, or tap the red Stop button on the floating bot.");
                    return;
                }
                input.setText(command);
                sendTyped();
            });
        }
    }

    // ---------- Speech input ----------

    private void startListening() {
        if (busy) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 100);
            return;
        }
        stopTts();
        listening = true;
        lastPartial = "";
        btnMic.setMode(BotOrbView.MODE_LISTEN);
        setStatus("Starting voice input…");
        deviceStt.start(new DeviceStt.Listener() {
            @Override
            public void onReady() {
                if (listening) {
                    setStatus("Listening… speak your full command, then pause. Tap the mic to finish now.");
                }
            }

            @Override
            public void onPrompt(String prompt) {
                if (listening && prompt != null && !prompt.isEmpty()) {
                    setStatus(prompt);
                }
            }

            @Override
            public void onVoiceLevel(String prompt) {
                if (listening && (lastPartial == null || lastPartial.isEmpty())
                        && prompt != null && !prompt.isEmpty()) {
                    setStatus(prompt);
                }
            }

            @Override
            public void onMicLevel(AudioLevel.Level level, int segments, float level01, String prompt) {
                if (listening) {
                    updateLevel(level, segments, level01);
                }
            }

            @Override
            public void onEndpoint(String text) {
                if (text != null && !text.trim().isEmpty()) {
                    setStatus("Got it — doing it…");
                    updateLevel(AudioLevel.Level.LISTENING, AudioLevel.SEGMENTS, 1f);
                    btnMic.setMode(BotOrbView.MODE_BUSY);
                }
            }

            @Override
            public void onPartial(String text) {
                if (!listening || text == null || text.isEmpty()) {
                    return;
                }
                lastPartial = text;
                setStatus("“" + text + "”");
            }

            @Override
            public void onFinal(String text) {
                resetListening();
                lastPartial = "";
                String clean = text == null ? "" : text.trim();
                if (!clean.isEmpty()) {
                    if (pendingExec != null && status != null) {
                        status.removeCallbacks(pendingExec);
                    }
                    pendingExec = () -> {
                        pendingExec = null;
                        handleUser(clean);
                    };
                    btnMic.setMode(BotOrbView.MODE_BUSY);
                    if (status != null) {
                        status.postDelayed(pendingExec, 350);
                    } else {
                        handleUser(clean);
                    }
                } else {
                    setStatus("I did not catch that. Tap the mic and try again.");
                    updateLevel(AudioLevel.Level.LISTENING, 0, 0f);
                }
            }

            @Override
            public void onStopped() {
                resetListening();
                lastPartial = "";
                setStatus("Tap the mic and speak");
            }

            @Override
            public void onError(String message) {
                resetListening();
                lastPartial = "";
                setStatus(message == null ? "Voice input could not start. Tap the mic and try again." : message);
            }
        });
    }

    private void updateLevel(AudioLevel.Level level, int segments, float level01) {
        if (levelBar != null) {
            levelBar.setProgress(Math.max(0, Math.min(100, Math.round(level01 * 100))));
        }
        if (levelLabel != null) {
            levelLabel.setText(AudioLevel.label(level) + " " + AudioLevel.segmentBar(segments)
                    + " " + Math.round(level01 * 100) + "%");
        }
    }

    private void stopListening() {
        if (pendingExec != null && status != null) {
            status.removeCallbacks(pendingExec);
            pendingExec = null;
        }
        if (deviceStt.isActive()) {
            setStatus("Stopping…");
            deviceStt.stop();
        } else {
            resetListening();
        }
    }

    private void cancelListening() {
        if (pendingExec != null && status != null) {
            status.removeCallbacks(pendingExec);
            pendingExec = null;
        }
        deviceStt.cancel();
        resetListening();
        lastPartial = "";
    }

    private void resetListening() {
        listening = false;
        if (!busy) {
            btnMic.setMode(BotOrbView.MODE_IDLE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 101) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            pendingAudioForOverlay = false;
            if (granted) {
                startFloatingMic();
            } else {
                setStatus("Microphone permission is needed for the floating mic. You can still type below.");
            }
        }
        if (requestCode == 100) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && startAfterPermission) {
                startAfterPermission = false;
                startListening();
            } else if (!granted) {
                startAfterPermission = false;
                setStatus("Microphone permission is needed to listen. You can still type below.");
            }
        }
    }

    // ---------- Conversation ----------

    private void sendTyped() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        if (busy) {
            setStatus("One task is still running. Wait, or tap the red Stop button on the floating bot.");
            return;
        }
        input.setText("");
        input.clearFocus();
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        } catch (Exception ignore) {
        }
        if (listening) {
            cancelListening();
        }
        handleUser(text);
    }

    private void handleUser(String text) {
        if (busy) {
            return;
        }
        if (listening) {
            cancelListening();
        }
        stopTts();
        addBubble(text, true);
        busy = true;
        btnMic.setEnabled(false);
        btnMic.setAlpha(0.82f);
        btnMic.setMode(BotOrbView.MODE_BUSY);
        setStatus("Thinking…");

        brain.send(text, (reply, ms) -> {
            busy = false;
            btnMic.setEnabled(true);
            btnMic.setAlpha(1f);
            btnMic.setMode(BotOrbView.MODE_IDLE);
            addBubble(reply, false);
            setStatus(String.format(Locale.US, "Done in %.1fs. Tap the orb and speak.", ms / 1000f));
            speak(reply);
        });
    }

    /** Shows the newest 20 commands with the reply and the time they took. */
    private void showHistory() {
        final List<HistoryStore.Item> items = HistoryStore.list(this);
        if (items.isEmpty()) {
            Toast.makeText(this, "No commands yet. Give SkyPal a command first.", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] labels = new String[items.size()];
        SimpleDateFormat fmt = new SimpleDateFormat("MMM d, h:mm a", Locale.getDefault());
        for (int i = 0; i < items.size(); i++) {
            HistoryStore.Item it = items.get(i);
            String secs = String.format(Locale.US, "%.1fs", it.ms / 1000f);
            labels[i] = fmt.format(new Date(it.time)) + "  ·  " + secs + "\n"
                    + it.command + "\n" + it.reply;
        }
        ListView list = new ListView(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(getColor(R.color.text));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                tv.setPadding(dp(20), dp(10), dp(20), dp(10));
                return tv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            HistoryStore.Item it = items.get(position);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SkyPal command", it.command));
            }
            input.setText(it.command);
            input.setSelection(input.getText().length());
            input.requestFocus();
            try {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Exception ignore) {
            }
            setStatus("Old command copied and put in the box. Edit it and tap send.");
        });
        new AlertDialog.Builder(this)
                .setTitle("Recent commands")
                .setView(list)
                .setPositiveButton("Clear history", (d, w) -> {
                    HistoryStore.clear(this);
                    Toast.makeText(this, "History cleared.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------- Text to speech ----------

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

    // ---------- UI helpers ----------

    private void setStatus(String text) {
        status.setText(text);
        String low = text == null ? "" : text.toLowerCase(Locale.ROOT);
        int dot = R.drawable.bg_dot;
        if (low.contains("listening") || low.contains("speak your full command") || low.contains("listening…")) {
            dot = R.drawable.bg_dot_live;
        } else if (low.contains("thinking") || low.contains("starting") || low.contains("stopping")) {
            dot = R.drawable.bg_dot_busy;
        }
        if (statusDot != null) {
            statusDot.setBackgroundResource(dot);
        }
    }

    private void addBubble(String text, boolean isUser) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTextColor(getColor(R.color.text));
        tv.setLineSpacing(0f, 1.14f);
        int padH = dp(15);
        int padV = dp(11);
        tv.setPadding(padH, padV, padH, padV);
        tv.setBackgroundResource(isUser ? R.drawable.bg_bubble_user : R.drawable.bg_card);
        tv.setElevation(dp(2));
        int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.80f);
        tv.setMaxWidth(maxW);

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (isUser) {
            wrapper.setGravity(Gravity.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(34), dp(5), 0, dp(8));
            tv.setLayoutParams(lp);
            // Tap = copy the command. Hold = put it back in the box to edit and send.
            tv.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("SkyPal command", text));
                    Toast.makeText(this, "Copied. Hold the message to put it in the box.", Toast.LENGTH_SHORT).show();
                    setStatus("Copied earlier message. Hold it to put it in the box.");
                }
            });
            tv.setOnLongClickListener(v -> {
                input.setText(text);
                input.setSelection(input.getText().length());
                input.requestFocus();
                try {
                    android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                    }
                } catch (Exception ignore) {
                }
                setStatus("Earlier message is in the box. Edit it and tap send.");
                return true;
            });
            wrapper.addView(tv);
        } else {
            wrapper.setGravity(Gravity.START);
            TextView tag = new TextView(this);
            tag.setText("SKYPAL");
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tag.setTextColor(getColor(R.color.accent2));
            tag.setLetterSpacing(0.14f);
            tag.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMargins(dp(6), dp(4), 0, dp(4));
            tag.setLayoutParams(tlp);
            wrapper.addView(tag);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(26), dp(10));
            tv.setLayoutParams(lp);
            // Tap a reply to copy it.
            tv.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("SkyPal reply", text));
                    Toast.makeText(this, "Copied reply.", Toast.LENGTH_SHORT).show();
                    setStatus("Copied the reply.");
                }
            });
            wrapper.addView(tv);
        }
        transcript.addView(wrapper);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    @Override
    protected void onDestroy() {
        if (deviceStt != null) {
            deviceStt.cancel();
            deviceStt.release();
        }
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignore) {
            }
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }
}
