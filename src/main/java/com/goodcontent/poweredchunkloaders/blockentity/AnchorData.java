package com.goodcontent.poweredchunkloaders.blockentity;

import com.goodcontent.poweredchunkloaders.ArcaneChunkLoadersMod;
import com.goodcontent.poweredchunkloaders.diagnostics.PlaytestDiagnostics;
import com.goodcontent.poweredchunkloaders.diagnostics.PlaytestLog;
import com.goodcontent.poweredchunkloaders.AnchorMath;
import com.goodcontent.poweredchunkloaders.OwnedTickingTickets;
import com.goodcontent.poweredchunkloaders.data.AnchorSavedData;
import com.goodcontent.poweredchunkloaders.api.event.ArcaneAnchorProgressEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.common.world.ForgeChunkManager;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class AnchorData {
    private UUID id = UUID.randomUUID();
    private UUID placerId;
    private String placerName = "unknown";
    private boolean registered;
    private boolean ticketsActive;
    private boolean ticketsReconciled;
    private boolean placementPending;
    private boolean freshPlacement;
    private boolean lastVisualActive;
    private boolean visualInitialized;
    private boolean remoteTicketVerified;
    private int syncCountdown;
    private String lastObservedState;

    public void placedBy(UUID playerId, String playerName, boolean publishPlacement) {
        placerId = playerId;
        placerName = playerName;
        placementPending = publishPlacement;
        freshPlacement = publishPlacement;
        registered = false;
        ticketsReconciled = false;
    }

    public UUID id() { return id; }
    public UUID placerId() { return placerId; }
    public String placerName() { return placerName; }
    public boolean ticketsActive() { return ticketsActive; }

    public void tick(AnchorAccess owner) {
        ServerLevel level = owner.serverLevel();
        // A queued ticker from a rolled-back placement must not register or claim tickets.
        if (level.getBlockEntity(owner.anchorPos()) != owner || AnchorSavedData.get(level).isReadOnly()) return;
        ensureRegistered(owner);
        if (placementPending) {
            placementPending = false;
            freshPlacement = false;
            owner.markAnchorChanged();
            var player = placerId == null ? null : level.getServer().getPlayerList().getPlayer(placerId);
            if (player != null) postProgress(player, ArcaneAnchorProgressEvent.Stage.PLACED);
            if (level.getBlockEntity(owner.anchorPos()) != owner) return;
        }
        owner.passiveCharge();
        boolean redstoneDisabled = level.hasNeighborSignal(owner.anchorPos());
        boolean enabled = com.goodcontent.poweredchunkloaders.AnchorConfig.LOADING.get(owner.variant()).get();
        boolean validCost = com.goodcontent.poweredchunkloaders.AnchorConfig.hasValidCost(owner.variant());
        boolean powered = enabled && validCost && !redstoneDisabled && owner.consumePower(level.getGameTime());
        boolean previousTickets = ticketsActive;
        if (!ticketsReconciled || powered != ticketsActive) {
            ticketsReconciled = reconcileTickets(level, owner.anchorPos(), powered);
            ticketsActive = powered && ticketsReconciled;
        }
        boolean active = powered && ticketsActive;
        boolean ticketsChanged = previousTickets != ticketsActive;
        if (active && !remoteTicketVerified && placerId != null) {
            var player = level.getServer().getPlayerList().getPlayer(placerId);
            if (realPlayer(player) && !hasNearbyPlayer(level, owner.anchorPos())
                    && OwnedTickingTickets.actual(level, owner.anchorPos()).equals(expectedTickets(owner.anchorPos()))) {
                remoteTicketVerified = true;
                owner.markAnchorChanged();
                postProgress(player, ArcaneAnchorProgressEvent.Stage.REMOTE_TICKET_VERIFIED);
                if (level.getBlockEntity(owner.anchorPos()) != owner) return;
            }
        }
        boolean visualChanged = !visualInitialized || active != lastVisualActive;
        if (visualChanged) {
            owner.setVisualActive(active);
            lastVisualActive = active;
            visualInitialized = true;
        }
        if (visualChanged || ticketsChanged) owner.markAnchorChanged();

        if (--syncCountdown <= 0 || visualChanged || ticketsChanged) {
            syncCountdown = 20;
            updateSaved(owner, !enabled ? "loading_disabled" : !validCost ? "invalid_capacity" : redstoneDisabled ? "redstone_disabled"
                    : active ? "active" : powered ? "ticket_unavailable" : "starved");
        }
    }

    public void onRemoved(AnchorAccess owner) {
        ServerLevel level = owner.serverLevel();
        var record = AnchorSavedData.get(level).removeOwned(id, level.dimension().location().toString(), owner.anchorPos(), owner.variant());
        if (record == null) return;
        reconcileTickets(level, owner.anchorPos(), false);
        ticketsActive = false;
        if (PlaytestDiagnostics.LOG.enabled("anchor")) PlaytestDiagnostics.LOG.event("anchor", "anchor.removed", "server", "applied", "registry_removed",
            () -> PlaytestLog.fields("anchor", id, "ticket_release", "requested_if_active"));
    }

    private void ensureRegistered(AnchorAccess owner) {
        if (registered) return;
        UUID requested = id;
        id = AnchorSavedData.get(owner.serverLevel()).register(owner.serverLevel(), id, owner.anchorPos(), owner.variant(), placerId, placerName);
        registered = true;
        if (!requested.equals(id)) {
            ticketsActive = false;
            ticketsReconciled = false;
            if (!freshPlacement) placementPending = false;
            remoteTicketVerified = false;
            owner.markAnchorChanged();
        }
        if (PlaytestDiagnostics.LOG.enabled("anchor")) PlaytestDiagnostics.LOG.event("anchor", "anchor.registered", "server", "applied",
            requested.equals(id) ? "identity_retained" : "identity_collision_reassigned", () -> PlaytestLog.fields("anchor", id, "variant", owner.variant()));
    }

    private void updateSaved(AnchorAccess owner, String state) {
        AnchorSavedData.get(owner.serverLevel()).update(owner.serverLevel(), id, owner.anchorPos(), owner.variant(), placerId, placerName,
                state, owner.chargeFraction(), owner.chargeText(), ticketsActive);
        var log = PlaytestDiagnostics.LOG;
        if (log.enabled("anchor") && !state.equals(lastObservedState)) {
            String before = lastObservedState == null ? "UNKNOWN" : lastObservedState;
            lastObservedState = state;
            ServerLevel level = owner.serverLevel();
            log.debug("anchor", "anchor.state", PlaytestLog.Context.server(level.dimension().location().toString(), level.getGameTime()),
                "observed", state, () -> PlaytestLog.fields("anchor", id, "before", before, "after", state,
                    "tickets_requested_active", ticketsActive, "variant", owner.variant()));
        }
    }

    private static Set<Long> expectedTickets(BlockPos owner) {
        var center = new ChunkPos(owner);
        var expected = new HashSet<Long>();
        for (var offset : AnchorMath.centered3x3()) expected.add(ChunkPos.asLong(center.x + offset.x(), center.z + offset.z()));
        return expected;
    }

    private static boolean reconcileTickets(ServerLevel level, BlockPos owner, boolean add) {
        Set<Long> wanted = add ? expectedTickets(owner) : Set.of();
        Set<Long> actual = OwnedTickingTickets.actual(level, owner);
        int accepted = 0;
        for (long current : actual) if (!wanted.contains(current)) {
            var chunk = new ChunkPos(current);
            if (ForgeChunkManager.forceChunk(level, ArcaneChunkLoadersMod.MOD_ID, owner, chunk.x, chunk.z, false, true)) accepted++;
        }
        for (long missing : wanted) if (!actual.contains(missing)) {
            var chunk = new ChunkPos(missing);
            if (ForgeChunkManager.forceChunk(level, ArcaneChunkLoadersMod.MOD_ID, owner, chunk.x, chunk.z, true, true)) accepted++;
        }
        if (PlaytestDiagnostics.LOG.enabled("tickets")) {
            final int returnedTrue = accepted;
            PlaytestDiagnostics.LOG.debug("tickets", "anchor.tickets", PlaytestLog.Context.server(level.dimension().location().toString(), level.getGameTime()),
                "requested", add ? "acquire" : "release", () -> PlaytestLog.fields("owner_pos_long", owner.asLong()) + com.goodcontent.poweredchunkloaders.diagnostics.FeatureObservation.fields(returnedTrue));
        }
        return OwnedTickingTickets.actual(level, owner).equals(wanted);
    }

    private static boolean realPlayer(net.minecraft.server.level.ServerPlayer player) {
        return player != null && player.isAlive() && !player.isSpectator() && !(player instanceof net.minecraftforge.common.util.FakePlayer);
    }

    private static boolean hasNearbyPlayer(ServerLevel level, BlockPos owner) {
        var center = new ChunkPos(owner);
        int range = level.getServer().getPlayerList().getSimulationDistance() + 1;
        return level.players().stream().filter(AnchorData::realPlayer).anyMatch(player ->
                Math.abs((long)player.chunkPosition().x - center.x) <= range && Math.abs((long)player.chunkPosition().z - center.z) <= range);
    }

    private void postProgress(net.minecraft.server.level.ServerPlayer player, ArcaneAnchorProgressEvent.Stage stage) {
        try {
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new ArcaneAnchorProgressEvent(player, id, stage));
        } catch (RuntimeException error) {
            ArcaneChunkLoadersMod.LOGGER.warn("Progress listener failed for committed anchor {} stage {}", id, stage, error);
        }
    }

    public void save(CompoundTag tag) {
        tag.putUUID("anchorId", id);
        if (placerId != null) tag.putUUID("placerId", placerId);
        tag.putString("placerName", placerName);
        tag.putBoolean("ticketsActive", ticketsActive);
        tag.putBoolean("remoteTicketVerified", remoteTicketVerified);
        tag.putBoolean("anchorPlacementPending", placementPending);
    }

    public void load(CompoundTag tag) {
        if (tag.hasUUID("anchorId")) id = tag.getUUID("anchorId");
        placerId = tag.hasUUID("placerId") ? tag.getUUID("placerId") : null;
        placerName = tag.contains("placerName") ? tag.getString("placerName") : "unknown";
        ticketsActive = tag.getBoolean("ticketsActive");
        remoteTicketVerified = tag.getBoolean("remoteTicketVerified");
        placementPending = tag.getBoolean("anchorPlacementPending");
        freshPlacement = false;
        ticketsReconciled = false;
        visualInitialized = false;
        registered = false;
    }
}
