package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.AethereumAllocation.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.goodcontent.poweredchunkloaders.AethereumAllocation.plan;
import static org.junit.jupiter.api.Assertions.*;

final class AethereumAllocationTest {
    private static final String LOCAL = "aether:the_aether";
    private static final String REMOTE = "minecraft:overworld";
    private static final List<Column> SUPPLIERS = List.of(new Column(0, 0));

    private static Anchor anchor(int id, String dimension, int x, int radius, int priority) {
        return new Anchor(new UUID(0, id), dimension, new Column(x, 0), radius, priority);
    }

    @Test void fullHeightEchoesUseCircularBlockDistanceNotChunkDistance() {
        var supplier = new Column(-64, 30);
        assertTrue(supplier.covers(new Column(64, 30)));
        assertFalse(supplier.covers(new Column(64, 31)));
        assertFalse(supplier.covers(new Column(-155, -61)));
        assertFalse(new Column(Integer.MIN_VALUE, 0).covers(new Column(Integer.MAX_VALUE, 0)));
    }

    @Test void overlappingPassesOnlyCheckEachDimensionQualifiedChunkOnce() {
        var first = anchor(1, LOCAL, 0, 1, 0);
        var second = anchor(2, REMOTE, 0, 1, 0);
        var third = anchor(3, REMOTE, 0, 1, 0);
        var calls = new java.util.HashMap<Chunk, Integer>();
        var simulated = AethereumAllocation.memoizedPlayerCoverage(c -> {
            calls.merge(c, 1, Integer::sum);
            return c.dimension().equals(LOCAL);
        });
        var anchors = List.of(first, second, third);
        var result = plan(LOCAL, anchors, SUPPLIERS, 9, simulated);
        assertEquals(State.STANDBY, result.states().get(first.id()));
        assertEquals(State.SUPPLIED, result.states().get(second.id()));
        assertEquals(State.SUPPLIED, result.states().get(third.id()));
        assertEquals(result, plan(LOCAL, anchors, SUPPLIERS, 9, simulated));
        assertEquals(18, calls.size());
        assertTrue(calls.values().stream().allMatch(n -> n == 1));
    }

    @Test void localFirstThenNumericalPriorityAndStableTies() {
        var local = anchor(5, LOCAL, 0, 0, Integer.MIN_VALUE);
        var low = anchor(1, REMOTE, 0, 0, 2);
        var first = anchor(2, REMOTE, 16, 0, 3);
        var second = anchor(3, REMOTE, 32, 0, 3);
        var result = plan(LOCAL, List.of(second, first, low, local), SUPPLIERS, 2, c -> false);
        assertEquals(Set.of(local.id(), first.id()), Set.copyOf(result.ticketOwners().values()));
        assertEquals(State.STARVED, result.states().get(second.id()));
        assertEquals(State.STARVED, result.states().get(low.id()));
        assertEquals(result, plan(LOCAL, List.of(low, local, first, second), SUPPLIERS, 2, c -> false));
    }

    @Test void oneSupplierOverlappingFootprintsAndPlayerCoverage() {
        var a = anchor(1, REMOTE, -1, 1, 0);
        var b = anchor(2, REMOTE, 0, 1, 0);
        var c = anchor(3, REMOTE, 0, 0, 0);
        var player = new Chunk(REMOTE, -1, 0);
        var result = plan(LOCAL, List.of(a, b, c), SUPPLIERS, 11, player::equals);
        assertEquals(11, result.ticketOwners().size()); // 4x3 minus the player chunk
        assertFalse(result.ticketOwners().containsKey(player));
        assertEquals(a.id(), result.ticketOwners().get(new Chunk(REMOTE, -2, 0)));
        assertEquals(a.id(), result.ticketOwners().get(new Chunk(REMOTE, 0, 0)));
        assertEquals(State.SUPPLIED, result.states().get(c.id()));
        assertEquals(State.STANDBY, plan(LOCAL, List.of(a), SUPPLIERS, 0, x -> true).states().get(a.id()));
    }

