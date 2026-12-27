package com.goodcontent.poweredchunkloaders;

import java.util.ArrayList;
import java.util.Collections;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AtmosphericEchoIndexTest {
    @Test void colocatedEchoesCoalesceAndOnlyNearestBoundedColumnsAreSent() {
        var projected = new ArrayList<AtmosphericEchoIndex.Echo>();
        for (int x=-100;x<=100;x++) projected.add(new AtmosphericEchoIndex.Echo(x,0,"STARVED"));
        projected.add(new AtmosphericEchoIndex.Echo(0,0,"DISABLED"));
        projected.add(new AtmosphericEchoIndex.Echo(0,0,"SUPPLIED"));
        projected.add(new AtmosphericEchoIndex.Echo(10_000,0,"SUPPLIED"));
        var result = new AtmosphericEchoIndex(projected).nearby(0,0);
        assertEquals(AtmosphericEchoIndex.MAX_ECHOES, result.size());
        assertEquals(result.size(), result.stream().map(AtmosphericEchoIndex.Echo::x).distinct().count());
        assertEquals(new AtmosphericEchoIndex.Echo(0,0,"SUPPLIED"), result.get(0));
        assertTrue(result.stream().allMatch(near -> Math.abs(near.x()) <= 8));
        Collections.reverse(projected);
        assertEquals(result, new AtmosphericEchoIndex(projected).nearby(0,0));
    }

    @Test void signedBucketSearchKeepsPreciseRadiusAndRejectsNonfinitePositions() {
        var inside = new AtmosphericEchoIndex.Echo(-1_767,0,"STANDBY");
        var index = new AtmosphericEchoIndex(java.util.List.of(inside, new AtmosphericEchoIndex.Echo(-1_768,0,"SUPPLIED")));
        assertEquals(java.util.List.of(inside), index.nearby(-1_000,0));
        assertTrue(index.nearby(Double.NaN,0).isEmpty());
        assertTrue(index.nearby(Double.POSITIVE_INFINITY,0).isEmpty());
    }
}
