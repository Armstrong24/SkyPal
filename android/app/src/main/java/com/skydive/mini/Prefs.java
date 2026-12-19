package com.skydive.mini;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    private final SharedPreferences sp;

    public static final String[][] PRESETS = {
            {"Groq (free)", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b"},
            {"Google Gemini (free)", "https://generativelanguage.googleapis.com/v1beta/openai/", "gemini-3.8-flash"},
            {"OpenRouter (free)", "https://openrouter.ai/api/v1", "openrouter/free"},
            {"FreeAI (free)", "https://www.freeai.com/api/v1", "auto/coding:free"},
            {"Custom (OpenAI-compatible)", "", ""}
    };

    /** Voice input language options: label, BCP 47 tag. Empty tag means the phone language. */
    public static final String[][] VOICE_LANGS = {
            {"English (US)", "en-US"},
            {"English (UK)", "en-GB"},
            {"English (India)", "en-IN"},
            {"Phone language", ""}
    };

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("skydive_prefs", Context.MODE_PRIVATE);
    }

    public String baseUrl() {
        return sp.getString("base_url", PRESETS[0][1]);
    }

    public String model() {
        return sp.getString("model", PRESETS[0][2]);
    }

    public String apiKey() {
        return sp.getString("api_key", "");
    }

    /** Separate Groq key used only for cloud speech (Whisper). */
    public String sttApiKey() {
        return sp.getString("stt_api_key", "");
    }

    public void saveSttKey(String key) {
        sp.edit().putString("stt_api_key", key == null ? "" : key.trim()).apply();
    }

    /**
     * Key for Groq Whisper speech input. Uses the separate speech key first, then the
     * main Groq AI key when the provider is Groq. Empty means use the offline model.
     */
    public String speechApiKey() {
        String k = LlmClient.cleanKey(sttApiKey());
        if (!k.isEmpty()) {
            return k;
        }
        String key = LlmClient.cleanKey(apiKey());
        String base = baseUrl() == null ? "" : baseUrl().toLowerCase(java.util.Locale.ROOT);
        if (!key.isEmpty() && (key.startsWith("gsk_") || base.contains("groq.com"))) {
            return key;
        }
        return "";
    }

    public boolean ttsEnabled() {
        return sp.getBoolean("tts", true);
    }

    /** True when the floating bot listens for "Hey SkyPal" while it is on. */
    public boolean wakeWordEnabled() {
        return sp.getBoolean("wake_word", true);
    }

    public void saveWakeWord(boolean on) {
        sp.edit().putBoolean("wake_word", on).apply();
    }

    public float ttsRate() {
        return sp.getFloat("tts_rate", 1.0f);
    }

    /** Language tag for speech input. Empty string means use the phone language. */
    public String voiceLang() {
        return sp.getString("voice_lang", "en-IN");
    }

    public void save(String baseUrl, String model, String apiKey, boolean tts, float rate, String voiceLang) {
        sp.edit()
                .putString("base_url", baseUrl.trim())
                .putString("model", model.trim())
                .putString("api_key", apiKey.trim())
                .putBoolean("tts", tts)
                .putFloat("tts_rate", rate)
                .putString("voice_lang", voiceLang == null ? "" : voiceLang.trim())
                .apply();
    }
}
