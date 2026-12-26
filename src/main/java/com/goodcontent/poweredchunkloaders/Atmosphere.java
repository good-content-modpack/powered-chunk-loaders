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
    private int paid;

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
        boolean off = node.kind == Kind.ANCHOR && level.hasNeighborSignal(site.pos);
        var entry = new Entry(node.id, node.kind, node.radius, node.priority, off);
        if (!entry.equals(sites.put(site, entry))) setDirty();
    }

    void remove(ServerLevel level, BlockPos pos) {
        var site = new Site(level, pos);
        if (sites.remove(site) != null) setDirty();
        tickets.entrySet().removeIf(t -> {
            if (!site.equals(t.getValue())) return false;
            force(level, site, t.getKey(), false);
            return true;
        });
    }

    String status(Node n) {
        String home = AnchorConfig.ATMOSPHERE.get();
        if (!AnchorConfig.AETHEREUM.get()) return "Loading disabled";
        Site site = new Site((ServerLevel)n.getLevel(), n.getBlockPos());
        if (n.kind == Kind.ANCHOR) {
            if (n.getLevel().hasNeighborSignal(site.pos)) return "Redstone disabled";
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

    private void allocate(MinecraftServer server) {
        var levels = new HashMap<String,ServerLevel>();
        server.getAllLevels().forEach(l -> levels.put(l.dimension().location().toString(), l));
        String home = AnchorConfig.ATMOSPHERE.get();
        var anchors = new ArrayList<Anchor>();
        var suppliers = new ArrayList<Column>();
        var jars = new LinkedHashSet<SourceJarTile>();
        var owners = new HashMap<UUID,Site>();
        if (AnchorConfig.AETHEREUM.get() && levels.containsKey(home)) {
            for (var site : List.copyOf(sites.keySet())) {
                var level = levels.get(site.dimension);
                var entry = sites.get(site);
                if (level == null || entry == null) continue;
                boolean loaded = level.hasChunkAt(site.pos);
                if (loaded) {
                    if (!present(level, site, entry)) { remove(level, site.pos); continue; }
                    if (entry.kind == Kind.ANCHOR && entry.disabled != level.hasNeighborSignal(site.pos)) {
                        register(level, (Node)level.getBlockEntity(site.pos));
                        entry = sites.get(site);
                    }
                }
                if (entry.kind == Kind.ANCHOR) {
                    owners.put(entry.id, site);
                    if (!entry.disabled) anchors.add(new Anchor(entry.id, site.dimension, site.column(), entry.radius, entry.priority));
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
        int capacity = (int)Math.min(Integer.MAX_VALUE, jars.stream().mapToLong(SourceJarTile::getSource).sum()) / cost;
        var plan = AethereumAllocation.plan(home, anchors, suppliers, capacity, c -> levels.get(c.dimension()).players().stream()
                .anyMatch(p -> !p.isSpectator() && !(p instanceof net.minecraftforge.common.util.FakePlayer)
                        && Math.abs(p.chunkPosition().x - c.x()) <= distance && Math.abs(p.chunkPosition().z - c.z()) <= distance));
        paid = plan.ticketOwners().size() * cost;
        int remaining = paid;
        for (var jar : jars) {
            if (remaining == 0) break;
            int before = jar.getSource();
            jar.removeSource(Math.min(before, remaining));
            remaining -= before - jar.getSource();
        }
        var wanted = new HashMap<Chunk,Site>();
        states = new HashMap<>(plan.states());
        if (remaining == 0) {
            // Recover the center against payment first. Never load any surrounding chunk for a stale receiver.
            for (Anchor a : anchors) if (states.get(a.id()) == State.SUPPLIED) {
                var site = owners.get(a.id());
                var level = levels.get(site.dimension);
                var center = new Chunk(site.dimension, site.pos.getX() >> 4, site.pos.getZ() >> 4);
                if (!level.hasChunkAt(site.pos) && plan.ticketOwners().containsKey(center)) {
                    if (force(level, site, center, true)) tickets.put(center, site);
                }
                var entry = sites.get(site);
                if (entry == null || !entry.id.equals(a.id()) || !level.hasChunkAt(site.pos)
                        || !present(level, site, entry) || level.hasNeighborSignal(site.pos)) states.remove(a.id());
            }
            plan.ticketOwners().forEach((c, id) -> { if (states.get(id) == State.SUPPLIED) wanted.put(c, owners.get(id)); });
        } else {
            paid -= remaining;
            states.replaceAll((id,state) -> state == State.SUPPLIED ? State.STARVED : state);
        }
        tickets.entrySet().removeIf(t -> {
            var owner = t.getValue();
            if (owner.equals(wanted.get(t.getKey()))) return false;
            if (levels.containsKey(owner.dimension)) force(levels.get(owner.dimension), owner, t.getKey(), false);
            return true;
        });
        wanted.forEach((c, site) -> {
            if (!tickets.containsKey(c) && force(levels.get(site.dimension), site, c, true)) tickets.put(c, site);
        });
        AtmosphericPackets.echoes(server, home, owners, states);
    }
}
