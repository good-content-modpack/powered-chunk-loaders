package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.command.ChunkLoaderCommands;
import com.goodcontent.poweredchunkloaders.data.AnchorSavedData;
import com.mojang.logging.LogUtils;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.world.ForgeChunkManager;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.RegisterGameTestsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

import java.util.ArrayList;

@Mod(ArcaneChunkLoadersMod.MOD_ID)
public final class ArcaneChunkLoadersMod {
    public static final String MOD_ID = "powered_chunk_loaders";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ArcaneChunkLoadersMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        AnchorRegistries.BLOCKS.register(modBus);
        AnchorRegistries.ITEMS.register(modBus);
        AnchorRegistries.BLOCK_ENTITIES.register(modBus);
        modBus.addListener(this::addCreativeItems);
        modBus.addListener(this::registerGameTests);
        modBus.addListener(AnchorConfig::onConfigChange);
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, AnchorConfig.SPEC);

        MinecraftForge.EVENT_BUS.addListener(this::registerCommands);
        MinecraftForge.EVENT_BUS.addListener(Atmosphere::tick);
        AtmosphericPackets.register();
        ForgeChunkManager.setForcedChunkLoadingCallback(MOD_ID, (level, helper) -> {
            var data = AnchorSavedData.get(level);
            if (data.isReadOnly()) return;
            var invalidOwners = new ArrayList<>(helper.getBlockTickets().keySet());
            var restorable = data.restorablePositions(level.dimension().location().toString(),
                    variant -> AnchorConfig.LOADING.get(variant).get());
            invalidOwners.removeIf(restorable::contains);
            invalidOwners.forEach(helper::removeAllTickets);
        });
    }

    private void addCreativeItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(AnchorRegistries.RECEIVER.get());
            event.accept(AnchorRegistries.SUPPLIER.get());
            event.accept(AnchorRegistries.DIFFUSER.get());
            AnchorRegistries.ANCHORS.values().forEach(block -> event.accept(block.get()));
        }
    }

    private void registerCommands(RegisterCommandsEvent event) {
        ChunkLoaderCommands.register(event.getDispatcher());
    }

    private void registerGameTests(RegisterGameTestsEvent event) {
        event.register(AnchorSourceGameTests.class);
        event.register(AnchorLifecycleGameTests.class);
    }
}
