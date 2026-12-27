package com.goodcontent.poweredchunkloaders;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import java.util.UUID;

public final class AtmosphericBlock extends BaseEntityBlock {
    enum Kind { ANCHOR, DIFFUSER, SUPPLIER }
    final Kind kind;

    AtmosphericBlock(Kind kind) {
        super(Properties.of().strength(4, 9).sound(SoundType.AMETHYST).pushReaction(PushReaction.BLOCK).lightLevel(s -> 5));
        this.kind = kind;
    }

    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Node(pos, state); }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!next.is(this) && level instanceof ServerLevel server) Atmosphere.get(server).remove(server, pos);
        super.onRemove(state, level, pos, next, moving);
    }

    @Override public void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor, BlockPos from, boolean moving) {
        super.neighborChanged(state, level, pos, neighbor, from, moving);
        if (kind == Kind.ANCHOR && level instanceof ServerLevel server && server.hasChunkAt(pos)
                && server.getBlockEntity(pos) instanceof Node node) Atmosphere.get(server).neighborSignalChanged(server, node);
    }

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (player instanceof ServerPlayer user && level.getBlockEntity(pos) instanceof Node node) {
            String status = Atmosphere.get(user.serverLevel()).status(node);
            if (kind == Kind.ANCHOR) AtmosphericPackets.open(user, node, status);
            else user.displayClientMessage(Component.literal(status), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    public static final class Node extends BlockEntity {
        UUID id = UUID.randomUUID();
        int radius = 1, priority;
        final Kind kind;
        Node(BlockPos pos, BlockState state) {
            super(AnchorRegistries.NODE.get(), pos, state);
            kind = ((AtmosphericBlock)state.getBlock()).kind;
        }
        public UUID id() { return id; }
        @Override public void onLoad() {
            super.onLoad();
            if (level instanceof ServerLevel server) Atmosphere.get(server).register(server, this);
        }
        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putUUID("Node", id);
            tag.putInt("Radius", radius);
            tag.putInt("Priority", priority);
        }
        @Override public void load(CompoundTag tag) {
            super.load(tag);
            if (tag.hasUUID("Node")) id = tag.getUUID("Node");
            radius = Math.max(0, Math.min(3, tag.getInt("Radius")));
            priority = tag.getInt("Priority");
            if (level instanceof ServerLevel server && server.getServer().isSameThread()
                    && server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4) != null
                    && server.getBlockEntity(worldPosition) == this) Atmosphere.get(server).register(server, this);
        }
    }
}
