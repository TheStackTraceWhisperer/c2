package catalyst.client.desktop.ui;

import imgui.ImColor;
import imgui.ImGui;
import lombok.extern.slf4j.Slf4j;

/**
 * Screen fader for cross-zone transitions and scene changes.
 * Provides smooth fade-to-black, asset-swap callback when fully black, and fade-in,
 * keeping input locked throughout the entire transition lifecycle until returning to IDLE.
 */
@Slf4j
public class ScreenFader {

    private enum State {
        IDLE,
        FADING_OUT,
        HOLDING,
        FADING_IN
    }

    private State state = State.IDLE;
    private float alpha = 0.0f;

    private float fadeSpeed = 2.5f; // Duration = ~0.4s (1.0 / 2.5)
    private Runnable onBlackCallback;

    public void startTransition(float durationSeconds, Runnable onBlack) {
        if (durationSeconds <= 0.001f) {
            this.onBlackCallback = null;
            this.state = State.IDLE;
            this.alpha = 0.0f;
            if (onBlack != null) {
                try {
                    onBlack.run();
                } catch (Exception e) {
                    log.error("Error executing instant screen fader callback", e);
                }
            }
            return;
        }

        this.fadeSpeed = 1.0f / durationSeconds;
        this.onBlackCallback = onBlack;
        this.alpha = 0.0f;
        this.state = State.FADING_OUT;
    }

    public void update(float dt) {
        if (state == State.IDLE) {
            alpha = 0.0f;
            return;
        }
        float safeDt = Math.max(0.0f, dt);
        if (state == State.FADING_OUT) {
            stepFadingOut(safeDt);
        } else if (state == State.FADING_IN) {
            stepFadingIn(safeDt);
        }
    }

    private void stepFadingOut(float safeDt) {
        alpha += fadeSpeed * safeDt;
        if (alpha < 1.0f) {
            return;
        }
        alpha = 1.0f;
        state = State.HOLDING;
        runOnBlackCallback();
        if (state == State.HOLDING) {
            state = State.FADING_IN;
        }
    }

    private void runOnBlackCallback() {
        Runnable callback = onBlackCallback;
        onBlackCallback = null;
        if (callback == null) {
            return;
        }
        try {
            callback.run();
        } catch (Exception e) {
            log.error("Error executing screen fader black callback", e);
        }
    }

    private void stepFadingIn(float safeDt) {
        alpha -= fadeSpeed * safeDt;
        if (alpha <= 0.0f) {
            alpha = 0.0f;
            state = State.IDLE;
        }
    }

    public void render(long windowHandle, int width, int height) {
        if (windowHandle == 0L || state == State.IDLE || alpha <= 0.001f) {
            return;
        }

        int clampedAlpha = Math.clamp((int) (alpha * 255.0f), 0, 255);
        int color = ImColor.intToColor(0, 0, 0, clampedAlpha);

        // Render black overlay on top of all windows and viewport
        ImGui.getForegroundDrawList().addRectFilled(0, 0, width, height, color);
    }

    /**
     * Keeps player/camera input locked throughout FADING_OUT, HOLDING (black), and FADING_IN
     * so stray input cannot walk back across a return zone line before the screen fades in.
     */
    public boolean isInputLocked() {
        return state == State.FADING_OUT || state == State.HOLDING || state == State.FADING_IN;
    }
}
