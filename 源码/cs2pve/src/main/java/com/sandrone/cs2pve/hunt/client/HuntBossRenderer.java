package com.sandrone.cs2pve.hunt.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.sandrone.cs2coopmodels.Cs2CoopModels;
import com.sandrone.cs2pve.hunt.HuntBossActor;
import com.sandrone.cs2pve.hunt.HuntBossPose;
import com.sandrone.cs2pve.hunt.HuntBossWire;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Husk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Replaces rendering only for a tracked Hunt actor with matching network id and UUID. */
final class HuntBossRenderer {
    private static final ResourceLocation BUTCHER = atlas("shield_butcher");
    private static final ResourceLocation ARCHON = atlas("crimson_archon");
    private static final ResourceLocation OBJECTIVES = atlas("hunt_objectives");

    private static ResourceLocation atlas(String name) {
        return ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "textures/hunt/" + name + ".png");
    }

    static void register() {
        HuntBossWire.setClientHandler(update -> {
            var before = HuntBossClientState.get(update.entityId(), update.uuid());
            HuntBossClientState.put(update);
            var level = Minecraft.getInstance().level;
            if (level != null && before == null) refresh(level.getEntity(update.entityId()));
        });
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.HIGHEST, HuntBossRenderer::render);
        bus.addListener((EntityJoinLevelEvent e) -> {
            if (e.getLevel().isClientSide()) refresh(e.getEntity());
        });
        bus.addListener((EntityLeaveLevelEvent e) -> {
            if (e.getLevel().isClientSide() && e.getEntity() instanceof Husk actor) {
                HuntBossClientState.remove(actor.getId(), actor.getUUID());
            }
        });
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> HuntBossClientState.clear());
        bus.addListener((LevelEvent.Unload e) -> {
            if (e.getLevel().isClientSide()) {
                HuntBossClientState.clear();
                HuntClientState.clear();
            }
        });
    }

    private static void refresh(Entity entity) {
        if (!(entity instanceof Husk actor)) return;
        HuntBossPose pose = HuntBossClientState.get(actor);
        if (pose == null) return;
        actor.refreshDimensions();
        if (pose.kind() == HuntBossPose.Kind.BARRICADE) {
            actor.setBoundingBox(HuntBossActor.barrierBounds(actor.getBoundingBox(), pose.yaw()));
        }
    }

    private static void render(RenderLivingEvent.Pre<?, ?> event) {
        if (!(event.getEntity() instanceof Husk actor)) return;
        HuntBossPose pose = HuntBossClientState.get(actor);
        if (pose == null) return;
        event.setCanceled(true);
        if (actor.isInvisible()) return;
        ResourceLocation skin = switch (pose.kind()) {
            case BUTCHER -> BUTCHER;
            case ARCHON -> ARCHON;
            default -> OBJECTIVES;
        };
        float partial = event.getPartialTick();
        long time = actor.level().getGameTime();
        float yaw = pose.kind().isBoss() && pose.motion() == HuntBossPose.Motion.IDLE
                ? Mth.rotLerp(partial, actor.yRotO, actor.getYRot()) : pose.yaw();
        PoseStack stack = event.getPoseStack();
        VertexConsumer buffer = event.getMultiBufferSource().getBuffer(RenderType.entityCutout(skin));
        stack.pushPose();
        try {
            stack.mulPose(Axis.YP.rotationDegrees(-yaw));
            stack.scale(1f / 16, 1f / 16, 1f / 16);
            HuntBossModel.draw(new Mesh(stack, buffer, event.getPackedLight(), actor.hurtTime > 5), pose, pose.progress(time, partial),
                    time % 24000 + partial, actor.walkAnimation.position(partial), actor.walkAnimation.speed(partial));
        } finally {
            stack.popPose();
        }
        objectiveBar(event, actor, pose);
    }

    private static void objectiveBar(RenderLivingEvent.Pre<?, ?> event, Husk actor, HuntBossPose pose) {
        var mc = Minecraft.getInstance();
        if (!pose.has(HuntBossPose.EXPOSED) || mc.options.hideGui || !actor.isAlive()
                || mc.getEntityRenderDispatcher().distanceToSqr(actor) > 48 * 48) return;
        int color = switch (pose.kind()) {
            case NEST -> 0xFF99DB53;
            case BARRICADE -> 0xFFFF6950;
            case PILLAR -> 0xFFD690FF;
            default -> 0;
        };
        if (color == 0) return;
        float fraction = Mth.clamp(actor.getHealth() / actor.getMaxHealth(), 0f, 1f);
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.translate(0, pose.height() + .24, 0);
            stack.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            var buffer = event.getMultiBufferSource().getBuffer(RenderType.debugQuads());
            bar(stack, buffer, -.82f, .82f, .074f, 0, 0xEF101820);
            bar(stack, buffer, -.78f, -.78f + fraction * 1.56f, .043f, .006f, color);
        } finally {
            stack.popPose();
        }
    }

    private static void bar(PoseStack stack, VertexConsumer buffer, float left, float right,
                            float halfHeight, float z, int color) {
        var matrix = stack.last().pose();
        buffer.addVertex(matrix, left, -halfHeight, z).setColor(color);
        buffer.addVertex(matrix, right, -halfHeight, z).setColor(color);
        buffer.addVertex(matrix, right, halfHeight, z).setColor(color);
        buffer.addVertex(matrix, left, halfHeight, z).setColor(color);
    }

    private static final class Mesh implements HuntBossModel.Sink {
        private final PoseStack stack;
        private final VertexConsumer vertices;
        private final int ambient;
        private float u0, v0, u1, v1;
        private int light;

        private final int overlay;

        Mesh(PoseStack stack, VertexConsumer vertices, int ambient, boolean hurt) {
            this.overlay = hurt ? OverlayTexture.pack(0, true) : OverlayTexture.NO_OVERLAY;
            this.stack = stack;
            this.vertices = vertices;
            this.ambient = ambient;
        }

        @Override public void push(double x, double y, double z, double pitch, double yaw, double roll) {
            stack.pushPose();
            stack.translate(x, y, z);
            if (roll != 0) stack.mulPose(Axis.ZP.rotationDegrees((float) roll));
            if (yaw != 0) stack.mulPose(Axis.YP.rotationDegrees((float) yaw));
            if (pitch != 0) stack.mulPose(Axis.XP.rotationDegrees((float) pitch));
        }

        @Override public void pop() { stack.popPose(); }

        @Override public void box(double x, double y, double z, double w, double h, double d, int tile) {
            float x0 = (float) (x - w / 2), x1 = (float) (x + w / 2);
            float y0 = (float) (y - h / 2), y1 = (float) (y + h / 2);
            float z0 = (float) (z - d / 2), z1 = (float) (z + d / 2);
            u0 = ((tile & 7) * 16 + 0.05f) / 128;
            v0 = ((tile >> 3) * 16 + 0.05f) / 64;
            u1 = u0 + 15.9f / 128;
            v1 = v0 + 15.9f / 64;
            light = tile >= 24 ? LightTexture.FULL_BRIGHT : ambient;
            // Vertex origin is the upper-left of each face, basis is right then down.
            face(x0, y1, z1,  w, 0, 0,  0, -h, 0,  0, 0, 1);
            face(x1, y1, z0, -w, 0, 0,  0, -h, 0,  0, 0,-1);
            face(x1, y1, z1,  0, 0,-d,  0, -h, 0,  1, 0, 0);
            face(x0, y1, z0,  0, 0, d,  0, -h, 0, -1, 0, 0);
            face(x0, y1, z0,  w, 0, 0,  0,  0, d,  0, 1, 0);
            face(x0, y0, z1,  w, 0, 0,  0,  0,-d,  0,-1, 0);
        }

        private void face(double x, double y, double z, double rx, double ry, double rz,
                          double dx, double dy, double dz, int nx, int ny, int nz) {
            vertex(x, y, z, u0, v0, nx, ny, nz);
            vertex(x + dx, y + dy, z + dz, u0, v1, nx, ny, nz);
            vertex(x + dx + rx, y + dy + ry, z + dz + rz, u1, v1, nx, ny, nz);
            vertex(x + rx, y + ry, z + rz, u1, v0, nx, ny, nz);
        }

        private void vertex(double x, double y, double z, float u, float v, int nx, int ny, int nz) {
            PoseStack.Pose p = stack.last();
            vertices.addVertex(p, (float) x, (float) y, (float) z).setColor(0xFFFFFFFF)
                    .setUv(u, v).setOverlay(overlay).setLight(light).setNormal(p, nx, ny, nz);
        }
    }

    private HuntBossRenderer() {}
}
