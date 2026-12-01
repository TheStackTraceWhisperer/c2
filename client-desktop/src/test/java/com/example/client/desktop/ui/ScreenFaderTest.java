package com.example.client.desktop.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenFaderTest {

    @Test
    @DisplayName("ScreenFader locks input during FADING_OUT, HOLDING, and FADING_IN, unlocking only upon IDLE")
    void testScreenFaderCycle() {
        ScreenFader fader = new ScreenFader();
        assertFalse(fader.isInputLocked());

        AtomicInteger callbackCount = new AtomicInteger(0);

        // Start 0.4s transition (fadeSpeed = 2.5/s)
        fader.startTransition(0.4f, callbackCount::incrementAndGet);
        assertTrue(fader.isInputLocked());
        assertEquals(0, callbackCount.get());

        // Step 0.2s -> halfway through fade-out; input stays locked and callback has not fired yet
        fader.update(0.2f);
        assertTrue(fader.isInputLocked());
        assertEquals(0, callbackCount.get());

        // Step another 0.25s -> reaches black midpoint, fires callback once, stays locked while entering FADING_IN
        fader.update(0.25f);
        assertEquals(1, callbackCount.get(), "Callback should execute when reaching black");
        assertTrue(fader.isInputLocked(), "Input must remain locked during FADING_IN");

        // Halfway through fade-in -> still locked
        fader.update(0.2f);
        assertTrue(fader.isInputLocked(), "Input must stay locked until fade-in finishes");

        // Step 0.3s -> completes fade-in and unlocks input at IDLE without re-firing callback
        fader.update(0.3f);
        assertEquals(1, callbackCount.get());
        assertFalse(fader.isInputLocked());
    }

    @Test
    @DisplayName("ScreenFader resets alpha cleanly when startTransition is called mid-transition")
    void testRestartMidTransitionResetsAlphaCleanly() {
        ScreenFader fader = new ScreenFader();
        AtomicInteger firstCount = new AtomicInteger(0);
        AtomicInteger secondCount = new AtomicInteger(0);

        fader.startTransition(0.4f, firstCount::incrementAndGet);
        fader.update(0.3f); // alpha = 0.75
        assertEquals(0, firstCount.get());

        // Restart transition mid-fade: alpha must reset to 0 so full 0.4s fade-out is required again
        fader.startTransition(0.4f, secondCount::incrementAndGet);
        assertTrue(fader.isInputLocked());

        fader.update(0.2f); // alpha = 0.50 (would have fired immediately if alpha stayed at 0.75)
        assertEquals(0, firstCount.get());
        assertEquals(0, secondCount.get());

        fader.update(0.25f); // reaches 1.0 -> fires second callback only
        assertEquals(0, firstCount.get());
        assertEquals(1, secondCount.get());
        assertTrue(fader.isInputLocked());

        fader.update(0.5f); // completes fade-in -> IDLE
        assertFalse(fader.isInputLocked());
    }

    @Test
    @DisplayName("ScreenFader handles zero duration instantly without locking input")
    void testInstantTransition() {
        ScreenFader fader = new ScreenFader();
        AtomicInteger callbackCount = new AtomicInteger(0);

        fader.startTransition(0.0f, callbackCount::incrementAndGet);

        assertEquals(1, callbackCount.get());
        assertFalse(fader.isInputLocked());
    }

    @Test
    @DisplayName("ScreenFader still completes fade-in and unlocks input when midpoint callback throws")
    void testCallbackExceptionStillCompletesAndUnlocksInput() {
        ScreenFader fader = new ScreenFader();
        fader.startTransition(0.2f, () -> {
            throw new IllegalStateException("swap failed");
        });

        assertTrue(fader.isInputLocked());
        fader.update(0.25f); // midpoint throws, transitions to FADING_IN
        assertTrue(fader.isInputLocked());
        fader.update(0.25f); // completes fade-in -> IDLE
        assertFalse(fader.isInputLocked());
    }
}
