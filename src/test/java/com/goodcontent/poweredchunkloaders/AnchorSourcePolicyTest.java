package com.goodcontent.poweredchunkloaders;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class AnchorSourcePolicyTest {
    @Test
    void oneFullSourceAnchorCanPayImpossibleMatter() {
        assertTrue(AnchorMath.canSatisfySingleSourceRequest(144_000, 100_000));
        assertFalse(AnchorMath.canSatisfySingleSourceRequest(99_999, 100_000));
    }

    @Test
    void insertionNeverDebitsOverfullOrFullSavedBuffers() {
        assertEquals(0, AnchorMath.acceptedInsertion(300, 256, 0));
        assertEquals(0, AnchorMath.acceptedInsertion(300, 256, Integer.MAX_VALUE));
        assertEquals(0, AnchorMath.acceptedInsertion(256, 256, 1));
        assertEquals(6, AnchorMath.acceptedInsertion(250, 256, 100));
    }

    @Test
    void pairValidationAllowsExactCapacityAndKeepsGrandfatheredStoredCharge() {
        assertTrue(AnchorMath.canProvideTick(256, 256));
        assertFalse(AnchorMath.canProvideTick(255, 256));
        assertEquals(300, AnchorMath.chargeWithCapacity(300, 2, 256));
        assertEquals(2, AnchorMath.chargeWithCapacity(-700, 2, 256));
        assertEquals(Integer.MAX_VALUE, AnchorMath.chargeWithCapacity(Integer.MAX_VALUE - 1, 100, Integer.MAX_VALUE));
        assertEquals(2, AnchorMath.pressureVolume(21));
        assertEquals(2, AnchorMath.pressureVolume(39));
        assertEquals(107_374_183, AnchorMath.pressureVolume(Integer.MAX_VALUE));
        assertEquals("minecraft:overworld", AnchorConfig.canonicalDimension("overworld"));
        assertEquals("minecraft:overworld", AnchorConfig.canonicalDimension("minecraft:overworld"));
    }

    @Test
    void smallerKineticCapacitySealsOldExcessUntilCapacityIsRaisedAgain() {
        var limited = AnchorMath.reconcileKineticCapacity(400, 0, 0, 100);
        assertEquals(new AnchorMath.KineticBuffer(100, 300, 100), limited);
        var afterServiceAndReload = AnchorMath.reconcileKineticCapacity(40, limited.retained(), limited.lastCapacity(), 100);
        assertEquals(new AnchorMath.KineticBuffer(40, 300, 100), afterServiceAndReload);
        assertEquals(new AnchorMath.KineticBuffer(140, 200, 200), AnchorMath.reconcileKineticCapacity(40, 300, 100, 200));
        assertEquals(new AnchorMath.KineticBuffer(0, 0, 100), AnchorMath.reconcileKineticCapacity(-100, -1, 0, 100));
    }

    @Test
    void interruptedAndContinuousServiceConsumeTheSameActiveTicks() {
        AnchorMath.TimedServiceDebit continuous = new AnchorMath.TimedServiceDebit(1, 0, true);
        AnchorMath.TimedServiceDebit interrupted = new AnchorMath.TimedServiceDebit(1, 0, true);
        for (int i = 0; i < 16; i++) {
            continuous = AnchorMath.consumeTimedServiceTick(continuous.units(), continuous.creditTicks(), 20);
        }
        for (int i = 0; i < 20; i++) {
            if (i < 8 || i >= 12) {
                interrupted = AnchorMath.consumeTimedServiceTick(interrupted.units(), interrupted.creditTicks(), 20);
            }
        }
        assertEquals(continuous, interrupted);
        while (continuous.creditTicks() > 0) {
            continuous = AnchorMath.consumeTimedServiceTick(continuous.units(), continuous.creditTicks(), 20);
        }
        assertFalse(AnchorMath.consumeTimedServiceTick(continuous.units(), continuous.creditTicks(), 20).consumed());
    }

    @Test
    void refillAndReloadPreserveRemainingActiveTimeWithoutFreeInterval() {
        AnchorMath.TimedServiceDebit credit = AnchorMath.consumeTimedServiceTick(1, 0, 20);
        for (int i = 0; i < 8; i++) credit = AnchorMath.consumeTimedServiceTick(credit.units(), credit.creditTicks(), 20);
        AnchorMath.TimedServiceDebit reloaded = new AnchorMath.TimedServiceDebit(credit.units(), credit.creditTicks(), credit.consumed());
        AnchorMath.TimedServiceDebit refilled = AnchorMath.consumeTimedServiceTick(reloaded.units() + 1, reloaded.creditTicks(), 20);
        assertEquals(1, refilled.units());
        assertEquals(10, refilled.creditTicks());
        assertTrue(refilled.consumed());
    }

    @Test
    void timedServiceRejectsInvalidIntervals() {
        assertThrows(IllegalArgumentException.class, () -> AnchorMath.consumeTimedServiceTick(1, 0, 0));
    }
}
