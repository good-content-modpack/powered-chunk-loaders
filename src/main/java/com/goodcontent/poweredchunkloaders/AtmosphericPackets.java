package com.goodcontent.poweredchunkloaders;

import com.goodcontent.poweredchunkloaders.client.AtmosphericView;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.*;

public final class AtmosphericPackets {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ArcaneChunkLoadersMod.MOD_ID, "atmosphere"), () -> "2", "2"::equals, "2"::equals);
    public record Settings(BlockPos pos, UUID id, int radius, int priority, String status) {}
    public record Echo(int x, int z, String state) {}
    public record Sky(String dimension, List<Echo> echoes) {}
    private record Change(BlockPos pos, UUID id, int baseRadius, int basePriority, int radius, int priority) {}

    static void register() {
        CHANNEL.messageBuilder(Settings.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b) -> { b.writeBlockPos(m.pos); b.writeUUID(m.id); b.writeInt(m.radius); b.writeInt(m.priority); b.writeUtf(m.status); })
                .decoder(b -> new Settings(b.readBlockPos(), b.readUUID(), b.readInt(), b.readInt(), b.readUtf()))
                .consumerMainThread((m,ctx) -> AtmosphericView.open(m)).add();
        CHANNEL.messageBuilder(Change.class, 1, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b) -> { b.writeBlockPos(m.pos); b.writeUUID(m.id); b.writeInt(m.baseRadius); b.writeInt(m.basePriority);
                    b.writeInt(m.radius); b.writeInt(m.priority); })
                .decoder(b -> new Change(b.readBlockPos(), b.readUUID(), b.readInt(), b.readInt(), b.readInt(), b.readInt()))
                .consumerMainThread((m,ctx) -> {
                    var p = ctx.get().getSender();
                    if (p == null || p.isSpectator() || !p.mayBuild() || !p.isAlive() || !p.blockPosition().closerThan(m.pos, 8)
                            || m.baseRadius < 0 || m.baseRadius > 3 || m.radius < 0 || m.radius > 3 || !p.serverLevel().hasChunkAt(m.pos)
                            || !p.serverLevel().mayInteract(p, m.pos)) return;
                    if (p.serverLevel().getBlockEntity(m.pos) instanceof AtmosphericBlock.Node n && n.id.equals(m.id)
                            && n.kind == AtmosphericBlock.Kind.ANCHOR) {
                        var current = new AtmosphericSettingsEdit(n.radius, n.priority);
                        var updated = AtmosphericSettingsEdit.apply(new AtmosphericSettingsEdit(m.baseRadius, m.basePriority),
                                new AtmosphericSettingsEdit(m.radius, m.priority), current);
                        if (updated == null) {
                            open(p, n, "Settings changed. Review and reapply.");
                        } else if (!updated.equals(current)) {
                            n.radius = updated.radius(); n.priority = updated.priority(); n.setChanged();
                            Atmosphere.get(p.serverLevel()).register(p.serverLevel(), n);
                        }
                    }
                }).add();
        CHANNEL.messageBuilder(Sky.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b) -> { b.writeUtf(m.dimension); b.writeCollection(m.echoes, (buf,e) -> {
                    buf.writeInt(e.x); buf.writeInt(e.z); buf.writeUtf(e.state);
                }); })
                .decoder(b -> new Sky(b.readUtf(), b.readList(buf -> new Echo(buf.readInt(), buf.readInt(), buf.readUtf()))))
                .consumerMainThread((m,ctx) -> AtmosphericView.update(m)).add();
    }
    static void open(ServerPlayer p, AtmosphericBlock.Node n, String status) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new Settings(n.getBlockPos(), n.id, n.radius, n.priority, status));
    }
    public static void change(Settings n, int radius, int priority) {
        CHANNEL.sendToServer(new Change(n.pos, n.id, n.radius, n.priority, radius, priority));
    }
    static void echoes(MinecraftServer server, String home, Map<UUID,Atmosphere.Site> sites, Map<UUID,AethereumAllocation.State> states) {
        var columns = new ArrayList<AtmosphericEchoIndex.Echo>();
        sites.forEach((id,site) -> {
            if (!site.dimension().equals(home)) columns.add(new AtmosphericEchoIndex.Echo(site.pos().getX(), site.pos().getZ(),
                    states.containsKey(id) ? states.get(id).name() : "DISABLED"));
        });
        var index = new AtmosphericEchoIndex(columns);
        for (var player : server.getPlayerList().getPlayers()) {
            if (!player.serverLevel().dimension().location().toString().equals(home)) continue;
            var echoes = index.nearby(player.getX(), player.getZ()).stream()
                    .map(e -> new Echo(e.x(), e.z(), e.state())).toList();
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Sky(home, echoes));
        }
    }
}
