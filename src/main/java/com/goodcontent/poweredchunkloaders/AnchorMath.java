package com.goodcontent.poweredchunkloaders;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class AnchorMath {
    private static final List<ChunkOffset> CENTERED_3X3;

    static {
        List<ChunkOffset> offsets = new ArrayList<>(9);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) offsets.add(new ChunkOffset(x, z));
        }
        CENTERED_3X3 = Collections.unmodifiableList(offsets);
    }

    public static List<ChunkOffset> centered3x3() { return CENTERED_3X3; }

    public static double chargeFraction(int stored, int capacity) {
        if (capacity <= 0) return 0.0;
        return Math.max(0.0, Math.min(1.0, stored / (double) capacity));
    }

    public static int chargeSegments(double fraction) {
        return (int)Math.ceil(Math.max(0.0, Math.min(1.0, fraction)) * 9.0);
    }

    public static float animationAngle(long tick, float partialTick, double degreesPerTick) {
        return (float)(((tick + (double)partialTick) * degreesPerTick) % 360.0);
    }

    public static String prepaidSuffix(int ticks) { return ticks > 0 ? "; " + ticks + " prepaid ticks" : ""; }

    /** A lower capacity never makes an insertion withdraw already stored charge. */
    public static int acceptedInsertion(int stored, int capacity, int requested) {
        long room = Math.max(0L, (long) capacity - stored);
        return (int) Math.min(Math.max(0, requested), room);
    }

    public static int chargeWithCapacity(int stored, int added, int capacity) {
        int normalized = Math.max(0, stored);
        return normalized + acceptedInsertion(normalized, capacity, added);
    }

    public record KineticBuffer(int active, long retained, int lastCapacity) {}

    /** A reduced limit seals the excess until a deliberate later increase restores room. */
    public static KineticBuffer reconcileKineticCapacity(int active, long retained, int previousCapacity, int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Kinetic capacity must be positive");
        active = Math.max(0, active);
        retained = Math.max(0L, retained);
        if (active > capacity) {
            long moved = active - (long)capacity;
            retained = retained > Long.MAX_VALUE - moved ? Long.MAX_VALUE : retained + moved;
            active = capacity;
        } else if (previousCapacity > 0 && capacity > previousCapacity) {
            int released = (int)Math.min(Math.min(capacity - (long)previousCapacity, capacity - (long)active), retained);
            retained -= released;
            active += released;
        }
        return new KineticBuffer(active, retained, capacity);
    }

    public static boolean canProvideTick(int capacity, int cost) {
        return cost > 0 && capacity >= cost;
    }

    public static int pressureVolume(int airCapacity) {
        return (int) Math.max(1L, ((long) airCapacity + 19L) / 20L);
    }

    public static int serviceTicksForHours(int hours) {
        return Math.multiplyExact(hours, 72_000);
    }

    /**
     * Debits one active service tick from a prepaid timed resource.
     *
     * The returned state is deliberately independent of wall-clock time: a
     * redstone pause or a block reload leaves the remaining active-time credit
     * untouched.  When no credit remains, the first active tick pays for a
     * complete interval and immediately consumes that tick from it.
     */
    public static TimedServiceDebit consumeTimedServiceTick(int units, int creditTicks, int interval) {
        if (units < 0 || creditTicks < 0 || interval <= 0) {
            throw new IllegalArgumentException("Timed service state must be non-negative and have a positive interval");
        }
        if (creditTicks > 0) return new TimedServiceDebit(units, creditTicks - 1, true);
        if (units == 0) return new TimedServiceDebit(units, 0, false);
        return new TimedServiceDebit(units - 1, interval - 1, true);
    }

    public record TimedServiceDebit(int units, int creditTicks, boolean consumed) {}

    public static boolean canSatisfySingleSourceRequest(int stored, int requested) {
        return requested >= 0 && stored >= requested;
    }

    public record ChunkOffset(int x, int z) {}

    private AnchorMath() {}
}
