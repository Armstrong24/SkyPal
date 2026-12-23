package com.skydive.mini;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class Prefs {
    private final SharedPreferences sp;

    private static final String K_PROFILES = "profiles_v1";
    private static final String K_ACTIVE = "active_base";
    private static final String K_STT_KEY = "stt_key_enc";
    private static final String K_GEMINI_KEY = "gemini_key_enc";

    /** Voice engine choices for command sessions: phone recogniser or Gemini Live. */
    public static final String[][] STT_PROVIDERS = {
            {"Phone recogniser (default, free)", "device"},
            {"Gemini Live streaming (free tier, own key)", "gemini"}
    };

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

    /** One saved provider: its link, model, encrypted key and saved model list. */
    public static class Profile {
        public String base = "";
        public String model = "";
        public String label = "";
        public String encKey = "";
        public ArrayList<String> models = new ArrayList<>();

        public boolean hasKey() {
            return encKey != null && !encKey.isEmpty();
        }

        /** Decrypts the saved key for a request. Never show this on screen. */
        public String key() {
            return hasKey() ? KeyVault.decrypt(encKey) : "";
        }
    }

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("skydive_prefs", Context.MODE_PRIVATE);
        migrateKeys();
    }

    /** Moves old plain text keys and settings into one encrypted profile and removes the plain text. */
    private void migrateKeys() {
        JSONArray arr = readProfiles();
        String oldBase = sp.getString("base_url", "");
        String oldModel = sp.getString("model", "");
        String oldKey = sp.getString("api_key", "");
        if (arr.length() == 0 && (!oldBase.isEmpty() || !oldKey.isEmpty())) {
            String base = LlmClient.cleanBase(oldBase.isEmpty() ? PRESETS[0][1] : oldBase);
            Profile p = new Profile();
            p.base = base;
            String m = LlmClient.cleanModel(oldModel);
            p.model = m.isEmpty() ? defaultModel(base) : m;
            p.label = labelForBase(base);
            String k = LlmClient.cleanKey(oldKey);
            if (!k.isEmpty()) {
                p.encKey = KeyVault.encrypt(k);
            }
            arr.put(toJson(p));
            sp.edit().putString(K_PROFILES, arr.toString()).putString(K_ACTIVE, base).apply();
        }
        String oldStt = sp.getString("stt_api_key", "");
        if (!oldStt.isEmpty()) {
            String k = LlmClient.cleanKey(oldStt);
            if (!k.isEmpty()) {
                sp.edit().putString(K_STT_KEY, KeyVault.encrypt(k)).apply();
            }
        }
        // The old plain text fields must not stay in prefs.
        sp.edit().remove("base_url").remove("model").remove("api_key").remove("stt_api_key").apply();
    }

    private JSONArray readProfiles() {
        try {
            return new JSONArray(sp.getString(K_PROFILES, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void writeProfiles(JSONArray arr) {
        sp.edit().putString(K_PROFILES, arr.toString()).apply();
    }

    private static Profile fromJson(JSONObject o) {
        if (o == null) {
            return null;
        }
        Profile p = new Profile();
        p.base = o.optString("base", "");
        p.model = o.optString("model", "");
        p.label = o.optString("label", "");
        p.encKey = o.optString("encKey", "");
        JSONArray ms = o.optJSONArray("models");
        if (ms != null) {
            for (int i = 0; i < ms.length(); i++) {
                String m = ms.optString(i, "").trim();
                if (!m.isEmpty()) {
                    p.models.add(m);
                }
            }
        }
        return p;
    }

    private static JSONObject toJson(Profile p) {
        JSONObject o = new JSONObject();
        try {
            o.put("base", p.base == null ? "" : p.base);
            o.put("model", p.model == null ? "" : p.model);
            o.put("label", p.label == null ? "" : p.label);
            o.put("encKey", p.encKey == null ? "" : p.encKey);
            JSONArray ms = new JSONArray();
            if (p.models != null) {
                for (String m : p.models) {
                    ms.put(m);
                }
            }
            o.put("models", ms);
        } catch (Exception ignore) {
        }
        return o;
    }

    private static String norm(String base) {
        return LlmClient.cleanBase(base).toLowerCase(Locale.ROOT);
    }

    private static String hostOf(String base) {
        String b = LlmClient.cleanBase(base);
        int se = b.indexOf("://");
        String rest = se < 0 ? b : b.substring(se + 3);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        return host.toLowerCase(Locale.ROOT);
    }

    public static String labelForBase(String base) {
        String n = norm(base);
        for (String[] p : PRESETS) {
            if (!p[1].isEmpty() && norm(p[1]).equals(n)) {
                return p[0];
            }
        }
        String host = hostOf(base);
        return host.isEmpty() ? "Custom" : host;
    }

    private static String defaultModel(String base) {
        String n = norm(base);
        for (String[] p : PRESETS) {
            if (!p[1].isEmpty() && norm(p[1]).equals(n)) {
                return p[2];
            }
        }
        return "";
    }

    /** All saved providers, in the order they were added. */
    public List<Profile> profiles() {
        List<Profile> out = new ArrayList<>();
        JSONArray arr = readProfiles();
        for (int i = 0; i < arr.length(); i++) {
            Profile p = fromJson(arr.optJSONObject(i));
            if (p != null && !p.base.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }

    public Profile findProfile(String base) {
        String n = norm(base);
        if (n.isEmpty()) {
            return null;
        }
        JSONArray arr = readProfiles();
        for (int i = 0; i < arr.length(); i++) {
            Profile p = fromJson(arr.optJSONObject(i));
            if (p != null && norm(p.base).equals(n)) {
                return p;
            }
        }
        return null;
    }

    private void upsert(Profile p) {
        JSONArray arr = readProfiles();
        JSONArray out = new JSONArray();
        String n = norm(p.base);
        boolean replaced = false;
        for (int i = 0; i < arr.length(); i++) {
            Profile q = fromJson(arr.optJSONObject(i));
            if (q == null || q.base.isEmpty()) {
                continue;
            }
            if (norm(q.base).equals(n)) {
                if (!replaced) {
                    out.put(toJson(p));
                    replaced = true;
                }
            } else {
                out.put(toJson(q));
            }
        }
        if (!replaced) {
            out.put(toJson(p));
        }
        writeProfiles(out);
    }

    /**
     * Saves one provider profile. An empty key keeps the key that is already saved.
     * When activate is false the current provider stays active (used when switching the spinner).
     */
    public Profile saveProfile(String base, String model, String key, List<String> models, boolean activate) {
        String b = LlmClient.cleanBase(base);
        String m = LlmClient.cleanModel(model);
        String k = LlmClient.cleanKey(key);
        if (b.isEmpty()) {
            return new Profile();
        }
        Profile p = findProfile(b);
        if (p == null) {
            p = new Profile();
            p.base = b;
        }
        if (p.base.isEmpty()) {
            p.base = b;
        }
        if (p.label == null || p.label.isEmpty()) {
            p.label = labelForBase(p.base);
        }
        p.model = m;
        if (!k.isEmpty()) {
            p.encKey = KeyVault.encrypt(k);
        }
        if (models != null) {
            p.models = new ArrayList<>(models);
        }
        upsert(p);
        if (activate && !p.base.isEmpty()) {
            sp.edit().putString(K_ACTIVE, p.base).apply();
        }
        return p;
    }

    /** Keeps a freshly loaded model list for a provider that is already saved. */
    public void updateModels(String base, List<String> models) {
        Profile p = findProfile(base);
        if (p == null) {
            return;
        }
        p.models = new ArrayList<>(models);
        upsert(p);
    }

    public Profile activeProfile() {
        String active = sp.getString(K_ACTIVE, "");
        if (active.isEmpty()) {
            active = sp.getString("base_url", "");
        }
        Profile p = findProfile(active);
        if (p == null) {
            p = new Profile();
            p.base = active.isEmpty() ? PRESETS[0][1] : active;
            p.model = sp.getString("model", defaultModel(p.base));
            p.label = labelForBase(p.base);
            String oldKey = LlmClient.cleanKey(sp.getString("api_key", ""));
            if (!oldKey.isEmpty()) {
                p.encKey = KeyVault.encrypt(oldKey);
            }
        }
        if (p.model == null || p.model.isEmpty()) {
            p.model = defaultModel(p.base);
        }
        return p;
    }

    public String baseUrl() {
        return activeProfile().base;
    }

    public String model() {
        return activeProfile().model;
    }

    public String apiKey() {
        return activeProfile().key();
    }

    /** Separate Groq key used only for cloud speech (Whisper). Stored encrypted. */
    public String sttApiKey() {
        String enc = sp.getString(K_STT_KEY, "");
        return enc.isEmpty() ? "" : KeyVault.decrypt(enc);
    }

    /** Saves a new speech key. An empty value keeps the saved key. */
    public void saveSttKey(String key) {
        String k = LlmClient.cleanKey(key);
        if (k.isEmpty()) {
            return;
        }
        sp.edit().putString(K_STT_KEY, KeyVault.encrypt(k)).apply();
    }

    /**
     * Separate Gemini key used only for Gemini Live speech. Stored encrypted.
     * Falls back to the saved Google Gemini AI key when the Gemini provider
     * profile is active, so one key can serve both.
     */
    public String geminiApiKey() {
        String enc = sp.getString(K_GEMINI_KEY, "");
        String k = enc.isEmpty() ? "" : KeyVault.decrypt(enc);
        k = LlmClient.cleanKey(k);
        if (!k.isEmpty()) {
            return k;
        }
        String base = baseUrl() == null ? "" : baseUrl().toLowerCase(Locale.ROOT);
        if (base.contains("generativelanguage.googleapis.com")) {
            return LlmClient.cleanKey(apiKey());
        }
        return "";
    }

    /** Saves a new Gemini Live speech key. An empty value keeps the saved key. */
    public void saveGeminiKey(String key) {
        String k = LlmClient.cleanKey(key);
        if (k.isEmpty()) {
            return;
        }
        sp.edit().putString(K_GEMINI_KEY, KeyVault.encrypt(k)).apply();
    }

    /** Voice engine for tap-to-talk commands: "device" (default) or "gemini". */
    public String sttProvider() {
        String v = sp.getString("stt_provider", "device");
        return "gemini".equals(v) ? "gemini" : "device";
    }

    public void saveSttProvider(String provider) {
        sp.edit().putString("stt_provider", "gemini".equals(provider) ? "gemini" : "device").apply();
    }

    /**
     * Key for Groq Whisper speech input. Uses the separate speech key first, then the
     * main Groq AI key when the provider is Groq. Empty means the device recogniser is used alone.
     */
    public String speechApiKey() {
        String k = LlmClient.cleanKey(sttApiKey());
        if (!k.isEmpty()) {
            return k;
        }
        String key = LlmClient.cleanKey(apiKey());
        String base = baseUrl() == null ? "" : baseUrl().toLowerCase(Locale.ROOT);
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

    public void saveOutput(boolean tts, float rate, String voiceLang) {
        sp.edit()
                .putBoolean("tts", tts)
                .putFloat("tts_rate", rate)
                .putString("voice_lang", voiceLang == null ? "" : voiceLang.trim())
                .apply();
    }
}
