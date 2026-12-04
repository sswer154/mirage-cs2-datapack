package com.sandrone.cs2ai;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;

@Mod(value = "cs2ai", dist = Dist.CLIENT)
public final class Cs2AiClient {
    private static final Map<UUID, Long> bots = new HashMap<>();

    public static boolean isTrackedBot(UUID id) {
        return bots.containsKey(id);
    }
    private BotRenderer renderer;
    private String debugText = "";
    private final RegionWorldPreview mapPreview = new RegionWorldPreview();
    private final Map<UUID, Long> emitted = new HashMap<>();

    public Cs2AiClient(IEventBus bus) {
        bus.addListener(Cs2AiClient::addEditorTools);
        bus.addListener((EntityRenderersEvent.AddLayers event) -> renderer = new BotRenderer(event.getContext()));
        bus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) -> {
            ExpeditionEditorWire.register(event, (payload, context) -> context.enqueueWork(() ->
                    Minecraft.getInstance().setScreen(new ExpeditionEditorScreen(payload.data()))), (payload, context) -> {});
            InteractionWire.register(event, (payload, context) -> context.enqueueWork(() ->
                    Minecraft.getInstance().setScreen(new InteractionEditorScreen(payload.data()))), (payload, context) -> {});
            BotEditorWire.register(event, (payload, context) -> context.enqueueWork(() ->
                    Minecraft.getInstance().setScreen(payload.data().getBoolean("points_page")
                            ? new BotPointsScreen(payload.data()) : new BotEditorScreen(payload.data()))), (payload, context) -> {});
            RegionEditorWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                if (payload.data().contains("preview_dimension")) mapPreview.show(payload.data());
                else Minecraft.getInstance().setScreen(new RegionEditorScreen(payload.data()));
            }), (payload, context) -> {}, (payload, context) -> {});
            BotDebugWire.register(event, (payload, context) -> context.enqueueWork(() -> debugText = payload.text()));
            BotWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                    if (payload.action() == 0) {
                        bots.remove(payload.entity());
                        emitted.remove(payload.entity());
                    }
                    else if (payload.action() == 1) bots.put(payload.entity(), Long.MIN_VALUE);
                    else if (bots.containsKey(payload.entity())) {
                        var level = Minecraft.getInstance().level;
                        if (level != null) bots.put(payload.entity(), level.getGameTime() + 3);
                    }
            }));
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.DebugText event) -> {
            if (!debugText.isEmpty()) event.getRight().addAll(debugText.lines().toList());
        });
        NeoForge.EVENT_BUS.addListener(this::render);
        NeoForge.EVENT_BUS.addListener(mapPreview::render);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) -> {
            if (event.getLevel().isClientSide() && event.getEntity() instanceof Vindicator entity) {
                bots.remove(entity.getUUID());
                emitted.remove(entity.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            bots.clear();
            emitted.clear();
            debugText = "";
            mapPreview.clear();
        });
    }

    private static void addEditorTools(BuildCreativeModeTabContentsEvent event) {
        if (!CreativeModeTabs.OP_BLOCKS.equals(event.getTabKey()) || !event.hasPermissions()) return;
        var tabOnly = CreativeModeTab.TabVisibility.PARENT_TAB_ONLY;
        for (var tool : BotAuthoring.toolStacks()) event.accept(tool, tabOnly);
        event.accept(RegionEditor.toolStack(false), tabOnly);
        event.accept(RegionEditor.toolStack(true), tabOnly);
        event.accept(InteractionAuthoring.toolStack(), tabOnly);
    }

    private void render(RenderLivingEvent.Pre<?, ?> event) {
        if (renderer == null || event.getRenderer() == renderer || !(event.getEntity() instanceof Vindicator bot)) return;
        Long flashUntil = bots.get(bot.getUUID());
        if (flashUntil == null) return;
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        event.setCanceled(true);
        if (level.getGameTime() < flashUntil && !flashUntil.equals(emitted.put(bot.getUUID(), flashUntil))) {
            var muzzle = bot.getEyePosition(event.getPartialTick()).add(bot.getLookAngle().scale(.85)).add(0, -.24, 0);
            level.addParticle(net.minecraft.core.particles.ParticleTypes.FLAME,
                    muzzle.x, muzzle.y, muzzle.z, 0, .01, 0);
            bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        renderer.render(bot, bot.getYRot(), event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
    }

    private static final class BotRenderer extends HumanoidMobRenderer<Vindicator, PlayerModel<Vindicator>> {
        private static final ResourceLocation T_SKIN = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");
        private static final ResourceLocation CT_SKIN = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/kai.png");

        BotRenderer(EntityRendererProvider.Context context) {
            super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), .5f);
        }

        @Override
        public void render(Vindicator bot, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
            getModel().rightArmPose = bot.getMainHandItem().isEmpty() ? HumanoidModel.ArmPose.EMPTY
                    : HumanoidModel.ArmPose.BOW_AND_ARROW;
            super.render(bot, yaw, partial, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(Vindicator bot) {
            var team = bot.getTeam();
            if (team != null) {
                if (team.getName().startsWith("cs2dm_ct_")) return CT_SKIN;
                if (team.getName().startsWith("cs2dm_t_")) return T_SKIN;
            }
            return DefaultPlayerSkin.get(bot.getUUID()).texture();
        }
    }
}
