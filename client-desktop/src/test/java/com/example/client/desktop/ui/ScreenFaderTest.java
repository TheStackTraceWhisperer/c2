package com.example.client.desktop.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenFaderTest {

    @Test
    @DisplayName("ScreenFader locks input during fade-out, runs callback once at midpoint, and unlocks for fade-in")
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

        // Step another 0.25s -> reaches black midpoint, fires callback once, unlocks input during fade-in
        fader.update(0.25f);
        assertEquals(1, callbackCount.get(), "Callback should execute when reaching black");
        assertFalse(fader.isInputLocked(), "Input should unlock when fading in");

        // Step 0.5s -> completes fade-in without re-firing callback or re-locking input
        fader.update(0.5f);
        assertEquals(1, callbackCount.get());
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
    @DisplayName("ScreenFader unlocks input even when midpoint callback throws")
    void testCallbackExceptionStillUnlocksInput() {
        ScreenFader fader = new ScreenFader();
        fader.startTransition(0.2f, () -> {
            throw new IllegalStateException("swap failed");
        });

        assertTrue(fader.isInputLocked());
        fader.update(0.25f);
        assertFalse(fader.isInputLocked());
    }
}
