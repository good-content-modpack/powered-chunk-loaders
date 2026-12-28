package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.blockentity.ChargeIndicatorSync;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnchorDisplayAndSettingsTest {
    @Test void independentEditsFromSameViewMergeButConflictingEditRefreshes() {
        var opened = new AtmosphericSettingsEdit(1, 0);
        var radiusEdit = new AtmosphericSettingsEdit(3, 0);
        var priorityEdit = new AtmosphericSettingsEdit(1, 8);
        var latest = AtmosphericSettingsEdit.apply(opened, radiusEdit, opened);
        assertEquals(radiusEdit, latest);
        assertEquals(new AtmosphericSettingsEdit(3, 8), AtmosphericSettingsEdit.apply(opened, priorityEdit, latest));
        assertNull(AtmosphericSettingsEdit.apply(opened, new AtmosphericSettingsEdit(2, 8), latest));
        assertEquals(latest, AtmosphericSettingsEdit.apply(opened, radiusEdit, latest));
    }

    @Test void displaySyncOnlySendsChangedSegmentsAndDoesNotPollEveryTick() {
        var sync = new ChargeIndicatorSync();
        int empty = AnchorMath.chargeSegments(0);
        int filled = AnchorMath.chargeSegments(.30);
        assertEquals(0, empty);
        assertEquals(3, filled);
        assertTrue(sync.due(100, empty));
        sync.sent(100, empty);
        assertFalse(sync.due(10000, empty));
        assertFalse(sync.due(119, filled));
        assertTrue(sync.due(120, filled));
        sync.sent(120, filled);
        assertFalse(sync.due(200, AnchorMath.chargeSegments(.33)));
        assertTrue(sync.due(200, AnchorMath.chargeSegments(.35)));
    }

    @Test void highTickRingAnimationsStillInterpolateIndependently() {
        long tick = 1L << 23;
        for (double rate : new double[]{.35, -.35 * .72}) {
            float first = AnchorMath.animationAngle(tick, 0, rate);
            float midway = AnchorMath.animationAngle(tick, .5f, rate);
            assertEquals(rate * .5, Math.IEEEremainder(midway - first, 360), .0001);
            assertEquals(((tick + .5) * rate) % 360, midway, .0001);
        }
    }

    @Test void prepaidServiceCanRemainWithZeroStoredUnits() {
        var ordinary = new CompoundTag();
        assertEquals("", AnchorMath.prepaidSuffix(ordinary.getInt("spiritServiceCreditTicks")));
        ordinary.putInt("spiritServiceCreditTicks", 19);
        assertEquals(0, ordinary.getInt("spirits"));
        assertEquals("; 19 prepaid ticks", AnchorMath.prepaidSuffix(ordinary.getInt("spiritServiceCreditTicks")));
    }
}
