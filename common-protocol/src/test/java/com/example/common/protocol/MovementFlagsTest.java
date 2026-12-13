package com.example.common.protocol;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovementFlagsTest {

    @Test
    void walkingAndWadingBitmasksAndHelpers() {
        assertEquals(1 << 8, MovementFlags.WALKING);
        assertEquals(1 << 9, MovementFlags.WADING);

        assertFalse(MovementFlags.isWalking(MovementFlags.FORWARD));
        assertFalse(MovementFlags.isWading(MovementFlags.FORWARD));

        int combined = MovementFlags.FORWARD | MovementFlags.WALKING | MovementFlags.WADING;
        assertTrue(MovementFlags.isWalking(combined));
        assertTrue(MovementFlags.isWading(combined));
    }
}
