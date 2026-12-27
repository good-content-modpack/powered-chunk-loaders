package com.goodcontent.poweredchunkloaders;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ForcedChunksSavedData;

/** Read actual Forge ticking ownership; the ticket-owner key's fields are not public. */
public final class OwnedTickingTickets {
    private OwnedTickingTickets() {}

    public static Set<Long> actual(ServerLevel level, BlockPos owner) {
        var forced = level.getDataStorage().get(ForcedChunksSavedData::load, ForcedChunksSavedData.FILE_ID);
        if (forced == null) return Set.of();
        Set<Long> owned = new HashSet<>();
        for (var raw : forced.save(new CompoundTag()).getList("ForgeForced", Tag.TAG_COMPOUND)) {
            var mod = (CompoundTag) raw;
            if (!ArcaneChunkLoadersMod.MOD_ID.equals(mod.getString("Mod"))) continue;
            for (var entry : mod.getList("ModForced", Tag.TAG_COMPOUND)) {
                var ticket = (CompoundTag) entry;
                for (var pos : ticket.getList("TickingBlocks", Tag.TAG_COMPOUND)) {
                    if (owner.equals(NbtUtils.readBlockPos((CompoundTag) pos))) {
                        owned.add(ticket.getLong("Chunk"));
                        break;
                    }
                }
            }
        }
        return owned;
    }
}
