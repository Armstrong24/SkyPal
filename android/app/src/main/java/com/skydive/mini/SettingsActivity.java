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

    private Prefs prefs;
    private Spinner spinnerProvider;
    private Spinner spinnerVoice;
    private EditText etBaseUrl;
    private EditText etModel;
    private EditText etKey;
    private EditText etSttKey;
    private Switch swTts;
    private Switch swWake;
    private SeekBar seekRate;
    private TextView lblRate;
    private TextView lblAcc;
    private TextView lblFloat;
    private boolean loading = true;
    private int lastPresetPos = -1;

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
        swTts = findViewById(R.id.swTts);
        swWake = findViewById(R.id.swWake);
        seekRate = findViewById(R.id.seekRate);
        lblRate = findViewById(R.id.lblRate);
        lblAcc = findViewById(R.id.lblAcc);
        lblFloat = findViewById(R.id.lblFloat);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        String[] names = new String[Prefs.PRESETS.length];
        for (int i = 0; i < Prefs.PRESETS.length; i++) {
            names[i] = Prefs.PRESETS[i][0];
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerProvider.setAdapter(adapter);

        spinnerProvider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (loading || position == lastPresetPos) {
                    lastPresetPos = position;
                    return;
                }
                lastPresetPos = position;
                String[] p = Prefs.PRESETS[position];
                if (!p[1].isEmpty()) {
                    etBaseUrl.setText(p[1]);
                    etModel.setText(p[2]);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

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

        // Load current values.
        String base = prefs.baseUrl();
        String model = prefs.model();
        int presetIndex = 0;
        String baseNorm = trimSlash(base);
        for (int i = 0; i < Prefs.PRESETS.length; i++) {
            if (!Prefs.PRESETS[i][1].isEmpty() && trimSlash(Prefs.PRESETS[i][1]).equalsIgnoreCase(baseNorm)) {
                presetIndex = i;
                break;
            }
        }
        if (presetIndex == 0 && !trimSlash(Prefs.PRESETS[0][1]).equalsIgnoreCase(baseNorm)) {
            presetIndex = Prefs.PRESETS.length - 1;
        }
        lastPresetPos = presetIndex;
        spinnerProvider.setSelection(presetIndex, false);
        etBaseUrl.setText(base);
        etModel.setText(model);
        etKey.setText(prefs.apiKey());
        etSttKey.setText(prefs.sttApiKey());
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
            int pos = spinnerProvider.getSelectedItemPosition();
            if (pos < 0 || pos >= KEY_URLS.length) {
                pos = 0;
            }
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(KEY_URLS[pos]));
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "Could not open the browser.", Toast.LENGTH_SHORT).show();
            }
        });

        Button btnModels = findViewById(R.id.btnModels);
        btnModels.setOnClickListener(v -> loadModels(btnModels));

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

    private void loadModels(Button btn) {
        String base = LlmClient.cleanBase(etBaseUrl.getText().toString());
        String key = LlmClient.cleanKey(etKey.getText().toString());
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
                    new AlertDialog.Builder(this)
                            .setTitle("Could not load models")
                            .setMessage("Failed: " + fe + "\n\nCheck the base URL and the API key. Some providers do not share a model list. You can still type the model name by hand in the Model box.")
                            .setPositiveButton("OK", null)
                            .show();
                } else {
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
        String key = LlmClient.cleanKey(etKey.getText().toString());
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

    private static String trimSlash(String s) {
        s = s == null ? "" : s.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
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

        float rate = 0.5f + seekRate.getProgress() / 100f;
        int vPos = spinnerVoice.getSelectedItemPosition();
        String voiceLang = (vPos >= 0 && vPos < Prefs.VOICE_LANGS.length) ? Prefs.VOICE_LANGS[vPos][1] : "en-US";
        prefs.save(base, model, key, swTts.isChecked(), rate, voiceLang);
        prefs.saveWakeWord(swWake.isChecked());
        prefs.saveSttKey(etSttKey.getText().toString());
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        finish();
    }
}
