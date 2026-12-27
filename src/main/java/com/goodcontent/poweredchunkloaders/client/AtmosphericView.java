package com.goodcontent.poweredchunkloaders.client;

import com.goodcontent.poweredchunkloaders.AtmosphericPackets;
import com.goodcontent.poweredchunkloaders.AtmosphericPackets.*;
import com.goodcontent.poweredchunkloaders.AethereumAllocation;
import com.goodcontent.poweredchunkloaders.ArcaneChunkLoadersMod;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

@Mod.EventBusSubscriber(modid = ArcaneChunkLoadersMod.MOD_ID, value = Dist.CLIENT)
public final class AtmosphericView extends Screen {
    private static Sky sky;
    private final Settings node;
    private int radius, priority;
    private AtmosphericView(Settings s) {
        super(Component.literal("Aethereum Anchor"));
        node = s; radius = s.radius(); priority = s.priority();
    }
    public static void open(Settings settings) { Minecraft.getInstance().setScreen(new AtmosphericView(settings)); }
    public static void update(Sky value) { sky = value; }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) { sky = null; }
    @Override public boolean isPauseScreen() { return false; }
    private void button(String text, int x, int y, int w, Button.OnPress action) {
        addRenderableWidget(Button.builder(Component.literal(text), action).bounds(width/2+x, height/2+y, w, 18).build());
    }
    @Override protected void init() {
        button("−", -109, -29, 20, b -> radius = Math.max(0, radius-1));
        button("+", 4, -29, 20, b -> radius = Math.min(3, radius+1));
        button("−", -109, 9, 20, b -> { if (priority > Integer.MIN_VALUE) priority--; });
        button("+", 4, 9, 20, b -> { if (priority < Integer.MAX_VALUE) priority++; });
        button("Apply", -109, 47, 133, b -> { AtmosphericPackets.change(node, radius, priority); onClose(); });
    }
    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        int x = width/2, y = height/2, size = 2*radius+1;
        g.fill(x-120,y-80,x+120,y+78,0xed101a29);
        g.fill(x-120,y-80,x+120,y-78,0xff87eeeb);
        g.drawString(font,title,x-109,y-69,0xff94f5ee);
        g.drawString(font,"Coverage",x-109,y-42,0xffbfd6ed);
        g.drawCenteredString(font,size+" × "+size+" chunks",x-42,y-24,0xffffffff);
        g.drawString(font,"Priority • high first",x-109,y-4,0xffbfd6ed);
        g.drawCenteredString(font,String.valueOf(priority),x-42,y+14,0xffffffff);
        g.drawString(font,node.status(),x-109,y+33,0xffffd997);
        for (int i=-3;i<=3;i++) for (int j=-3;j<=3;j++) {
            int u=x+68+10*i,v=y-17+10*j;
            g.fill(u,v,u+9,v+9, i==0 && j==0 ? 0xfff5ce80 : Math.max(Math.abs(i),Math.abs(j))<=radius ? 0xff53c4cd : 0xff273a51);
        }
        g.drawCenteredString(font,"N",x+72,y-60,0xffbfd6ed);
        g.drawCenteredString(font,"Chunk center",x+72,y+30,0xffbfd6ed);
        g.drawCenteredString(font,(node.pos().getX()>>4)+", "+(node.pos().getZ()>>4),x+72,y+43,0xffffffff);
        super.render(g,mx,my,delta);
    }
    @SubscribeEvent public static void draw(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var level = Minecraft.getInstance().level;
        if (level == null || sky == null || sky.echoes().isEmpty() || !sky.dimension().equals(level.dimension().location().toString())) return;
        var eye = event.getCamera().getPosition();
        var frustum = event.getFrustum();
        double radius = AethereumAllocation.ECHO_RADIUS, maxCenterDistance = radius + AethereumAllocation.ECHO_VIEW_DISTANCE;
        double bottom = level.getMinBuildHeight(), top = level.getMaxBuildHeight();
        var visible = sky.echoes().stream().filter(e -> {
            double x=e.x()+0.5,z=e.z()+0.5,dx=x-eye.x,dz=z-eye.z;
            return dx*dx+dz*dz <= maxCenterDistance*maxCenterDistance && (frustum == null ||
                    frustum.isVisible(new AABB(x-radius,bottom,z-radius,x+radius,top+1,z+radius)));
        }).toList();
        if (visible.isEmpty()) return;
        RenderSystem.enableBlend(); RenderSystem.defaultBlendFunc(); RenderSystem.disableCull(); RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        var pose = event.getPoseStack().last().pose();
        double low=bottom-eye.y, high=top-eye.y;
        for (var e : visible) {
            int rgb = switch (e.state()) {
                case "SUPPLIED", "STANDBY" -> 0x69ffdd;
                case "STARVED" -> 0xffaf5c;
                case "DISCONNECTED" -> 0xadb5ff;
                default -> 0xaaaaaa;
            };
            double x = e.x()+0.5-eye.x, z = e.z()+0.5-eye.z;
            for (int i=0;i<192;i++) {
                double a = i*Math.PI/96, b = (i+1)*Math.PI/96;
                double x0=x+radius*Math.cos(a), z0=z+radius*Math.sin(a), x1=x+radius*Math.cos(b), z1=z+radius*Math.sin(b);
                wall(buf,pose,x0,z0,x1,z1,low,high,rgb,i%12==0 ? 34 : 14);
                for (double h=low;h<high;h+=16) wall(buf,pose,x0,z0,x1,z1,h,h+0.24,rgb,76);
            }
        }
        BufferUploader.drawWithShader(buf.end());
        RenderSystem.depthMask(true); RenderSystem.enableCull(); RenderSystem.disableBlend();
    }
    private static void wall(BufferBuilder b, Matrix4f mat, double x, double z, double u, double v, double y, double top, int rgb, int alpha) {
        int color = rgb | alpha << 24;
        b.vertex(mat,(float)x,(float)y,(float)z).color(color).endVertex();
        b.vertex(mat,(float)u,(float)y,(float)v).color(color).endVertex();
        b.vertex(mat,(float)u,(float)top,(float)v).color(color).endVertex();
        b.vertex(mat,(float)x,(float)top,(float)z).color(color).endVertex();
    }
}
