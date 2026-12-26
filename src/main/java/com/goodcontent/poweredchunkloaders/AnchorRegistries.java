package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.block.ArcaneAnchorBlock;
import com.goodcontent.poweredchunkloaders.block.KineticAnchorBlock;
import com.goodcontent.poweredchunkloaders.blockentity.ArcaneAnchorBlockEntity;
import com.goodcontent.poweredchunkloaders.blockentity.KineticAnchorBlockEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.EnumMap;
import java.util.Map;

public final class AnchorRegistries {
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ArcaneChunkLoadersMod.MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ArcaneChunkLoadersMod.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, ArcaneChunkLoadersMod.MOD_ID);
    public static final Map<AnchorVariant, RegistryObject<Block>> ANCHORS = new EnumMap<>(AnchorVariant.class);

    static {
        for (AnchorVariant variant : AnchorVariant.values()) {
            RegistryObject<Block> block = BLOCKS.register(variant.id(), () -> variant == AnchorVariant.KINETIC
                    ? new KineticAnchorBlock()
                    : new ArcaneAnchorBlock(variant));
            ANCHORS.put(variant, block);
            ITEMS.register(variant.id(), () -> new com.goodcontent.poweredchunkloaders.item.AnchorBlockItem(block.get(), variant, new Item.Properties()));
        }
    }

    public static final RegistryObject<BlockEntityType<ArcaneAnchorBlockEntity>> ARCANE_ANCHOR = BLOCK_ENTITIES.register(
            "arcane_chunk_anchor",
            () -> BlockEntityType.Builder.of(
                    ArcaneAnchorBlockEntity::new,
                    ANCHORS.entrySet().stream().filter(e -> e.getKey() != AnchorVariant.KINETIC).map(e -> e.getValue().get()).toArray(Block[]::new)
            ).build(null)
    );

    public static final RegistryObject<BlockEntityType<KineticAnchorBlockEntity>> KINETIC_ANCHOR = BLOCK_ENTITIES.register(
            "kinetic_chunk_anchor",
            () -> BlockEntityType.Builder.of(KineticAnchorBlockEntity::new, ANCHORS.get(AnchorVariant.KINETIC).get()).build(null)
    );

    private static RegistryObject<Block> node(String name, AtmosphericBlock.Kind kind) {
        RegistryObject<Block> block = BLOCKS.register(name, () -> new AtmosphericBlock(kind));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    public static final RegistryObject<Block> RECEIVER = node("aethereum_anchor", AtmosphericBlock.Kind.ANCHOR);
    public static final RegistryObject<Block> SUPPLIER = node("aethereum_supplier", AtmosphericBlock.Kind.SUPPLIER);
    public static final RegistryObject<Block> DIFFUSER = node("aetheric_diffuser", AtmosphericBlock.Kind.DIFFUSER);
    public static final RegistryObject<BlockEntityType<AtmosphericBlock.Node>> NODE = BLOCK_ENTITIES.register("atmospheric_node",
            () -> BlockEntityType.Builder.of(AtmosphericBlock.Node::new, RECEIVER.get(), SUPPLIER.get(), DIFFUSER.get()).build(null));

    private AnchorRegistries() {}
}
