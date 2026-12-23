package com.skydive.mini;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class DeviceSttTest {

    @Test
    public void normalizeForWakeHandlesCaseAndPunctuation() {
        assertEquals("hey skypal open whatsapp",
                DeviceStt.normalizeForWake("  Hey, SkyPal!!  Open WhatsApp "));
        assertEquals("", DeviceStt.normalizeForWake(null));
        assertEquals("", DeviceStt.normalizeForWake("!!!"));
    }

    @Test
    public void commandAfterWakeExtractsCommand() {
        assertEquals("open whatsapp", DeviceStt.commandAfterWake("Hey SkyPal, open WhatsApp"));
        assertEquals("search shoes on amazon",
                DeviceStt.commandAfterWake("hey skypal search shoes on amazon"));
        assertEquals("", DeviceStt.commandAfterWake("Hey SkyPal"));
        assertNull(DeviceStt.commandAfterWake("open whatsapp"));
        assertNull(DeviceStt.commandAfterWake(""));
        assertNull(DeviceStt.commandAfterWake(null));
    }

    @Test
    public void localeAttemptsStartWithPrimaryThenEnglishFallbacks() {
        assertEquals(Arrays.asList("en-IN", "en-US"),
                DeviceStt.localeAttempts("en-IN"));
        assertEquals(Arrays.asList("en-US", "en-IN"),
                DeviceStt.localeAttempts("en-US"));
        assertEquals(Arrays.asList("hi-IN", "en-US", "en-IN"),
                DeviceStt.localeAttempts("hi-IN"));
        assertEquals(Arrays.asList("en-IN", "en-US"),
                DeviceStt.localeAttempts(""));
        assertEquals(Arrays.asList("en-IN", "en-US"),
                DeviceStt.localeAttempts(null));
    }

    @Test
    public void pickBestUsesConfidentResultElseFirst() {
        List<String> results = Arrays.asList("open whats app", "open whatsapp", " ");
        assertEquals("open whatsapp",
                DeviceStt.pickBest(results, new float[]{0.2f, 0.9f, 0.99f}));
        // Low confidences everywhere: keep the recogniser's first ranking.
        assertEquals("open whats app",
                DeviceStt.pickBest(results, new float[]{0.1f, 0.2f, 0.1f}));
        // No confidences at all.
        assertEquals("open whats app", DeviceStt.pickBest(results, null));
        assertEquals("", DeviceStt.pickBest(null, null));
        assertEquals("", DeviceStt.pickBest(Arrays.asList(" ", ""), new float[]{0.9f, 0.9f}));
    }

    @Test
    public void noMatchRetryIsBounded() {
        assertTrue(DeviceStt.shouldRetryNoMatch(0, DeviceStt.MAX_NO_MATCH_ATTEMPTS));
        assertTrue(DeviceStt.shouldRetryNoMatch(2, DeviceStt.MAX_NO_MATCH_ATTEMPTS));
        assertFalse(DeviceStt.shouldRetryNoMatch(3, DeviceStt.MAX_NO_MATCH_ATTEMPTS));
        assertFalse(DeviceStt.shouldRetryNoMatch(4, DeviceStt.MAX_NO_MATCH_ATTEMPTS));
    }

    @Test
    public void resolveLanguageTagPrefersSavedThenDeviceThenEnIn() {
        assertEquals("en-IN", DeviceStt.resolveLanguageTag("en-IN", "en-US"));
        assertEquals("hi-IN", DeviceStt.resolveLanguageTag(" hi-IN ", "en-US"));
        assertEquals("en-US", DeviceStt.resolveLanguageTag("", "en-US"));
        assertEquals("en-IN", DeviceStt.resolveLanguageTag("", ""));
        assertEquals("en-IN", DeviceStt.resolveLanguageTag(null, null));
    }
}
