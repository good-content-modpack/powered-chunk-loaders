package com.goodcontent.poweredchunkloaders.data;

import com.goodcontent.poweredchunkloaders.AnchorVariant;
import com.goodcontent.poweredchunkloaders.ArcaneChunkLoadersMod;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AnchorSavedData extends SavedData {
    private static final String KEY = "powered_chunk_loaders_anchors";
    private static final int SCHEMA_VERSION = 1;
    private final Map<UUID, Record> records = new LinkedHashMap<>();
    private CompoundTag unreadable;

    public boolean isReadOnly() { return unreadable != null; }

    private static AnchorSavedData preserve(CompoundTag raw, String reason) {
        ArcaneChunkLoadersMod.LOGGER.error("Anchor registry is read-only; retaining original records and tickets: {}", reason);
        var data = new AnchorSavedData();
        data.unreadable = raw.copy();
        return data;
    }

    public static AnchorSavedData get(ServerLevel level) {
        MinecraftServer server = level.getServer();
        return server.overworld().getDataStorage().computeIfAbsent(AnchorSavedData::load, AnchorSavedData::new, KEY);
    }

    public UUID register(ServerLevel level, UUID requested, BlockPos pos, AnchorVariant variant, UUID placerId, String placerName) {
        if (isReadOnly()) return requested;
        String dimension = level.dimension().location().toString();
        Record collision = records.get(requested);
        UUID id = requested;
        if (collision != null && (!collision.dimension.equals(dimension) || !collision.pos.equals(pos))) {
            do { id = UUID.randomUUID(); } while (records.containsKey(id));
        }
        records.put(id, new Record(id, dimension, pos.immutable(), variant, placerId, placerName, "starved", 0.0, "empty", false));
        setDirty();
        return id;
    }

    public void update(ServerLevel level, UUID id, BlockPos pos, AnchorVariant variant, UUID placerId, String placerName,
                       String state, double chargeFraction, String chargeText, boolean restorable) {
        if (isReadOnly()) return;
        var updated = new Record(id, level.dimension().location().toString(), pos.immutable(), variant, placerId, placerName,
                state, chargeFraction, chargeText, restorable);
        if (!updated.equals(records.put(id, updated))) setDirty();
    }

    public Record removeOwned(UUID id, String dimension, BlockPos pos, AnchorVariant variant) {
        if (isReadOnly()) return null;
        Record record = records.get(id);
        if (record == null || !record.dimension.equals(dimension) || !record.pos.equals(pos) || record.variant != variant) {
            return null;
        }
        records.remove(id);
        setDirty();
        return record;
    }

    public java.util.Set<BlockPos> restorablePositions(String dimension, java.util.function.Predicate<AnchorVariant> enabled) {
        var variants = java.util.EnumSet.noneOf(AnchorVariant.class);
        for (var variant : AnchorVariant.values()) if (enabled.test(variant)) variants.add(variant);
        var positions = new java.util.HashSet<BlockPos>();
        for (var record : records.values()) {
            if (record.restorable && record.dimension.equals(dimension) && variants.contains(record.variant)) positions.add(record.pos);
        }
        return positions;
    }

    public boolean hasRestorableAnchor(ServerLevel level, BlockPos pos) {
        return restorablePositions(level.dimension().location().toString(),
                variant -> com.goodcontent.poweredchunkloaders.AnchorConfig.LOADING.get(variant).get()).contains(pos);
    }

    public boolean hasRestorableAnchor(BlockPos pos) {
        return records.values().stream().anyMatch(record -> record.restorable && record.pos.equals(pos));
    }

    public Record byId(UUID id) { return records.get(id); }

    public List<Record> sortedRecords() {
        List<Record> result = new ArrayList<>(records.values());
        result.sort(Comparator.comparing(Record::dimension)
                .thenComparingInt(record -> record.pos.getX())
                .thenComparingInt(record -> record.pos.getZ())
                .thenComparingInt(record -> record.pos.getY()));
        return result;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (unreadable != null) return unreadable.copy();
        tag.putInt("schema", SCHEMA_VERSION);
        ListTag list = new ListTag();
        records.values().forEach(record -> list.add(record.save()));
        tag.put("anchors", list);
        return tag;
    }

    public static AnchorSavedData load(CompoundTag tag) {
        int schema = tag.contains("schema", Tag.TAG_INT) ? tag.getInt("schema") : 0;
        if (schema != SCHEMA_VERSION) return preserve(tag, "unsupported schema " + schema);
        if (!(tag.get("anchors") instanceof ListTag list)
                || (!list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND)) {
            return preserve(tag, "expected a list of anchor compounds");
        }
        AnchorSavedData data = new AnchorSavedData();
        for (int index = 0; index < list.size(); index++) {
            Record record = Record.load(list.getCompound(index));
            if (record == null) return preserve(tag, "invalid anchor at index " + index);
            if (data.records.putIfAbsent(record.id, record) != null) {
                return preserve(tag, "duplicate anchor UUID " + record.id);
            }
        }
        return data;
    }

    public record Record(UUID id, String dimension, BlockPos pos, AnchorVariant variant, UUID placerId, String placerName,
                         String state, double chargeFraction, String chargeText, boolean restorable) {
        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putString("dimension", dimension);
            tag.putLong("pos", pos.asLong());
            tag.putString("variant", variant.name());
            if (placerId != null) tag.putUUID("placerId", placerId);
            tag.putString("placerName", placerName == null ? "unknown" : placerName);
            tag.putString("state", state);
            tag.putDouble("chargeFraction", chargeFraction);
            tag.putString("chargeText", chargeText);
            tag.putBoolean("restorable", restorable);
            return tag;
        }

        static Record load(CompoundTag tag) {
            if (!tag.hasUUID("id") || !tag.contains("dimension", Tag.TAG_STRING)
                    || !tag.contains("pos", Tag.TAG_LONG) || !tag.contains("variant", Tag.TAG_STRING)) return null;
            try {
                ResourceLocation dimension = new ResourceLocation(tag.getString("dimension"));
                if (dimension.getPath().isEmpty()) return null;
                return new Record(tag.getUUID("id"), dimension.toString(),
                        BlockPos.of(tag.getLong("pos")), AnchorVariant.valueOf(tag.getString("variant")),
                        tag.hasUUID("placerId") ? tag.getUUID("placerId") : null, tag.getString("placerName"),
                        tag.getString("state"), tag.getDouble("chargeFraction"), tag.getString("chargeText"), tag.getBoolean("restorable"));
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }
}
