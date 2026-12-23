package com.skydive.mini;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GeminiLiveSttTest {

    @Test
    public void setupJsonCarriesModelLanguageAndVerbatim() {
        String json = GeminiLiveStt.buildSetupJson("en-IN");
        assertTrue(json.contains("models/gemini-transcribe-live-1"));
        assertTrue(json.contains("\"languageCodes\":[\"en-IN\"]"));
        assertTrue(json.contains("\"VERBATIM\""));
        assertTrue(json.contains("\"TEXT\""));
        String auto = GeminiLiveStt.buildSetupJson("");
        assertTrue(auto.contains("\"languageCodes\":[]"));
        String nullLang = GeminiLiveStt.buildSetupJson(null);
        assertTrue(nullLang.contains("\"languageCodes\":[]"));
    }

    @Test
    public void audioJsonUsesPcm16kMime() {
        String json = GeminiLiveStt.buildAudioJson("QUJD");
        assertTrue(json.contains("audio/pcm;rate=16000"));
        assertTrue(json.contains("\"data\":\"QUJD\""));
    }

    @Test
    public void extractsInterimAndFinalTranscripts() {
        String interim = "{\"serverContent\":{\"interimInputTranscription\":"
                + "{\"text\":\"open whats\",\"languageCode\":\"en\"}}}";
        assertEquals("open whats", GeminiLiveStt.extractFieldText(interim, "interimInputTranscription"));
        // Interim-only payload has no final field.
        assertNull(GeminiLiveStt.extractFieldText(interim, "inputTranscription"));

        String fin = "{\"serverContent\":{\"inputTranscription\":"
                + "{\"text\":\"Open WhatsApp\",\"languageCode\":\"en-IN\"},\"turnComplete\":true}}";
        assertEquals("Open WhatsApp", GeminiLiveStt.extractFieldText(fin, "inputTranscription"));
        assertTrue(GeminiLiveStt.hasTurnComplete(fin));
    }

    @Test
    public void extractsEscapedText() {
        String json = "{\"serverContent\":{\"inputTranscription\":{\"text\":\"say \\\"hi\\\" caf\\u00e9\"}}}";
        assertEquals("say \"hi\" café", GeminiLiveStt.extractFieldText(json, "inputTranscription"));
    }

    @Test
    public void turnAndSetupDetection() {
        assertTrue(GeminiLiveStt.hasSetupComplete("{\"setupComplete\":{}}"));
        assertFalse(GeminiLiveStt.hasSetupComplete("{}"));
        assertFalse(GeminiLiveStt.hasTurnComplete("{\"turnComplete\":false}"));
        assertTrue(GeminiLiveStt.hasTurnComplete("{\"turnComplete\" : true, \"x\":1}"));
        assertFalse(GeminiLiveStt.hasTurnComplete(null));
        assertFalse(GeminiLiveStt.hasSetupComplete(null));
    }

    @Test
    public void appendSegmentDedupesAndAppends() {
        assertEquals("open whatsapp", GeminiLiveStt.appendSegment("", "open whatsapp"));
        assertEquals("open whatsapp", GeminiLiveStt.appendSegment("open whatsapp", ""));
        assertEquals("open whatsapp", GeminiLiveStt.appendSegment("open whatsapp", "open whatsapp"));
        assertEquals("open whatsapp then call mom",
                GeminiLiveStt.appendSegment("open whatsapp", "then call mom"));
        assertEquals("", GeminiLiveStt.appendSegment("", null));
    }
}