    @Test void paidCenterIsReusedForTheValidatedUnionButNeverPaysADifferentChunk() {
        var staleFirst = anchor(1, REMOTE, 0, 1, 1);
        var validSecond = anchor(2, REMOTE, 0, 1, 0);
        var initial = plan(LOCAL, List.of(validSecond, staleFirst), SUPPLIERS, 9, c -> false);
        assertEquals(Set.of(staleFirst.id()), Set.copyOf(initial.ticketOwners().values()));
        var paidCenter = Set.of(new Chunk(REMOTE, 0, 0));
        var restored = plan(LOCAL, List.of(validSecond), SUPPLIERS, 8, c -> false, paidCenter);
        assertEquals(Set.of(validSecond.id()), Set.copyOf(restored.ticketOwners().values()));
        assertEquals(9, restored.ticketOwners().size());
        assertEquals(8, restored.unpaidCount(paidCenter));
        var unrelated = Set.of(new Chunk(LOCAL, 0, 0));
        assertEquals(State.STARVED, plan(LOCAL, List.of(validSecond), SUPPLIERS, 8, c -> false, unrelated).states().get(validSecond.id()));
    }

    @Test void collidingIdentitiesAcrossDimensionsDoNotBillOrTakeOwnership() {
        var result = plan(LOCAL, List.of(anchor(7, LOCAL, 0, 1, 99), anchor(7, REMOTE, 16, 1, 99),
                anchor(3, LOCAL, 64, 0, 0)), SUPPLIERS, 1, c -> false);
        assertEquals(Set.of(new Chunk(LOCAL,4,0)), result.ticketOwners().keySet());
        assertFalse(result.states().containsKey(new UUID(0, 7)));
    }

    @Test void signedSupplierBucketsKeepExactCircularBoundaries() {
        var suppliers = List.of(new Column(-256, 0), new Column(10_000, 10_000));
        var inside = anchor(1, REMOTE, -128, 0, 2);
        var outside = anchor(2, REMOTE, -127, 0, 1);
        var result = plan(LOCAL, List.of(outside, inside), suppliers, 2, c -> false);
        assertEquals(State.SUPPLIED, result.states().get(inside.id()));
        assertEquals(State.DISCONNECTED, result.states().get(outside.id()));
    }

    @Test void noAtmosphericCreditOrFreeRestartAfterBlackout() {
        var anchors = List.of(anchor(1, LOCAL, 0, 0, 0), anchor(2, REMOTE, 0, 0, 0));
        var full = plan(LOCAL, anchors, SUPPLIERS, 200, c -> false);
        assertEquals(2, full.ticketOwners().size()); // same X/Z, different dimensions
        assertTrue(plan(LOCAL, anchors, SUPPLIERS, 0, c -> false).ticketOwners().isEmpty());
        assertEquals(full, plan(LOCAL, anchors, SUPPLIERS, 2, c -> false));
        var offline = plan(LOCAL, anchors, List.of(), 2, c -> false);
        assertEquals(State.DISCONNECTED, offline.states().get(anchors.get(1).id()));
        assertEquals(1, offline.ticketOwners().size());
    }

    @Test void configurableDimensionAndNoPartialFootprints() {
        var big = anchor(1, "example:sky", 4096, 3, 50);
        var small = anchor(2, "example:sky", 0, 2, 1);
        var result = plan("example:sky", List.of(big, small), List.of(), 48, c -> false);
        assertEquals(State.STARVED, result.states().get(big.id()));
        assertEquals(25, result.ticketOwners().size());
        assertEquals(49, plan("example:sky", List.of(big), List.of(), 49, c -> false).ticketOwners().size());
        assertThrows(IllegalArgumentException.class, () -> anchor(3, LOCAL, 0, 4, 0));
    }
}
