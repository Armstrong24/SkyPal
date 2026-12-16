package com.skydive.mini;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {

    private Prefs prefs;
    private Brain brain;
    private ActionExecutor executor;
    private CloudStt cloudStt;

    private LinearLayout transcript;
    private ScrollView scroll;
    private TextView status;
    private EditText input;
    private ImageButton btnMic;
    private ImageButton btnSend;

    private SpeechRecognizer speech;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean listening = false;
    private boolean busy = false;
    private String lastPartial = "";
    private boolean retriedSpeech = false;
    private int speechRetries = 0;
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
        cloudStt = new CloudStt(this, prefs);

        transcript = findViewById(R.id.transcript);
        scroll = findViewById(R.id.scroll);
        status = findViewById(R.id.status);
        input = findViewById(R.id.input);
        btnMic = findViewById(R.id.btnMic);
        btnSend = findViewById(R.id.btnSend);

        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, SettingsActivity.class)));

        btnMic.setOnClickListener(v -> requestFloatingMic());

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
        initSpeech();

        addBubble("Hi, I am SkyPal. Tap the bot to turn on the floating bot. It stays at the top of your screen when you open other apps. Tap it and tell me what to do. Try: \"Search for cats on YouTube\", \"Message Alex on WhatsApp saying I am late\", or \"Open calculator and 12 times 8\".", false);
        if (prefs.apiKey().isEmpty()) {
            addBubble("Phone actions work now with no key. For questions, open Settings and paste a free Groq, Gemini, or OpenRouter key.", false);
        }

        if (Intent.ACTION_ASSIST.equals(getIntent().getAction())) {
            new Handler(Looper.getMainLooper()).postDelayed(this::requestFloatingMic, 450);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_ASSIST.equals(intent.getAction())) {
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
                    .setNegativeButton("Cancel", null)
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
        setStatus("Floating bot is on. Tap the face at the top of the screen to talk. Use the red stop button to stop and the eye button to hide.");
        moveTaskToBack(true);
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
                    setStatus("Listening…");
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
                    resetListening();
                    String msg;
                    switch (error) {
                        case SpeechRecognizer.ERROR_NO_MATCH:
                        case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                            if (!lastPartial.isEmpty()) {
                                String t = lastPartial.trim();
                                lastPartial = "";
                                handleUser(t);
                                return;
                            }
                            msg = "I did not catch that. Tap the mic and try again.";
                            break;
                        case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                            msg = "Microphone permission is needed to listen.";
                            break;
                        case SpeechRecognizer.ERROR_NETWORK:
                        case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                        case SpeechRecognizer.ERROR_SERVER:
                        case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:
                            // Save the last partial text so the user loses less.
                            msg = "Speech recognition needs a network connection. Type below instead.";
                            break;
                        case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                            msg = "The speech recognizer is busy. Try again in a moment.";
                            break;
                        default:
                            msg = "Speech recognition stopped (" + error + "). Tap the mic and try again, or type below.";
                            break;
                    }
                    setStatus(msg);
                }

                @Override
                public void onResults(Bundle results) {
                    ArrayList<String> list = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    resetListening();
                    if (list != null && !list.isEmpty()) {
                        String text = list.get(0) == null ? "" : list.get(0).trim();
                        lastPartial = "";
                        if (!text.isEmpty()) {
                            handleUser(text);
                            return;
                        }
                    }
                    setStatus("I did not catch that. Tap the mic and try again.");
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults == null ? null
                            : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty() && list.get(0) != null) {
                        lastPartial = list.get(0).trim();
                        setStatus("“" + lastPartial + "”");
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
        if (busy) {
            return;
        }
        retriedSpeech = false;
        speechRetries = 0;
        if (cloudStt != null && cloudStt.isAvailable()) {
            startCloudListening();
            return;
        }
        stopTts();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 100);
            return;
        }
        initSpeech();
        if (speech == null) {
            setStatus("Speech recognition is not available on this phone. Type below instead.");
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
        // Listen longer so a normal sentence does not cut off.
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2200);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800);
        // Keep partial results so the app can still hear mid-speech after a recycle.
        // Keep partial results so the app can still hear mid-speech after a recycle.
        try {
            speech.startListening(i);
            listening = true;
                    btnMic.setBackgroundResource(R.drawable.bg_bot_listen);
        setStatus("Listening… tap the bot to stop");
        } catch (Exception e) {
            resetListening();
            setStatus("Could not start the microphone. Type below instead.");
        }
    }

    private void stopListening() {
        if (cloudStt != null && cloudStt.isRecording()) {
            cloudStt.stopAndTranscribe();
            setStatus("Transcribing…");
            return;
        }
        if (speech != null) {
            try {
                speech.stopListening();
            } catch (Exception ignore) {
            }
        }
        resetListening();
        setStatus("Tap the mic and speak");
    }

    private void startCloudListening() {
        if (busy) {
            return;
        }
        stopTts();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 100);
            return;
        }
        listening = true;
        btnMic.setBackgroundResource(R.drawable.bg_bot_listen);
        setStatus("Listening… tap the bot to stop");
        cloudStt.start(new CloudStt.Listener() {
            @Override
            public void onReady() {
                setStatus("Listening… tap the bot to stop");
            }

            @Override
            public void onTranscribed(String text) {
                resetListening();
                if (text != null && !text.isEmpty()) {
                    handleUser(text);
                } else {
                    setStatus("I did not catch that. Tap the mic and try again.");
                }
            }

            @Override
            public void onError(String message) {
                resetListening();
                setStatus(message);
            }
        });
    }

    private void resetListening() {
        listening = false;
        btnMic.setBackgroundResource(R.drawable.bg_bot);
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
            stopListening();
        }
        handleUser(text);
    }

    private void handleUser(String text) {
        if (busy) {
            return;
        }
        if (listening) {
            stopListening();
        }
        stopTts();
        addBubble(text, true);
        busy = true;
        btnMic.setEnabled(false);
        btnMic.setAlpha(0.5f);
        setStatus("Thinking…");

        brain.send(text, reply -> {
            busy = false;
            btnMic.setEnabled(true);
            btnMic.setAlpha(1f);
            addBubble(reply, false);
            setStatus("Tap the bot and speak");
            speak(reply);
        });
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
    }

    private void addBubble(String text, boolean isUser) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTextColor(getColor(R.color.text));
        tv.setLineSpacing(0f, 1.15f);
        int padH = dp(14);
        int padV = dp(10);
        tv.setPadding(padH, padV, padH, padV);
        tv.setBackgroundResource(isUser ? R.drawable.bg_bubble_user : R.drawable.bg_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(isUser ? dp(34) : 0, dp(4), isUser ? 0 : dp(34), dp(6));
        tv.setLayoutParams(lp);
        transcript.addView(tv);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    @Override
    protected void onDestroy() {
        if (cloudStt != null) {
            cloudStt.cancel();
        }
        if (speech != null) {
            try {
                speech.stopListening();
            } catch (Exception ignore) {
            }
            speech.destroy();
            speech = null;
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
