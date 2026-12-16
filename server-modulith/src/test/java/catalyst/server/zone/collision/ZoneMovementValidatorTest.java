package catalyst.server.zone.collision;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class ZoneMovementValidatorTest {

    @Test
    @DisplayName("Velocity clamping enforces horizontal XZ speed independently from vertical jump/fall speed")
    void testClampVelocitySplitsHorizontalAndVertical() {
        // Legitimate terminal fall (50 m/s downward) + running (6 m/s horizontal) must not be throttled
        ZoneMovementValidator.ClampedVelocity falling = ZoneMovementValidator.clampVelocity(6.0f, 50.0f, 0.0f);
        assertThat(falling.vx()).isCloseTo(6.0f, offset(0.001f));
        assertThat(falling.vy()).isCloseTo(50.0f, offset(0.001f));
        assertThat(falling.vz()).isCloseTo(0.0f, offset(0.001f));

        // Horizontal speed hack (40, 0, 30 -> 50 m/s) scales XZ down to 25 m/s without altering vertical velocity
        ZoneMovementValidator.ClampedVelocity speedHack = ZoneMovementValidator.clampVelocity(40.0f, 10.0f, 30.0f);
        assertThat(Math.hypot(speedHack.vx(), speedHack.vz())).isCloseTo(25.0, offset(0.01));
        assertThat(speedHack.vy()).isCloseTo(10.0f, offset(0.001f));

        // Upward fly velocity (-40 m/s in -Y=Up) caps at -15 m/s; downward velocity (+90 m/s) caps at +55 m/s
        assertThat(ZoneMovementValidator.clampVelocity(0f, -40f, 0f).vy())
                .isCloseTo(-ZoneMovementValidator.MAX_UPWARD_SPEED_UNITS_PER_SEC, offset(0.001f));
        assertThat(ZoneMovementValidator.clampVelocity(0f, 90f, 0f).vy())
                .isCloseTo(ZoneMovementValidator.MAX_TERMINAL_FALL_SPEED_UNITS_PER_SEC, offset(0.001f));
    }

    @Test
    @DisplayName("Full 80m free-fall at 20 Hz with horizontal running passes every tick without rubberbanding")
    void testFull80mFreeFallNeverRubberbands() {
        float dt = 0.05f;
        float gravity = 20.0f;
        float terminalVel = 50.0f;
        float x = 0.0f;
        float y = -80.0f; // 80m above y=0 floor in native FFXI (-Y=Up)
        float z = 0.0f;
        float vy = 0.0f;
        int ticks = 0;

        while (y < 0.0f && ticks < 200) {
            float prevVy = vy;
            vy = Math.min(terminalVel, vy + gravity * dt);
            float nextX = x + 6.0f * dt;
            float nextY = Math.min(0.0f, y + 0.5f * (prevVy + vy) * dt);

            ZoneMovementValidator.DisplacementValidationResult check = ZoneMovementValidator.validateDisplacement(
                    x, y, z, nextX, nextY, z, 0.0, dt);

            assertThat(check.allowed())
                    .as("Tick %d at y=%.2f->%.2f (vy=%.2f) should be allowed", ticks, y, nextY, vy)
                    .isTrue();
            x = nextX;
            y = nextY;
            ticks++;
        }

        assertThat(y).isEqualTo(0.0f);
        assertThat(ticks).isGreaterThan(50).isLessThan(70);
    }

    @Test
    @DisplayName("Horizontal speed hacks, upward fly teleports, and downward teleports are rejected")
    void testAntiCheatRejections() {
        // Horizontal speed hack (3.0m > 2.5m per tick)
        var horizHack = ZoneMovementValidator.validateDisplacement(
                0f, 0f, 0f, 3.0f, 0f, 0f, 0.0, 0.05f);
        assertThat(horizHack.allowed()).isFalse();
        assertThat(horizHack.reason()).isEqualTo("EXCEEDED_MAX_HORIZONTAL_DISTANCE");

        // Accumulated horizontal burst within same tick exceeds 2.5m
        var burstHack = ZoneMovementValidator.validateDisplacement(
                0f, 0f, 0f, 1.0f, 0f, 0f, 1.8, 0.05f);
        assertThat(burstHack.allowed()).isFalse();
        assertThat(burstHack.reason()).isEqualTo("EXCEEDED_MAX_HORIZONTAL_DISTANCE");

        // Upward fly hack (-4.0m in 1 tick in -Y=Up space)
        var flyHack = ZoneMovementValidator.validateDisplacement(
                0f, 0f, 0f, 0f, -4.0f, 0f, 0.0, 0.05f);
        assertThat(flyHack.allowed()).isFalse();
        assertThat(flyHack.reason()).isEqualTo("EXCEEDED_MAX_UPWARD_DISPLACEMENT");

        // Downward teleport (+20.0m in 1 tick exceeds 55 * 0.05 * 2 = 5.5m)
        var downTeleport = ZoneMovementValidator.validateDisplacement(
                0f, -80f, 0f, 0f, -60f, 0f, 0.0, 0.05f);
        assertThat(downTeleport.allowed()).isFalse();
        assertThat(downTeleport.reason()).isEqualTo("EXCEEDED_MAX_DOWNWARD_DISPLACEMENT");

        // Non-finite input rejected cleanly
        var nanInput = ZoneMovementValidator.validateDisplacement(
                0f, 0f, 0f, Float.NaN, 0f, 0f, 0.0, 0.05f);
        assertThat(nanInput.allowed()).isFalse();
        assertThat(nanInput.reason()).isEqualTo("NON_FINITE_COORDINATES");
    }
}
