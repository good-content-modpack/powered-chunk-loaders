package com.goodcontent.poweredchunkloaders;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** One allocation interval. No energy is stored here and planning never loads a chunk. */
public final class AethereumAllocation {
    public static final int ECHO_RADIUS = 128;
    public static final int ECHO_VIEW_DISTANCE = 768;

    /** Block coordinates. Echoes span the full build height, so Y never affects a connection. */
    public record Column(int x, int z) {
        public boolean covers(Column echo) {
            long dx = (long) x - echo.x;
            long dz = (long) z - echo.z;
            return Math.abs(dx) <= ECHO_RADIUS && Math.abs(dz) <= ECHO_RADIUS
                    && dx * dx + dz * dz <= ECHO_RADIUS * ECHO_RADIUS;
        }
    }

    public record Anchor(UUID id, String dimension, Column position, int radius, int priority) {
        public Anchor {
            if (radius < 0 || radius > 3) throw new IllegalArgumentException("Expected a chunk radius of 0..3");
        }
    }

    public record Chunk(String dimension, int x, int z) {}
    public enum State { DISCONNECTED, STANDBY, STARVED, SUPPLIED }

    /** Only apply tickets after the network has actually paid for the returned unique chunks. */
    public record Plan(Map<UUID, State> states, Map<Chunk, UUID> ticketOwners) {
        public Plan {
            states = Map.copyOf(states);
            ticketOwners = Map.copyOf(ticketOwners);
        }
        public int unpaidCount(Set<Chunk> prepaid) {
            return (int) ticketOwners.keySet().stream().filter(chunk -> !prepaid.contains(chunk)).count();
        }
    }

    /**
     * Pass enabled anchors (including unloaded ones), registered supplier columns in the atmospheric
     * dimension, and the combined provider capacity in whole chunk intervals. Player simulation must
     * exclude forced tickets, or a loader would appear to satisfy its own demand on the next pass.
     */
    public static Plan plan(String atmosphere, Collection<Anchor> enabled, Collection<Column> suppliers,
                            int capacity, Predicate<Chunk> simulatedByPlayer) {
        return plan(atmosphere, enabled, suppliers, capacity, simulatedByPlayer, Set.of());
    }

    static List<Anchor> ordered(String atmosphere, Collection<Anchor> anchors) {
        return anchors.stream().sorted(Comparator.comparing((Anchor a) -> !atmosphere.equals(a.dimension))
                .thenComparing(Comparator.comparingInt(Anchor::priority).reversed())
                .thenComparing(Anchor::id)).toList();
    }

    static Plan plan(String atmosphere, Collection<Anchor> enabled, Collection<Column> suppliers,
                     int capacity, Predicate<Chunk> simulatedByPlayer, Set<Chunk> prepaid) {
        if (capacity < 0) throw new IllegalArgumentException("Negative network capacity");
        var ordered = ordered(atmosphere, enabled);
        var supplierBuckets = new HashMap<Long, List<Column>>();
        for (Column supplier : suppliers) supplierBuckets.computeIfAbsent(bucket(supplier.x(),supplier.z()),
                unused -> new ArrayList<>()).add(supplier);
        Map<UUID, State> states = new HashMap<>();
        Map<Chunk, UUID> tickets = new HashMap<>();
        var extra = new ArrayList<Chunk>(49);
        var identities = new HashMap<UUID,Integer>();
        for (Anchor anchor : ordered) identities.merge(anchor.id(), 1, Integer::sum);
        int remaining = capacity;
        for (Anchor anchor : ordered) {
            if (identities.get(anchor.id()) != 1) continue;
            if (!atmosphere.equals(anchor.dimension) && !covered(supplierBuckets, anchor.position)) {
                states.put(anchor.id, State.DISCONNECTED);
                continue;
            }
            int cx = Math.floorDiv(anchor.position.x, 16);
            int cz = Math.floorDiv(anchor.position.z, 16);
            extra.clear();
            boolean needsService = false;
            for (int x = cx - anchor.radius; x <= cx + anchor.radius; x++) {
                for (int z = cz - anchor.radius; z <= cz + anchor.radius; z++) {
                    Chunk chunk = new Chunk(anchor.dimension, x, z);
                    if (simulatedByPlayer.test(chunk)) continue;
                    needsService = true;
                    if (!tickets.containsKey(chunk)) extra.add(chunk);
                }
            }
            // Never start a partial footprint. A smaller lower-priority request may still fit.
            int newCost = (int) extra.stream().filter(chunk -> !prepaid.contains(chunk)).count();
            if (newCost > remaining) {
                states.put(anchor.id, State.STARVED);
            } else {
                remaining -= newCost;
                for (Chunk chunk : extra) tickets.put(chunk, anchor.id);
                states.put(anchor.id, needsService ? State.SUPPLIED : State.STANDBY);
            }
        }
        return new Plan(states, tickets);
    }

    static Predicate<Chunk> memoizedPlayerCoverage(Predicate<Chunk> lookup) {
        Map<Chunk, Boolean> cache = new HashMap<>();
        return chunk -> cache.computeIfAbsent(chunk, lookup::test);
    }

    private static long bucket(int x,int z) { return key(Math.floorDiv(x,ECHO_RADIUS),Math.floorDiv(z,ECHO_RADIUS)); }
    private static long key(int x,int z) { return ((long)x<<32) ^ (z&0xffffffffL); }
    private static boolean covered(Map<Long,List<Column>> buckets, Column anchor) {
        int bx=Math.floorDiv(anchor.x(),ECHO_RADIUS),bz=Math.floorDiv(anchor.z(),ECHO_RADIUS);
        for (int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            var nearby=buckets.get(key(bx+dx,bz+dz));
            if (nearby != null) for(Column supplier:nearby) if(supplier.covers(anchor))return true;
        }
        return false;
    }

    private AethereumAllocation() {}
}
