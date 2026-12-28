package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.AethereumAllocation.*;
import com.goodcontent.poweredchunkloaders.AtmosphericBlock.*;
import com.hollingsworth.arsnouveau.common.block.tile.SourceJarTile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.common.world.ForgeChunkManager;
import net.minecraftforge.event.TickEvent;
import java.util.*;
import java.util.function.Predicate;

/** Positions persist, not power. Only live upstream stores can authorize the next second. */
final class Atmosphere extends SavedData {
    record Site(String dimension, BlockPos pos) {
        Site(ServerLevel level, BlockPos pos) { this(level.dimension().location().toString(), pos.immutable()); }
        Column column() { return new Column(pos.getX(), pos.getZ()); }
    }
    record Entry(UUID id, Kind kind, int radius, int priority, boolean disabled) {}
    private final Map<Site,Entry> sites = new LinkedHashMap<>();
    private final Map<Chunk,Site> tickets = new HashMap<>();
    private Map<UUID,State> states = Map.of();
    private long paid;
    private final Set<Site> deferredSignals = new HashSet<>();
    private Set<UUID> conflictingIds = Set.of();

    static Atmosphere get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(Atmosphere::load, Atmosphere::new, "powered_chunk_loaders_atmosphere");
    }

    private static Atmosphere load(CompoundTag root) {
        var data = new Atmosphere();
        for (Tag raw : root.getList("Sites", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag)raw;
            if (!t.hasUUID("Id")) continue;
            var site = new Site(t.getString("Dimension"), BlockPos.of(t.getLong("Pos")));
            for (Kind k : Kind.values()) if (k.name().equals(t.getString("Kind"))) {
                data.sites.put(site, new Entry(t.getUUID("Id"), k, Math.max(0, Math.min(3, t.getInt("Radius"))),
                        t.getInt("Priority"), t.getBoolean("Disabled")));
            }
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        var list = new ListTag();
        sites.forEach((site, entry) -> {
            var t = new CompoundTag();
            t.putString("Dimension", site.dimension); t.putLong("Pos", site.pos.asLong());
            t.putUUID("Id", entry.id); t.putString("Kind", entry.kind.name());
            t.putInt("Radius", entry.radius); t.putInt("Priority", entry.priority);
            t.putBoolean("Disabled", entry.disabled); list.add(t);
        });
        root.put("Sites", list);
        return root;
    }

    void register(ServerLevel level, Node node) {
        Site site = new Site(level, node.getBlockPos());
        var old = sites.get(site);
        if (old == null || !old.id.equals(node.id)) {
            if (sites.values().stream().anyMatch(e -> e.id.equals(node.id))) node.id = UUID.randomUUID();
            node.setChanged();
        }
        Boolean signal = node.kind == Kind.ANCHOR ? loadedSignal(level, site.pos) : Boolean.FALSE;
        if (signal == null) deferredSignals.add(site); else deferredSignals.remove(site);
        boolean off = signal != null ? signal : old != null && old.disabled;
        var entry = new Entry(node.id, node.kind, node.radius, node.priority, off);
        if (!entry.equals(sites.put(site, entry))) setDirty();
    }

    void remove(ServerLevel level, BlockPos pos) {
        var site = new Site(level, pos);
        if (sites.remove(site) != null) setDirty();
        deferredSignals.remove(site);
        tickets.entrySet().removeIf(t -> {
            if (!site.equals(t.getValue())) return false;
            force(level, site, t.getKey(), false);
            return true;
        });
    }

    String status(Node n) {
        String home = AnchorConfig.atmosphereDimension();
        if (!AnchorConfig.AETHEREUM.get()) return "Loading disabled";
        Site site = new Site((ServerLevel)n.getLevel(), n.getBlockPos());
        if (n.kind == Kind.ANCHOR) {
            if (conflictingIds.contains(n.id)) return "Conflicting saved identity";
            Boolean signal = loadedSignal((ServerLevel)n.getLevel(), site.pos);
            if (signal == null) return "Waiting for loaded redstone surroundings";
            if (signal) return "Redstone disabled";
            var state = states.get(n.id);
            return state == null ? "Connecting" : switch (state) {
                case DISCONNECTED -> "No supplier in Echo";
                case STANDBY -> "Standby • player present";
                case STARVED -> "Insufficient Source";
                case SUPPLIED -> "Supplied";
            };
        }
        if (!home.equals(site.dimension)) return "Requires " + home;
        if (n.kind == Kind.DIFFUSER) return "Adjacent Source jars • network: " + paid + " Source/s";
        return "Connected Echoes: " + sites.entrySet().stream().filter(e -> e.getValue().kind == Kind.ANCHOR
                && !home.equals(e.getKey().dimension) && site.column().covers(e.getKey().column())).count();
    }

    static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 20 != 0) return;
        var server = event.getServer();
        get(server.overworld()).allocate(server);
    }

    private static boolean force(ServerLevel level, Site owner, Chunk c, boolean add) {
        return ForgeChunkManager.forceChunk(level, ArcaneChunkLoadersMod.MOD_ID, owner.pos, c.x(), c.z(), add, true);
    }

    private static boolean present(ServerLevel level, Site site, Entry entry) {
        return level.getBlockEntity(site.pos) instanceof Node node && node.id.equals(entry.id) && node.kind == entry.kind;
    }

    // Vanilla strong power can look one further block past a neighboring conductor.
    private static Boolean loadedSignal(ServerLevel level, BlockPos pos) {
        for (int x : new int[]{pos.getX()-2, pos.getX()+2}) for (int z : new int[]{pos.getZ()-2, pos.getZ()+2})
            if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return null;
        return level.hasNeighborSignal(pos);
    }

    void neighborSignalChanged(ServerLevel level, Node node) {
        var site = new Site(level, node.getBlockPos());
        var entry = sites.get(site);
        if (entry != null && entry.id.equals(node.id) && entry.kind == Kind.ANCHOR && present(level, site, entry)) {
            refreshSignal(level, site, entry);
        }
    }

    private boolean refreshSignal(ServerLevel level, Site site, Entry entry) {
        Boolean signal = loadedSignal(level, site.pos);
        if (signal == null) { deferredSignals.add(site); return false; }
        deferredSignals.remove(site);
        if (signal != entry.disabled && sites.replace(site, entry,
                new Entry(entry.id, entry.kind, entry.radius, entry.priority, signal))) setDirty();
        return !signal;
    }

    private void allocate(MinecraftServer server) {
        var levels = new HashMap<String,ServerLevel>();
        server.getAllLevels().forEach(l -> levels.put(l.dimension().location().toString(), l));
        String home = AnchorConfig.atmosphereDimension();
        var anchors = new ArrayList<Anchor>();
        var suppliers = new ArrayList<Column>();
        var jars = new LinkedHashSet<SourceJarTile>();
        var owners = new HashMap<UUID,Site>();
        var identities = new HashSet<UUID>();
        var conflicts = new HashSet<UUID>();
        sites.values().forEach(entry -> { if (!identities.add(entry.id)) conflicts.add(entry.id); });
        conflictingIds = Set.copyOf(conflicts);
        if (AnchorConfig.AETHEREUM.get() && levels.containsKey(home)) {
            for (var site : List.copyOf(sites.keySet())) {
                var level = levels.get(site.dimension);
                var entry = sites.get(site);
                if (level == null || entry == null) continue;
                boolean loaded = level.hasChunkAt(site.pos);
                if (loaded && !present(level, site, entry)) { remove(level, site.pos); continue; }
                if (conflicts.contains(entry.id)) continue;
                if (entry.kind == Kind.ANCHOR) {
                    owners.put(entry.id, site);
                    boolean eligible = loaded ? refreshSignal(level, site, entry)
                            : !entry.disabled && !deferredSignals.contains(site);
                    if (eligible) anchors.add(new Anchor(entry.id, site.dimension, site.column(), entry.radius, entry.priority));
                } else if (home.equals(site.dimension)) {
                    if (entry.kind == Kind.SUPPLIER) suppliers.add(site.column());
                    else if (loaded && level.isPositionEntityTicking(site.pos)) {
                        for (Direction d : Direction.values()) {
                            var pos = site.pos.relative(d);
                            if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof SourceJarTile jar) jars.add(jar);
                        }
                    }
                }
            }
        }
        int distance = server.getPlayerList().getSimulationDistance();
        int cost = AnchorConfig.SOURCE_PER_CHUNK_SECOND.get();
        Predicate<Chunk> playerSimulated = AethereumAllocation.memoizedPlayerCoverage(c -> levels.get(c.dimension()).players().stream()
                .anyMatch(p -> !p.isSpectator() && !(p instanceof net.minecraftforge.common.util.FakePlayer)
                        && Math.abs((long)p.chunkPosition().x - c.x()) <= distance
                        && Math.abs((long)p.chunkPosition().z - c.z()) <= distance));
        var provisional = AethereumAllocation.plan(home, anchors, suppliers, budget(jars, cost), playerSimulated);
        var probes = new HashMap<Chunk,Site>();
        var validated = new ArrayList<Anchor>();
        paid = 0;
        for (Anchor anchor : AethereumAllocation.ordered(home, anchors)) {
            Site site = owners.get(anchor.id());
            ServerLevel level = levels.get(site.dimension);
            var center = new Chunk(site.dimension, site.pos.getX() >> 4, site.pos.getZ() >> 4);
            if (!level.hasChunkAt(site.pos) && provisional.states().get(anchor.id()) == State.SUPPLIED
                    && provisional.ticketOwners().containsKey(center) && !probes.containsKey(center)) {
                var payment = withdraw(jars, cost);
                if (payment != null) {
                    if (force(level, site, center, true)) {
                        probes.put(center, site);
                        paid += cost;
                    } else refund(payment);
                }
            }
            if (validateLoaded(level, site, anchor.id())) validated.add(anchor);
        }

        // A probe is a unique paid interval even if its owner was stale. Reassign the actual
        // surviving union, reusing paid centers that happen to support a healthy neighbor.
        var plan = AethereumAllocation.plan(home, validated, suppliers, budget(jars, cost), playerSimulated, probes.keySet());
        states = new HashMap<>(provisional.states());
        states.replaceAll((id,state) -> state == State.SUPPLIED ? State.STARVED : state);
        states.putAll(plan.states());
        var wanted = new HashMap<Chunk,Site>();
        plan.ticketOwners().forEach((chunk,id) -> wanted.put(chunk, owners.get(id)));
        int extraCost = plan.unpaidCount(probes.keySet()) * cost;
        var payment = withdraw(jars, extraCost);
        if (payment == null || !validated.stream().filter(a -> plan.states().get(a.id()) == State.SUPPLIED)
                .allMatch(a -> validateLoaded(levels.get(a.dimension()), owners.get(a.id()), a.id()))
                || !reconcile(levels, wanted, probes)) {
            if (payment != null) refund(payment);
            reconcile(levels, Map.of(), probes);
            states.replaceAll((id,state) -> state == State.SUPPLIED ? State.STARVED : state);
        } else paid += extraCost;
        AtmosphericPackets.echoes(server, home, owners, states);
    }

    private boolean validateLoaded(ServerLevel level, Site site, UUID expected) {
        var entry = sites.get(site);
        if (entry == null || !entry.id.equals(expected) || !level.hasChunkAt(site.pos)) return false;
        if (!present(level, site, entry)) {
            // Only a still-matching, positively invalid loaded center is stale.
            if (entry.equals(sites.get(site))) remove(level, site.pos);
            return false;
        }
        return refreshSignal(level, site, entry);
    }

    private boolean reconcile(Map<String,ServerLevel> levels, Map<Chunk,Site> wanted, Map<Chunk,Site> probes) {
        releaseUnwanted(levels, tickets, wanted);
        releaseUnwanted(levels, probes, wanted);
        boolean all = true;
        for (var entry : wanted.entrySet()) {
            var chunk = entry.getKey();
            var owner = entry.getValue();
            if (owner.equals(tickets.get(chunk))) continue;
            ServerLevel level = levels.get(owner.dimension);
            if (owner.equals(probes.get(chunk)) || force(level, owner, chunk, true)
                    || OwnedTickingTickets.actual(level, owner.pos).contains(net.minecraft.world.level.ChunkPos.asLong(chunk.x(), chunk.z()))) {
                tickets.put(chunk, owner);
            } else all = false;
        }
        return all;
    }

    private static void releaseUnwanted(Map<String,ServerLevel> levels, Map<Chunk,Site> leases, Map<Chunk,Site> wanted) {
        leases.entrySet().removeIf(entry -> {
            var owner = entry.getValue();
            if (owner.equals(wanted.get(entry.getKey()))) return false;
            if (levels.containsKey(owner.dimension)) force(levels.get(owner.dimension), owner, entry.getKey(), false);
            return true;
        });
    }

    private record Withdrawal(SourceJarTile jar, int amount) {}
    private static boolean live(SourceJarTile jar) {
        return !jar.isRemoved() && jar.getLevel() instanceof ServerLevel level && level.hasChunkAt(jar.getBlockPos())
                && level.getBlockEntity(jar.getBlockPos()) == jar;
    }

    private static int budget(Set<SourceJarTile> jars, int cost) {
        return (int)Math.min(Integer.MAX_VALUE, jars.stream().mapToLong(Atmosphere::spendable).sum()) / cost;
    }

    private static int spendable(SourceJarTile jar) {
        if (!live(jar)) return 0;
        int stored = jar.getSource();
        // The provider clamps on writes. Never let an out-of-range retained buffer be clipped by our debit.
        return stored > 0 && stored <= jar.getMaxSource() ? stored : 0;
    }

    private static List<Withdrawal> withdraw(Set<SourceJarTile> jars, int requested) {
        List<Withdrawal> paid = new ArrayList<>();
        int remaining = requested;
        for (var jar : jars) {
            if (remaining <= 0) break;
            int before = spendable(jar);
            if (before == 0) continue;
            jar.removeSource(Math.min(before, remaining));
            int taken = (int)Math.min(Integer.MAX_VALUE, Math.max(0L, (long)before - jar.getSource()));
            if (taken > 0) { paid.add(new Withdrawal(jar, taken)); remaining -= taken; }
        }
        if (remaining == 0) return paid;
        refund(paid);
        return null;
    }

    private static void refund(List<Withdrawal> withdrawals) {
        for (var entry : withdrawals) {
            var jar = entry.jar();
            int before = jar.getSource();
            if (live(jar)) jar.addSource(entry.amount());
            if (!live(jar) || jar.getSource() - before != entry.amount())
                ArcaneChunkLoadersMod.LOGGER.warn("Could not fully return {} Source to its original atmospheric supplier {}",
                        entry.amount(), jar.getBlockPos());
        }
    }
}
