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

    // ---- v2.14 Tracker: smoothed, adaptive floor, hysteresis, debounce ----

    @Test
    public void trackerPcmSilenceThenCloseSpeech() {
        AudioLevel.Tracker t = new AudioLevel.Tracker(true);
        double silence = AudioLevel.rmsToDbFs(60);
        AudioLevel.Level st = AudioLevel.Level.LISTENING;
        for (long now = 0; now <= 1900; now += 100) {
            st = t.update(silence, now);
        }
        // Sustained near-floor silence on a known PCM scale: too quiet is honest here.
        assertEquals(AudioLevel.Level.TOO_QUIET, st);
        assertFalse(t.heardSpeech());

        double closeSpeech = AudioLevel.rmsToDbFs(9000);
        for (long now = 2000; now <= 2800; now += 100) {
            st = t.update(closeSpeech, now);
        }
        // Speaking close to the mic registers clearly as listening, high bar.
        assertEquals(AudioLevel.Level.LISTENING, st);
        assertTrue(t.heardSpeech());
        assertTrue(t.segments() >= 4);
        assertTrue(t.speechActive(2800, 900));
    }

    @Test
    public void trackerBorderlineInputDoesNotOscillate() {
        AudioLevel.Tracker t = new AudioLevel.Tracker(true);
        AudioLevel.Level prev = t.state();
        int transitions = 0;
        for (int i = 0; i < 80; i++) {
            double db = (i % 2 == 0) ? -50.0 : -47.0;
            AudioLevel.Level cur = t.update(db, i * 100L);
            if (cur != prev) {
                transitions++;
                prev = cur;
            }
        }
        assertTrue("expected at most 2 state flips, got " + transitions, transitions <= 2);
    }

    @Test
    public void trackerStuckRecognizerRmsNeverSaysTooQuiet() {
        // Regression for the v2.13 bug: many phones report RMS dB near 0
        // even while speaking close. Old fixed rule (<0.5 dB) said
        // "too quiet" and flickered. The tracker must stay Listening.
        AudioLevel.Tracker t = new AudioLevel.Tracker(false);
        boolean sawTooQuiet = false;
        for (int i = 0; i < 50; i++) {
            float db = (i % 2 == 0) ? 0.1f : 0.45f;
            if (t.update(db, i * 80L) == AudioLevel.Level.TOO_QUIET) {
                sawTooQuiet = true;
            }
        }
        assertFalse(sawTooQuiet);
        assertEquals(AudioLevel.Level.LISTENING, t.state());
    }

    @Test
    public void trackerRecognizerQuietOnlyWithEvidence() {
        AudioLevel.Tracker t = new AudioLevel.Tracker(false);
        // No loud sound yet: RMS range is flat, cannot blame the user.
        for (long now = 0; now <= 2000; now += 100) {
            t.update(0.0, now);
        }
        assertEquals(AudioLevel.Level.LISTENING, t.state());
        // A loud burst proves the meter responds...
        for (long now = 2100; now <= 2400; now += 100) {
            t.update(7.0, now);
        }
        // ...then sustained silence near the floor may say too quiet.
        AudioLevel.Level st = AudioLevel.Level.LISTENING;
        for (long now = 2500; now <= 4500; now += 100) {
            st = t.update(0.0, now);
        }
        assertEquals(AudioLevel.Level.TOO_QUIET, st);
        // Speaking again (clearly above the floor) returns to Listening.
        for (long now = 4600; now <= 5400; now += 100) {
            st = t.update(6.5, now);
        }
        assertEquals(AudioLevel.Level.LISTENING, st);
    }

    @Test
    public void trackerConstantLoudRoomIsNoisy() {
        AudioLevel.Tracker t = new AudioLevel.Tracker(true);
        AudioLevel.Level st = AudioLevel.Level.LISTENING;
        for (long now = 0; now <= 3000; now += 100) {
            st = t.update(-18.0, now);
        }
        assertEquals(AudioLevel.Level.NOISY, st);
    }

    @Test
    public void segmentBarAndPromptWithBar() {
        assertEquals(5, AudioLevel.segmentBar(3).length());
        assertTrue(AudioLevel.prompt(AudioLevel.Level.TOO_QUIET, 2).contains("hold the phone closer"));
        assertTrue(AudioLevel.prompt(AudioLevel.Level.LISTENING, 5).startsWith("Listening"));
    }
}
