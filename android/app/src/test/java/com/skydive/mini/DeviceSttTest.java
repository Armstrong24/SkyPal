package com.skydive.mini;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
    public void resolveLanguageTagPrefersSavedThenDeviceThenEnIn() {
        assertEquals("en-IN", DeviceStt.resolveLanguageTag("en-IN", "en-US"));
        assertEquals("hi-IN", DeviceStt.resolveLanguageTag(" hi-IN ", "en-US"));
        assertEquals("en-US", DeviceStt.resolveLanguageTag("", "en-US"));
        assertEquals("en-IN", DeviceStt.resolveLanguageTag("", ""));
        assertEquals("en-IN", DeviceStt.resolveLanguageTag(null, null));
    }
}
