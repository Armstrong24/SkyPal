package com.skydive.mini;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AudioLevelTest {

    @Test
    public void rmsOfSilenceAndTone() {
        assertEquals(0.0, AudioLevel.rms(new short[]{0, 0, 0}, 3), 0.001);
        assertEquals(0.0, AudioLevel.rms(null, 3), 0.001);
        assertEquals(100.0, AudioLevel.rms(new short[]{100, -100, 100, -100}, 4), 0.001);
        assertEquals(100.0, AudioLevel.rms(new short[]{100, -100, 9999}, 2), 0.001);
    }

    @Test
    public void pcmThresholdsClassifyQuietListeningNoisy() {
        assertEquals(AudioLevel.Level.TOO_QUIET, AudioLevel.classifyPcm(0));
        assertEquals(AudioLevel.Level.TOO_QUIET, AudioLevel.classifyPcm(299));
        assertEquals(AudioLevel.Level.LISTENING, AudioLevel.classifyPcm(300));
        assertEquals(AudioLevel.Level.LISTENING, AudioLevel.classifyPcm(2000));
        assertEquals(AudioLevel.Level.LISTENING, AudioLevel.classifyPcm(9000));
        assertEquals(AudioLevel.Level.NOISY, AudioLevel.classifyPcm(9001));
    }

    @Test
    public void dbThresholdsClassifyQuietListeningNoisy() {
        assertEquals(AudioLevel.Level.TOO_QUIET, AudioLevel.classifyDb(-2f));
        assertEquals(AudioLevel.Level.TOO_QUIET, AudioLevel.classifyDb(0.4f));
        assertEquals(AudioLevel.Level.LISTENING, AudioLevel.classifyDb(0.5f));
        assertEquals(AudioLevel.Level.LISTENING, AudioLevel.classifyDb(6.5f));
        assertEquals(AudioLevel.Level.NOISY, AudioLevel.classifyDb(6.6f));
        assertEquals(AudioLevel.Level.NOISY, AudioLevel.classifyDb(10f));
    }

    @Test
    public void promptsTellUserWhatToFix() {
        assertTrue(AudioLevel.prompt(AudioLevel.Level.TOO_QUIET).contains("closer"));
        assertTrue(AudioLevel.prompt(AudioLevel.Level.NOISY).contains("Noisy"));
        assertEquals("Listening", AudioLevel.label(AudioLevel.Level.LISTENING));
    }

    @Test
    public void vadEndpointingHonoursHangoverAndMinimum() {
        // No speech heard yet: never end.
        assertFalse(AudioLevel.shouldEnd(5000, 0, 0, false, 700, 1200));
        // Speech heard, still inside the minimum record time.
        assertFalse(AudioLevel.shouldEnd(500, 0, 400, true, 700, 1200));
        // Speech heard, hangover not yet elapsed.
        assertFalse(AudioLevel.shouldEnd(1500, 0, 1000, true, 700, 1200));
        // Speech heard, hangover elapsed after the minimum.
        assertTrue(AudioLevel.shouldEnd(2200, 0, 1000, true, 700, 1200));
        assertTrue(AudioLevel.isVoice(600));
        assertFalse(AudioLevel.isVoice(599));
    }
}
