package com.goodcontent.poweredchunkloaders;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** One allocation interval. No energy is stored here and planning never loads a chunk. */
public final class AethereumAllocation {
    public static final int ECHO_RADIUS = 128;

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
    }

    /**
     * Pass enabled anchors (including unloaded ones), registered supplier columns in the atmospheric
     * dimension, and the combined provider capacity in whole chunk intervals. Player simulation must
     * exclude forced tickets, or a loader would appear to satisfy its own demand on the next pass.
     */
    public static Plan plan(String atmosphere, Collection<Anchor> enabled, Collection<Column> suppliers,
                            int capacity, Predicate<Chunk> simulatedByPlayer) {
        if (capacity < 0) throw new IllegalArgumentException("Negative network capacity");
        var ordered = new ArrayList<>(enabled);
        ordered.sort(Comparator.comparing((Anchor a) -> !atmosphere.equals(a.dimension))
                .thenComparing(Comparator.comparingInt(Anchor::priority).reversed())
                .thenComparing(Anchor::id));
        Map<UUID, State> states = new HashMap<>();
        Map<Chunk, UUID> tickets = new HashMap<>();
        var extra = new ArrayList<Chunk>(49);
        for (Anchor anchor : ordered) {
            if (!atmosphere.equals(anchor.dimension) && suppliers.stream().noneMatch(s -> s.covers(anchor.position))) {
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
            if (extra.size() > capacity - tickets.size()) {
                states.put(anchor.id, State.STARVED);
            } else {
                for (Chunk chunk : extra) tickets.put(chunk, anchor.id);
                states.put(anchor.id, needsService ? State.SUPPLIED : State.STANDBY);
            }
        }
        return new Plan(states, tickets);
    }

    private AethereumAllocation() {}
}
