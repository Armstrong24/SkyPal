package com.skydive.mini;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SettingsActivity extends Activity {

    private static final String[] KEY_URLS = {
            "https://console.groq.com/keys",
            "https://aistudio.google.com/apikey",
            "https://openrouter.ai/keys",
            "https://www.freeai.com/settings/api",
            "https://console.groq.com/keys"
    };

    /** One row in the provider spinner. */
    private static class ProviderEntry {
        String label;
        final String base;
        final String model;
        final String keyUrl;
        final boolean addNew;

        ProviderEntry(String label, String base, String model, String keyUrl, boolean addNew) {
            this.label = label;
            this.base = base;
            this.model = model;
            this.keyUrl = keyUrl;
            this.addNew = addNew;
        }
    }

    private Prefs prefs;
    private Spinner spinnerProvider;
    private Spinner spinnerVoice;
    private EditText etBaseUrl;
    private EditText etModel;
    private EditText etKey;
    private EditText etSttKey;
    private EditText etGeminiKey;
    private TextView lblKeyState;
    private TextView lblSttState;
    private TextView lblGeminiState;
    private Spinner spinnerSttProvider;
    private Button btnPickSaved;
    private Switch swTts;
    private Switch swWake;
    private SeekBar seekRate;
    private TextView lblRate;
    private TextView lblAcc;
    private TextView lblFloat;
    private boolean loading = true;
    private int lastIndex = -1;

    private final List<ProviderEntry> entries = new ArrayList<>();
    private ProviderEntry currentEntry;
    private String currentBase = "";
    private ArrayList<String> currentModels = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        prefs = new Prefs(this);

        spinnerProvider = findViewById(R.id.spinnerProvider);
        spinnerVoice = findViewById(R.id.spinnerVoice);
        etBaseUrl = findViewById(R.id.etBaseUrl);
        etModel = findViewById(R.id.etModel);
        etKey = findViewById(R.id.etKey);
        etSttKey = findViewById(R.id.etSttKey);
        etGeminiKey = findViewById(R.id.etGeminiKey);
        lblKeyState = findViewById(R.id.lblKeyState);
        lblSttState = findViewById(R.id.lblSttState);
        lblGeminiState = findViewById(R.id.lblGeminiState);
        spinnerSttProvider = findViewById(R.id.spinnerSttProvider);
        btnPickSaved = findViewById(R.id.btnPickSaved);
        swTts = findViewById(R.id.swTts);
        swWake = findViewById(R.id.swWake);
        seekRate = findViewById(R.id.seekRate);
        lblRate = findViewById(R.id.lblRate);
        lblAcc = findViewById(R.id.lblAcc);
        lblFloat = findViewById(R.id.lblFloat);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        loading = true;
        String activeBase = prefs.baseUrl();
        buildEntries(activeBase);
        String[] names = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            names[i] = entries.get(i).label;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerProvider.setAdapter(adapter);

        int initialIndex = findEntryIndex(activeBase);
        if (initialIndex < 0) {
            initialIndex = 0;
        }
        lastIndex = initialIndex;

        spinnerProvider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (loading || position == lastIndex || position < 0 || position >= entries.size()) {
                    return;
                }
                lastIndex = position;
                // Keep what the user typed for the old provider before showing the new one.
                persistCurrent(false);
                loadEntry(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        spinnerProvider.setSelection(initialIndex, false);
        loadEntry(initialIndex);

        // Voice input language spinner.
        String[] voiceNames = new String[Prefs.VOICE_LANGS.length];
        for (int i = 0; i < Prefs.VOICE_LANGS.length; i++) {
            voiceNames[i] = Prefs.VOICE_LANGS[i][0];
        }
        ArrayAdapter<String> voiceAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, voiceNames);
        voiceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerVoice.setAdapter(voiceAdapter);
        String curLang = prefs.voiceLang();
        int voiceIndex = 0;
        for (int i = 0; i < Prefs.VOICE_LANGS.length; i++) {
            if (Prefs.VOICE_LANGS[i][1].equalsIgnoreCase(curLang)) {
                voiceIndex = i;
                break;
            }
        }
        spinnerVoice.setSelection(voiceIndex, false);

        etSttKey.setText("");
        String savedStt = prefs.sttApiKey();
        if (!savedStt.isEmpty()) {
            etSttKey.setHint("Saved speech key (hidden). Type a new key to replace it.");
            lblSttState.setText("Speech key saved (hidden): " + KeyVault.masked(savedStt)
                    + ". Leave the box empty to keep it.");
        } else {
            etSttKey.setHint("Paste a free Groq key for speech (gsk_...)");
            lblSttState.setText("No speech key saved. This is optional — your phone's voice recogniser (English (India) by default) handles speech without a key.");
        }
        // Voice engine spinner (phone recogniser vs Gemini Live).
        String[] sttNames = new String[Prefs.STT_PROVIDERS.length];
        for (int i = 0; i < Prefs.STT_PROVIDERS.length; i++) {
            sttNames[i] = Prefs.STT_PROVIDERS[i][0];
        }
        ArrayAdapter<String> sttAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, sttNames);
        sttAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSttProvider.setAdapter(sttAdapter);
        int sttIndex = "gemini".equals(prefs.sttProvider()) ? 1 : 0;
        spinnerSttProvider.setSelection(sttIndex, false);

        etGeminiKey.setText("");
        String savedGemini = prefs.geminiApiKey();
        if (!savedGemini.isEmpty()) {
            etGeminiKey.setHint("Saved Gemini key (hidden). Type a new key to replace it.");
            lblGeminiState.setText("Gemini key ready (hidden): " + KeyVault.masked(savedGemini)
                    + ". Leave the box empty to keep it.");
        } else {
            etGeminiKey.setHint("Paste your Gemini API key (AIza...)");
            lblGeminiState.setText("No Gemini Live key saved. You can reuse your saved Google Gemini AI key instead of pasting one here.");
        }

        Button btnGetGeminiKey = findViewById(R.id.btnGetGeminiKey);
        if (btnGetGeminiKey != null) {
            btnGetGeminiKey.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")));
                } catch (Exception e) {
                    Toast.makeText(this, "Could not open the browser.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        swTts.setChecked(prefs.ttsEnabled());
        swWake.setChecked(prefs.wakeWordEnabled());
        seekRate.setProgress(Math.max(0, Math.min(100, Math.round((prefs.ttsRate() - 0.5f) * 100))));
        updateRateLabel();
        loading = false;

        seekRate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateRateLabel();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        Button btnGetKey = findViewById(R.id.btnGetKey);
        btnGetKey.setOnClickListener(v -> {
            String url = currentEntry == null ? "" : currentEntry.keyUrl;
            if (url == null || url.isEmpty()) {
                Toast.makeText(this, "Open your provider's website and copy the API key.", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Toast.makeText(this, "Could not open the browser.", Toast.LENGTH_SHORT).show();
            }
        });

        Button btnModels = findViewById(R.id.btnModels);
        btnModels.setOnClickListener(v -> loadModels(btnModels));

        btnPickSaved.setOnClickListener(v -> {
            if (!currentModels.isEmpty()) {
                showModelPicker(currentModels);
            }
        });

        Button btnTest = findViewById(R.id.btnTest);
        btnTest.setOnClickListener(v -> testConnection(btnTest));

        Button btnSave = findViewById(R.id.btnSave);
        btnSave.setOnClickListener(v -> save());

        Button btnAcc = findViewById(R.id.btnAcc);
        btnAcc.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "Could not open Accessibility settings.", Toast.LENGTH_SHORT).show();
            }
        });

        Button btnAppInfo = findViewById(R.id.btnAppInfo);
        btnAppInfo.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "Could not open App info.", Toast.LENGTH_SHORT).show();
            }
        });

        Button btnOverlay = findViewById(R.id.btnOverlay);
        btnOverlay.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                Toast.makeText(this, "Could not open the overlay permission page.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static String norm(String base) {
        return LlmClient.cleanBase(base).toLowerCase(Locale.ROOT);
    }

    private boolean isPresetBase(String base) {
        String n = norm(base);
        for (String[] p : Prefs.PRESETS) {
            if (!p[1].isEmpty() && norm(p[1]).equals(n)) {
                return true;
            }
        }
        return false;
    }

    private String labelForProfile(Prefs.Profile prof) {
        if (!isPresetBase(prof.base) && prof.label != null && !prof.label.isEmpty()) {
            return prof.label;
        }
        return Prefs.labelForBase(prof.base);
    }

    /** Builds the provider spinner: built-in presets, saved custom sites and an "add another" row. */
    private void buildEntries(String activeBase) {
        entries.clear();
        for (int i = 0; i < Prefs.PRESETS.length - 1; i++) {
            String[] p = Prefs.PRESETS[i];
            entries.add(new ProviderEntry(p[0], p[1], p[2], KEY_URLS[Math.min(i, KEY_URLS.length - 1)], false));
        }
        boolean activeAdded = false;
        String activeNorm = norm(activeBase);
        for (Prefs.Profile prof : prefs.profiles()) {
            if (prof.base.isEmpty() || isPresetBase(prof.base)) {
                if (!prof.base.isEmpty() && norm(prof.base).equals(activeNorm)) {
                    activeAdded = true;
                }
                continue;
            }
            entries.add(new ProviderEntry(labelForProfile(prof), prof.base, prof.model, "", false));
            if (norm(prof.base).equals(activeNorm)) {
                activeAdded = true;
            }
        }
        if (!activeBase.isEmpty() && !activeAdded) {
            // Keep an active link that was set in an older version or by hand.
            entries.add(new ProviderEntry(Prefs.labelForBase(activeBase), activeBase, "", "", false));
        }
        entries.add(new ProviderEntry("Add another (OpenAI-compatible)", "", "", "", true));

        for (ProviderEntry e : entries) {
            if (e.addNew || e.base.isEmpty()) {
                continue;
            }
            Prefs.Profile prof = prefs.findProfile(e.base);
            if (prof != null && prof.hasKey()) {
                e.label = e.label + "  •  key saved";
            }
        }
    }

    private int findEntryIndex(String base) {
        String n = norm(base);
        if (n.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < entries.size(); i++) {
            ProviderEntry e = entries.get(i);
            if (!e.addNew && !e.base.isEmpty() && norm(e.base).equals(n)) {
                return i;
            }
        }
        return -1;
    }

    private void loadEntry(int position) {
        if (position < 0 || position >= entries.size()) {
            return;
        }
        ProviderEntry e = entries.get(position);
        currentEntry = e;
        etKey.setText("");
        if (e.addNew) {
            currentBase = "";
            currentModels = new ArrayList<>();
            etBaseUrl.setText("");
            etModel.setText("");
            showKeyState("", false);
        } else {
            Prefs.Profile p = prefs.findProfile(e.base);
            String base = p != null ? p.base : e.base;
            String model = (p != null && p.model != null && !p.model.isEmpty()) ? p.model : e.model;
            currentBase = base;
            currentModels = p != null ? new ArrayList<>(p.models) : new ArrayList<>();
            etBaseUrl.setText(base);
            etModel.setText(model);
            String key = p != null && p.hasKey() ? p.key() : "";
            showKeyState(key, !key.isEmpty());
        }
        updateSavedModelsButton();
    }

    private void showKeyState(String key, boolean saved) {
        if (saved && key != null && !key.isEmpty()) {
            lblKeyState.setText("Key saved for " + Prefs.labelForBase(etBaseUrl.getText().toString())
                    + " (hidden): " + KeyVault.masked(key) + ". Leave the box empty to keep it.");
            etKey.setHint("Saved key (hidden). Type a new key to replace it.");
        } else {
            lblKeyState.setText("No key saved for this provider yet. Paste a key and tap Save.");
            etKey.setHint("Paste your free key here");
        }
    }

    private void updateSavedModelsButton() {
        if (btnPickSaved == null) {
            return;
        }
        if (currentModels == null || currentModels.isEmpty()) {
            btnPickSaved.setVisibility(View.GONE);
        } else {
            btnPickSaved.setVisibility(View.VISIBLE);
            btnPickSaved.setText("Pick from saved models (" + currentModels.size() + ")");
        }
    }

    /**
     * Saves the provider shown on screen. An empty key box keeps the saved key.
     * activate=false keeps the old active provider (when the spinner changes).
     */
    private boolean persistCurrent(boolean activate) {
        String base = LlmClient.cleanBase(etBaseUrl.getText().toString());
        if (base.isEmpty()) {
            return false;
        }
        String model = LlmClient.cleanModel(etModel.getText().toString());
        String key = LlmClient.cleanKey(etKey.getText().toString());
        Prefs.Profile existing = prefs.findProfile(base);
        if (!activate && existing == null && key.isEmpty() && model.isEmpty() && currentModels.isEmpty()) {
            return false;
        }
        Prefs.Profile saved = prefs.saveProfile(base, model, key, currentModels, activate);
        currentBase = saved.base;
        if (!key.isEmpty()) {
            etKey.setText("");
            showKeyState(key, true);
        } else if (saved.hasKey()) {
            showKeyState(saved.key(), true);
        }
        return true;
    }

    /** Uses the key typed in the box, or the saved hidden key for this provider. */
    private String resolveKey(String base) {
        String key = LlmClient.cleanKey(etKey.getText().toString());
        if (!key.isEmpty()) {
            return key;
        }
        Prefs.Profile p = prefs.findProfile(base);
        return p != null && p.hasKey() ? p.key() : "";
    }

    private void loadModels(Button btn) {
        String base = LlmClient.cleanBase(etBaseUrl.getText().toString());
        String key = resolveKey(base);
        if (base.isEmpty() || key.isEmpty()) {
            Toast.makeText(this, "Enter the base URL and the API key first.", Toast.LENGTH_LONG).show();
            return;
        }
        btn.setEnabled(false);
        btn.setText("Loading models...");
        new Thread(() -> {
            List<String> models = null;
            String err = null;
            try {
                models = LlmClient.listModels(base, key);
            } catch (Exception e) {
                err = e.getMessage();
                if (err == null || err.isEmpty()) {
                    err = e.getClass().getSimpleName();
                }
            }
            final List<String> fm = models;
            final String fe = err;
            runOnUiThread(() -> {
                btn.setEnabled(true);
                btn.setText("Load models from my key");
                if (fm == null) {
                    Prefs.Profile p = prefs.findProfile(base);
                    List<String> cached = p != null && !p.models.isEmpty() ? p.models : currentModels;
                    if (cached != null && !cached.isEmpty()) {
                        Toast.makeText(this, "Could not refresh the list. Showing saved models.", Toast.LENGTH_LONG).show();
                        showModelPicker(cached);
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("Could not load models")
                                .setMessage("Failed: " + fe + "\n\nCheck the base URL and the API key. Some providers do not share a model list. You can still type the model name by hand in the Model box.")
                                .setPositiveButton("OK", null)
                                .show();
                    }
                } else {
                    currentModels = new ArrayList<>(fm);
                    prefs.updateModels(base, fm);
                    updateSavedModelsButton();
                    showModelPicker(fm);
                }
            });
        }).start();
    }

    private void showModelPicker(List<String> models) {
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density + 0.5f);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        EditText filter = new EditText(this);
        filter.setHint("Search models...");
        filter.setSingleLine(true);
        filter.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        box.addView(filter, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ListView list = new ListView(this);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, new ArrayList<>(models));
        list.setAdapter(adapter);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (380 * density + 0.5f)));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Pick a model (" + models.size() + ")")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .create();

        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.getFilter().filter(s == null ? "" : s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        list.setOnItemClickListener((parent, view, position, id) -> {
            String chosen = adapter.getItem(position);
            if (chosen != null) {
                etModel.setText(chosen);
                Toast.makeText(this, "Model set. Tap Save to keep it.", Toast.LENGTH_SHORT).show();
            }
            dialog.dismiss();
        });
        dialog.show();
    }

    private void testConnection(Button btnTest) {
        String base = LlmClient.cleanBase(etBaseUrl.getText().toString());
        String model = LlmClient.cleanModel(etModel.getText().toString());
        String key = resolveKey(base);
        if (base.isEmpty() || model.isEmpty() || key.isEmpty()) {
            Toast.makeText(this, "Enter the base URL, model and API key first.", Toast.LENGTH_LONG).show();
            return;
        }
        btnTest.setEnabled(false);
        btnTest.setText("Testing...");
        new Thread(() -> {
            String result;
            try {
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "user").put("content", "Reply with the single word OK."));
                JSONObject msg = LlmClient.chat(base, key, model, msgs, null);
                String c = msg == null ? "" : msg.optString("content", "").trim();
                result = "OK. The key works." + (c.isEmpty() ? "" : "\nReply: " + c);
            } catch (Exception e) {
                String m = e.getMessage();
                if (m == null || m.isEmpty()) {
                    m = e.getClass().getSimpleName();
                }
                result = "Failed: " + m;
            }
            final String out = result;
            runOnUiThread(() -> {
                btnTest.setEnabled(true);
                btnTest.setText("Test connection");
                new AlertDialog.Builder(this)
                        .setTitle("Connection test")
                        .setMessage(out + "\n\nIf it says 401 or invalid key: copy the key again from the provider page and paste it here. If it says 404 or model not found: tap Load models from my key and pick a model from the list.")
                        .setPositiveButton("OK", null)
                        .show();
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (lblFloat != null) {
            lblFloat.setText((Settings.canDrawOverlays(this)
                    ? "Floating orb permission is ON. Go back to the main screen and tap the orb. The glass dock appears at the top of the screen and stays when you open other apps."
                    : "Floating orb permission is OFF. Tap the button below, turn on \"Allow display over other apps\" for SkyPal, then tap the orb on the main screen.")
                    + " Tap the orb to talk. Drag it to move it. Tap the red button to stop. Tap the eye to hide. Hold the orb to close it.");
        }
        if (lblAcc != null) {
            lblAcc.setText(ScreenService.isRunning()
                    ? "Screen control is ON. The pearl pointer shows every tap, type, swipe and scroll. Try: \"What's on my screen?\", \"Tap Send\", or \"Open calculator and 12 times 8\"."
                    : "Screen control is OFF. To turn it on: tap Open Accessibility settings below, find \"SkyPal screen control\" (under Installed apps or Downloaded apps), turn it on and tap Allow. When it is on, the pearl pointer shows every action. If the switch is greyed out on Android 13 or newer: open App info below, tap the three dots, tap Allow restricted settings, then try again. If Android turns it off by itself, set Battery to Unrestricted in App info.");
        }
    }

    private void updateRateLabel() {
        float rate = 0.5f + seekRate.getProgress() / 100f;
        lblRate.setText(String.format(Locale.US, "Speech rate: %.1f×", rate));
    }

    private void save() {
        String base = LlmClient.cleanBase(etBaseUrl.getText().toString());
        String model = LlmClient.cleanModel(etModel.getText().toString());
        String key = LlmClient.cleanKey(etKey.getText().toString());

        if (!base.isEmpty() && !base.toLowerCase(Locale.ROOT).startsWith("http")) {
            Toast.makeText(this, "Base URL must start with http:// or https://", Toast.LENGTH_LONG).show();
            return;
        }
        if (!key.isEmpty() && (base.isEmpty() || model.isEmpty())) {
            Toast.makeText(this, "Add a base URL and a model for your key.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!base.isEmpty() && !persistCurrent(true)) {
            Toast.makeText(this, "Enter a base URL first.", Toast.LENGTH_LONG).show();
            return;
        }

        float rate = 0.5f + seekRate.getProgress() / 100f;
        int vPos = spinnerVoice.getSelectedItemPosition();
        String voiceLang = (vPos >= 0 && vPos < Prefs.VOICE_LANGS.length) ? Prefs.VOICE_LANGS[vPos][1] : "en-US";
        prefs.saveOutput(swTts.isChecked(), rate, voiceLang);
        prefs.saveWakeWord(swWake.isChecked());
        prefs.saveSttKey(etSttKey.getText().toString());
        prefs.saveGeminiKey(etGeminiKey == null ? "" : etGeminiKey.getText().toString());
        int sttPos = spinnerSttProvider == null ? 0 : spinnerSttProvider.getSelectedItemPosition();
        String sttProvider = (sttPos >= 0 && sttPos < Prefs.STT_PROVIDERS.length)
                ? Prefs.STT_PROVIDERS[sttPos][1] : "device";
        prefs.saveSttProvider(sttProvider);
        if ("gemini".equals(sttProvider) && prefs.geminiApiKey().isEmpty()) {
            Toast.makeText(this, "Saved. Note: Gemini Live needs a Gemini key - add one above, or SkyPal will use the phone recogniser.", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        finish();
    }
}
