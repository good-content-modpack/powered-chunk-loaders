package com.goodcontent.poweredchunkloaders.blockentity;

import com.goodcontent.poweredchunkloaders.AnchorConfig;
import com.goodcontent.poweredchunkloaders.AnchorMath;
import com.goodcontent.poweredchunkloaders.AnchorRegistries;
import com.goodcontent.poweredchunkloaders.AnchorVariant;
import com.goodcontent.poweredchunkloaders.block.ArcaneAnchorBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

public final class KineticAnchorBlockEntity extends KineticBlockEntity implements AnchorAccess {
    private final AnchorData anchor = new AnchorData();
    private final ChargeIndicatorSync indicator = new ChargeIndicatorSync();
    private boolean batchingCharge, dirtyInBatch;
    private int charge;
    private int lastCapacity;
    private long retainedCharge;

    public KineticAnchorBlockEntity(BlockPos pos, BlockState state) {
        super(AnchorRegistries.KINETIC_ANCHOR.get(), pos, state);
    }

    @Override public void tick() {
        super.tick();
        if (level instanceof ServerLevel server) {
            int before = charge, capacityBefore = lastCapacity;
            long retainedBefore = retainedCharge;
            batchingCharge = true;
            dirtyInBatch = false;
            try { anchor.tick(this); }
            finally {
                batchingCharge = false;
                if (!dirtyInBatch && (before != charge || capacityBefore != lastCapacity || retainedBefore != retainedCharge)) setChanged();
            }
            if (server.getBlockEntity(worldPosition) == this && indicator.due(server.getGameTime(), AnchorMath.chargeSegments(chargeFraction())))
                syncIndicator(server);
        } else if (level != null && getBlockState().getValue(ArcaneAnchorBlock.ACTIVE)
                && level.getGameTime() % 20 == 0 && level.random.nextInt(3) == 0) {
            level.addParticle(net.minecraft.core.particles.ParticleTypes.ENCHANT,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 0.8, worldPosition.getZ() + 0.5,
                    (level.random.nextDouble() - 0.5) * 0.08, 0.03, (level.random.nextDouble() - 0.5) * 0.08);
        }
    }

    public void placedBy(Player player) { anchor.placedBy(player.getUUID(), player.getGameProfile().getName(), false); setChanged(); }
    public void removed() { if (level instanceof ServerLevel) anchor.onRemoved(this); }

    public InteractionResult interact(Player player, InteractionHand hand) {
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (level == null || level.isClientSide) return InteractionResult.SUCCESS;
        player.displayClientMessage(Component.literal("Kinetic Chunk Anchor: " + chargeText() +
                    (!AnchorConfig.LOADING.get(variant()).get() ? " (loading disabled)" : level.hasNeighborSignal(worldPosition) ? " (redstone disabled)" : anchor.ticketsActive() ? " (active)" : " (starved)")), true);
        return InteractionResult.CONSUME;
    }

    @Override public ServerLevel serverLevel() { return (ServerLevel) level; }
    @Override public BlockPos anchorPos() { return worldPosition; }
    @Override public AnchorVariant variant() { return AnchorVariant.KINETIC; }
    @Override public UUID anchorId() { return anchor.id(); }
    @Override public void passiveCharge() {
        int capacity = reconcileCapacity();
        if (!isOverStressed() && Math.abs(getSpeed()) >= AnchorConfig.KINETIC_MIN_RPM.get()) {
            int next = AnchorMath.chargeWithCapacity(charge, AnchorConfig.KINETIC_CHARGE_RATE.get(), capacity);
            if (next != charge) { charge = next; markChargeChanged(); }
        }
    }
    private int reconcileCapacity() {
        int capacity = AnchorConfig.KINETIC_CAPACITY.get();
        if (lastCapacity != capacity || charge > capacity) {
            var adjusted = AnchorMath.reconcileKineticCapacity(charge, retainedCharge, lastCapacity, capacity);
            charge = adjusted.active();
            retainedCharge = adjusted.retained();
            lastCapacity = adjusted.lastCapacity();
            markChargeChanged();
        }
        return capacity;
    }
    @Override public boolean consumePower(long gameTime) {
        reconcileCapacity();
        if (charge <= 0) return false;
        charge--;
        markChargeChanged();
        return true;
    }
    @Override public double chargeFraction() { return AnchorMath.chargeFraction(charge, AnchorConfig.KINETIC_CAPACITY.get()); }
    @Override public String chargeText() { return charge + " / " + AnchorConfig.KINETIC_CAPACITY.get() + " service ticks"
            + (retainedCharge > 0 ? " (" + retainedCharge + " retained above cap)" : ""); }
    @Override public void setVisualActive(boolean active) {
        if (level != null && getBlockState().getValue(ArcaneAnchorBlock.ACTIVE) != active)
            level.setBlock(worldPosition, getBlockState().setValue(ArcaneAnchorBlock.ACTIVE, active), 3);
    }
    private void markChargeChanged() { if (!batchingCharge) setChanged(); }

    @Override public void markAnchorChanged() {
        if (!batchingCharge || !dirtyInBatch) setChanged();
        if (batchingCharge) dirtyInBatch = true;
        if (level instanceof ServerLevel server) syncIndicator(server);
    }

    private void syncIndicator(ServerLevel server) {
        indicator.sent(server.getGameTime(), AnchorMath.chargeSegments(chargeFraction()));
        sendData();
    }
    @Override public float calculateStressApplied() { return AnchorConfig.KINETIC_STRESS_IMPACT.get().floatValue(); }

    @Override protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        anchor.save(tag);
        tag.putInt("charge", charge);
        tag.putInt("chargeLastCapacity", lastCapacity);
        tag.putLong("chargeRetainedAboveCap", retainedCharge);
    }
    @Override protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        anchor.load(tag);
        charge = Math.max(0, tag.getInt("charge"));
        lastCapacity = Math.max(0, tag.getInt("chargeLastCapacity"));
        retainedCharge = Math.max(0L, tag.getLong("chargeRetainedAboveCap"));
    }
}
