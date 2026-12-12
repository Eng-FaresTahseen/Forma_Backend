package com.ft.forma.appupdate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Version / force-update rules (pure logic). */
class UpdatePolicyTest {

    private static UpdatePolicy.Decision d(int current, int latest, int min, boolean force) {
        return UpdatePolicy.evaluate(current, latest, min, force);
    }

    @Test
    void updateOnlyWhenLatestIsGreater() {
        assertTrue(d(11, 12, 0, false).updateAvailable());
        assertFalse(d(12, 12, 0, false).updateAvailable());
        assertFalse(d(13, 12, 0, false).updateAvailable());
    }

    @Test
    void belowMinimumSupportedIsMandatory() {
        var x = d(5, 12, 8, false);
        assertTrue(x.updateAvailable());
        assertTrue(x.forceUpdate());
    }

    @Test
    void atOrAboveMinimumIsOptionalUnlessStoredForce() {
        assertFalse(d(8, 12, 8, false).forceUpdate());
        assertTrue(d(8, 12, 8, true).forceUpdate());
        assertTrue(d(11, 12, 0, true).forceUpdate());
    }

    @Test
    void upToDateClientNeverGetsForceEvenWithStoredFlag() {
        var x = d(12, 12, 12, true);
        assertFalse(x.updateAvailable());
        assertFalse(x.forceUpdate());
        assertFalse(d(20, 12, 12, true).forceUpdate());
    }
}
