package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.data.AnchorSavedData;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AnchorSaveRecoveryTest {
    @TempDir Path directory;

    @Test void futureSchemaIsNotReplacedByDimensionStorageFallback() throws Exception {
        SharedConstants.tryDetectVersion();
        var id = UUID.randomUUID();
        var original = registry(entry(id, BlockPos.ZERO));
        original.putInt("schema", 999);
        var savedFile = new CompoundTag();
        savedFile.put("data", original);
        savedFile.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        var file = directory.resolve("powered_chunk_loaders_anchors.dat").toFile();
        NbtIo.writeCompressed(savedFile, file);
        var storage = new DimensionDataStorage(directory.toFile(), DataFixers.getDataFixer());
        var synthesized = new AtomicBoolean();
        var restored = storage.computeIfAbsent(AnchorSavedData::load, () -> {
            synthesized.set(true);
            return new AnchorSavedData();
        }, "powered_chunk_loaders_anchors");
        assertFalse(synthesized.get());
        assertTrue(restored.isReadOnly());
        assertNull(restored.removeOwned(id, "minecraft:overworld", BlockPos.ZERO, AnchorVariant.FLUX));
        assertFalse(restored.isDirty());
        restored.setDirty(); // Even an explicit storage flush must preserve all original recovery data.
        storage.save();
        assertEquals(original, NbtIo.readCompressed(file).getCompound("data"));
    }

    @Test void invalidMixedRowsAndWrongContainerPreserveTheRegistryInsteadOfDroppingEntries() {
        var good = entry(UUID.randomUUID(), BlockPos.ZERO);
        var invalid = entry(UUID.randomUUID(), new BlockPos(4, 65, 9));
        invalid.putString("variant", "UNKNOWN_FUTURE_VARIANT");
        var wrongPosition = good.copy();
        wrongPosition.putString("pos", "0");
        var absentPosition = good.copy();
        absentPosition.remove("pos");
        var wrongContainer = registry(good);
        wrongContainer.put("anchors", new CompoundTag());
        for (var raw : List.of(registry(good, invalid), registry(wrongPosition), registry(absentPosition), wrongContainer)) {
            var data = AnchorSavedData.load(raw);
            assertTrue(data.isReadOnly());
            assertEquals(raw, data.save(new CompoundTag()));
        }
        var valid = AnchorSavedData.load(registry(good));
        assertFalse(valid.isReadOnly());
        assertEquals(BlockPos.ZERO, valid.byId(good.getUUID("id")).pos());
    }

    @Test void restoreCandidatesRequireSameDimensionEnabledVariantAndSavedIntent() {
        var pos = new BlockPos(8, 65, 17);
        var approved = entry(UUID.randomUUID(), pos);
        var disabled = entry(UUID.randomUUID(), pos.east());
        disabled.putString("variant", "SOURCE");
        var otherDim = entry(UUID.randomUUID(), pos.west());
        otherDim.putString("dimension", "minecraft:the_nether");
        var noTicket = entry(UUID.randomUUID(), pos.north());
        noTicket.putBoolean("restorable", false);
        var reads = new java.util.EnumMap<AnchorVariant, Integer>(AnchorVariant.class);
        var data = AnchorSavedData.load(registry(approved, disabled, otherDim, noTicket));
        assertEquals(java.util.Set.of(pos), data.restorablePositions("minecraft:overworld", v -> {
            reads.merge(v, 1, Integer::sum);
            return v == AnchorVariant.FLUX;
        }));
        assertEquals(AnchorVariant.values().length, reads.size());
        assertTrue(reads.values().stream().allMatch(n -> n == 1));
    }

    @Test void copiedIdentityAtAnotherSiteCannotRemoveTheOriginal() {
        var id = UUID.randomUUID();
        var pos = new BlockPos(8, 65, 17);
        var data = AnchorSavedData.load(registry(entry(id, pos)));
        assertNull(data.removeOwned(id, "minecraft:the_nether", pos, AnchorVariant.FLUX));
        assertNull(data.removeOwned(id, "minecraft:overworld", pos.east(), AnchorVariant.FLUX));
        assertNull(data.removeOwned(id, "minecraft:overworld", pos, AnchorVariant.SPIRIT));
        assertEquals(pos, data.byId(id).pos());
        assertFalse(data.isDirty());
        assertNotNull(data.removeOwned(id, "minecraft:overworld", pos, AnchorVariant.FLUX));
        assertNull(data.byId(id));
        assertTrue(data.isDirty());
    }

    private static CompoundTag registry(CompoundTag... records) {
        var tag = new CompoundTag();
        tag.putInt("schema", 1);
        var list = new ListTag();
        for (var record : records) list.add(record);
        tag.put("anchors", list);
        return tag;
    }

    private static CompoundTag entry(UUID id, BlockPos pos) {
        var tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("dimension", "minecraft:overworld");
        tag.putLong("pos", pos.asLong());
        tag.putString("variant", "FLUX");
        tag.putBoolean("restorable", true);
        return tag;
    }
}
