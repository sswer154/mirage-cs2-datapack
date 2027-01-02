package com.sandrone.cs2ai;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@Mod(value = "cs2ai", dist = Dist.CLIENT)
public final class Cs2AiClient {
    private static final Map<UUID, Long> bots = new HashMap<>();

    public static boolean isTrackedBot(UUID id) {
        return bots.containsKey(id);
    }
    private record Skin(ResourceLocation texture, boolean slim, byte[] png) {}
    private record Appearance(BotRole role, String ysmModel, ResourceLocation skin) {
        static Appearance of(BotRole role, String model) {
            if (model.matches("terminal/[a-z_]+")) {
                return new Appearance(role, "", ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/" + model + ".png"));
            }
            return new Appearance(role, model, null);
        }
    }
    private static final Map<UUID, Skin> skins = new HashMap<>();
    private static final Map<UUID, Appearance> appearances = new HashMap<>();
    private BotRenderer renderer;
    private BotRenderer slimRenderer;

    static void preview(Vindicator bot, byte[] data, boolean slim) {
        bots.put(bot.getUUID(), Long.MIN_VALUE);
        setSkin(bot.getUUID(), data, slim);
    }

    static void forgetPreview(UUID id) {
        bots.remove(id);
        forgetSkin(id);
    }

    private static void forgetSkin(UUID id) {
        Skin old = skins.remove(id);
        if (old != null) Minecraft.getInstance().getTextureManager().release(old.texture());
    }

    private static void setSkin(UUID id, byte[] data, boolean slim) {
        Skin existing = skins.get(id);
        if (existing != null && existing.slim() == slim && java.util.Arrays.equals(existing.png(), data)) return;
        forgetSkin(id);
        if (!BotSkins.valid(data)) return;
        try {
            var image = com.mojang.blaze3d.platform.NativeImage.read(data);
            if (image.getHeight() == 32) {
                var expanded = new com.mojang.blaze3d.platform.NativeImage(64, 64, true);
                expanded.copyFrom(image);
                image.close();
                expanded.fillRect(0, 32, 64, 32, 0);
                int[][] faces = {{4,16,16,4,4},{8,16,16,4,4},{0,20,24,4,12},{4,20,16,4,12},
                        {8,20,8,4,12},{12,20,16,4,12},{44,16,-8,4,4},{48,16,-8,4,4},
                        {40,20,0,4,12},{44,20,-8,4,12},{48,20,-16,4,12},{52,20,-8,4,12}};
                for (int[] face : faces) expanded.copyRect(face[0],face[1],face[2],32,face[3],face[4],true,false);
                image = expanded;
            }
            var texture = ResourceLocation.fromNamespaceAndPath("cs2ai","bot_skins/" + id);
            Minecraft.getInstance().getTextureManager().register(texture,
                    new net.minecraft.client.renderer.texture.DynamicTexture(image));
            skins.put(id,new Skin(texture, slim, data.clone()));
        } catch (java.io.IOException | RuntimeException invalid) {
            com.mojang.logging.LogUtils.getLogger().debug("Bot skin is not usable: {}", id, invalid);
        }
    }
    private String debugText = "";
    private boolean raidDoors;
    private final RegionWorldPreview mapPreview = new RegionWorldPreview();
    private final Map<UUID, Long> emitted = new HashMap<>();

    public Cs2AiClient(IEventBus bus) {
        RaidVoteHud.register(bus);
        RaidVisionClient.register(bus);
        RaidSceneClient.register();
        bus.addListener(Cs2AiClient::addEditorTools);
        bus.addListener((EntityRenderersEvent.AddLayers event) -> {
            renderer = new BotRenderer(event.getContext(), false);
            slimRenderer = new BotRenderer(event.getContext(), true);
        });
        bus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) -> {
            RaidDoorWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                raidDoors = payload.active();
                RaidVoteHud.playing(raidDoors);
                RaidVisionClient.playing(raidDoors);
            }));
            RaidVisionWire.register(event, (payload, context) -> context.enqueueWork(() ->
                    RaidVisionClient.permission(payload.active())), (payload, context) -> context.enqueueWork(() ->
                    RaidVisionClient.observe(payload)));
            RaidSceneWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                if (payload.data().getBoolean("terminal")) {
                    RaidVoteHud.playing(false);
                    RaidSceneClient.clear();
                } else RaidSceneClient.receive(payload.data());
            }));
            RaidAtmosphereWire.register(event, (payload, context) -> context.enqueueWork(() ->
                    RaidAtmosphereClient.setSnowing(payload.snowing())));
            LobbyPickerWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                var client = Minecraft.getInstance();
                var data = payload.data();
                var rows = data.getList("choices", net.minecraft.nbt.Tag.TAG_STRING);
                var details = data.getList("details", net.minecraft.nbt.Tag.TAG_STRING);
                var choices = java.util.stream.IntStream.range(0, rows.size())
                        .mapToObj(i -> new EditorPicker.Choice(Integer.toString(i), rows.getString(i),
                                net.minecraft.world.item.ItemStack.EMPTY, details.getString(i))).toList();
                if (data.getBoolean("update")) {
                    if (client.screen instanceof EditorPicker picker)
                        picker.refreshLobby(data.getInt("token"), choices, data.getString("current"));
                    return;
                }
                if (!(client.screen instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen container)
                        || container.getMenu().containerId != data.getInt("container")) return;
                client.setScreen(new EditorPicker(container, data.getString("title"), choices, data.getString("current"), choice ->
                        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                                new LobbyPickerWire.Select(data.getInt("token"), Integer.parseInt(choice.key()))))
                        .lobby(data.getInt("token")));
            }), (payload, context) -> {});
            ExpeditionEditorWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                var client = Minecraft.getInstance();
                var editor = new ExpeditionEditorScreen(payload.data());
                if (client.screen instanceof ExpeditionEditorScreen previous) editor.resumeDraft(previous);
                client.setScreen(editor);
            }), (payload, context) -> {});
            InteractionWire.register(event, (payload, context) -> context.enqueueWork(() ->
                    Minecraft.getInstance().setScreen(new InteractionEditorScreen(payload.data()))), (payload, context) -> {});
            BotEditorWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                var client = Minecraft.getInstance();
                if (payload.data().getBoolean("points_page")) {
                    client.setScreen(new BotPointsScreen(payload.data()));
                    return;
                }
                var previous = client.screen;
                var editor = new BotEditorScreen(payload.data());
                client.setScreen(editor);
                if (previous instanceof BotEditorScreen old) editor.resumeLoadout(old);
            }), (payload, context) -> {});
            RegionEditorWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                if (payload.data().contains("preview_dimension")) mapPreview.show(payload.data());
                else Minecraft.getInstance().setScreen(new RegionEditorScreen(payload.data()));
            }), (payload, context) -> {}, (payload, context) -> {});
            BotDebugWire.register(event, (payload, context) -> context.enqueueWork(() -> debugText = payload.text()));
            BotSkinWire.register(event, (payload, context) -> context.enqueueWork(() -> setSkin(payload.id(),payload.png(),payload.slim())));
            BotAppearanceWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                if (payload.role().isEmpty()) {
                    appearances.remove(payload.entity());
                    WedgeYsmBridge.forget(payload.entity());
                    return;
                }
                try {
                    BotRole role = BotRole.valueOf(payload.role());
                    appearances.put(payload.entity(), Appearance.of(role, payload.ysmModel()));
                } catch (IllegalArgumentException ignored) {
                    appearances.remove(payload.entity());
                }
            }));
            BotWire.register(event, (payload, context) -> context.enqueueWork(() -> {
                    if (payload.action() == 0) {
                        bots.remove(payload.entity());
                        forgetSkin(payload.entity());
                        appearances.remove(payload.entity());
                        WedgeYsmBridge.forget(payload.entity());
                        emitted.remove(payload.entity());
                    }
                    else if (payload.action() == 1) bots.put(payload.entity(), Long.MIN_VALUE);
                    else if (bots.containsKey(payload.entity())) {
                        var level = Minecraft.getInstance().level;
                        if (level != null) bots.put(payload.entity(), level.getGameTime() + 3);
                    }
            }));
            BotVoiceWire.register(event, (payload, context) ->
                    context.enqueueWork(() -> BotVoiceClient.receive(payload)));
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.DebugText event) -> {
            if (!debugText.isEmpty()) event.getRight().addAll(debugText.lines().toList());
        });
        // A server correction to full hunger can arrive after local prediction
        // started the eating animation. Do not interrupt other items or modes.
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientTickEvent.Post event) -> {
            var player = Minecraft.getInstance().player;
            if (player != null && player.isUsingItem() && !player.canEat(false)
                    && TerminalRations.food(player.getUseItem())) player.stopUsingItem();
        });
        // MultiPlayerGameMode still sends the use-on packet when prediction returns SUCCESS.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.RightClickBlock event) -> {
            if (!raidDoors || event.getEntity() != Minecraft.getInstance().player) return;
            var state = event.getLevel().getBlockState(event.getPos());
            if (RaidDoors.handOpenable(state) || RaidDoors.lockedMessage(state) != null) {
                event.setCanceled(true);
                event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            }
        });
        NeoForge.EVENT_BUS.addListener(this::render);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,
                (net.neoforged.neoforge.client.event.RenderNameTagEvent event) -> {
                    // Wedge's optional player proxy shares the original raid bot UUID.
                    if (BotAppearanceWire.hideLabel(appearances, event.getEntity().getUUID()))
                        event.setCanRender(net.neoforged.neoforge.common.util.TriState.FALSE);
                });
        NeoForge.EVENT_BUS.addListener(mapPreview::render);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) -> {
            if (event.getLevel().isClientSide() && event.getEntity() instanceof Vindicator entity) {
                bots.remove(entity.getUUID());
                forgetSkin(entity.getUUID());
                appearances.remove(entity.getUUID());
                WedgeYsmBridge.forget(entity.getUUID());
                emitted.remove(entity.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            raidDoors = false;
            RaidAtmosphereClient.setSnowing(false);
            RaidSceneClient.clear();
            RaidVoteHud.playing(false);
            RaidVisionClient.playing(false);
            bots.clear();
            for (UUID id : java.util.List.copyOf(skins.keySet())) forgetSkin(id);
            appearances.clear();
            WedgeYsmBridge.clear();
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
        if (renderer == null || event.getRenderer() == renderer || event.getRenderer() == slimRenderer || !(event.getEntity() instanceof Vindicator bot)) return;
        Long flashUntil = bots.get(bot.getUUID());
        if (flashUntil == null) return;
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        event.setCanceled(true);
        if (level.getGameTime() < flashUntil && !flashUntil.equals(emitted.put(bot.getUUID(), flashUntil))) {
            bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        Appearance appearance = appearances.get(bot.getUUID());
        if (appearance != null && !appearance.ysmModel().isEmpty()
                && WedgeYsmBridge.render(bot, appearance.ysmModel(), event.getPartialTick(),
                        event.getPoseStack(), event.getMultiBufferSource(), event.getPackedLight())) {
            return;
        }
        Skin skin = skins.get(bot.getUUID());
        var active = skin != null && skin.slim() ? slimRenderer : renderer;
        active.render(bot, bot.getYRot(), event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
    }

    private static final class BotRenderer extends HumanoidMobRenderer<Vindicator, PlayerModel<Vindicator>> {
        private static final ResourceLocation T_SKIN = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");
        private static final ResourceLocation CT_SKIN = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/kai.png");
        private static final Map<BotRole, ResourceLocation> RAID_SKINS = Map.ofEntries(
                Map.entry(BotRole.ROGUE, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/rogue.png")),
                Map.entry(BotRole.KNIGHT, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/knight.png")),
                Map.entry(BotRole.BLACK_DIV, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/black_div.png")),
                Map.entry(BotRole.BLACK_DIV_ELITE, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/black_div_elite.png")),
                Map.entry(BotRole.WEDGE, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/wedge.png")),
                Map.entry(BotRole.BOSS_KILLA, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/boss_killa.png")),
                Map.entry(BotRole.BOSS_TAGILLA, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/boss_tagilla.png")),
                Map.entry(BotRole.BOSS_RESHALA, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/boss_reshala.png")),
                Map.entry(BotRole.GUARD_RESHALA, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/guard_reshala.png")),
                Map.entry(BotRole.BOSS_SANITAR, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/boss_sanitar.png")),
                Map.entry(BotRole.GUARD_SANITAR, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/guard_sanitar.png")),
                Map.entry(BotRole.BOSS_GLUHAR, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/boss_gluhar.png")),
                Map.entry(BotRole.GUARD_GLUHAR_ASSAULT, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/guard_gluhar_assault.png")),
                Map.entry(BotRole.GUARD_GLUHAR_SCOUT, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/guard_gluhar_scout.png")),
                Map.entry(BotRole.GUARD_GLUHAR_SECURITY, ResourceLocation.fromNamespaceAndPath("cs2ai", "textures/entity/raid/guard_gluhar_security.png"))
        );

        BotRenderer(EntityRendererProvider.Context context, boolean slim) {
            super(context, new PlayerModel<>(context.bakeLayer(slim ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER), slim), .5f);
            // Skip vanilla armor visual layer on Icebreaker raid bots so their tactical skins & 3D gear aren't obscured;
            // their real equipped armor durability & corpse drops remain completely unchanged.
            addLayer(new net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer<>(this,
                    new net.minecraft.client.model.HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                    new net.minecraft.client.model.HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                    context.getModelManager()) {
                @Override
                public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, Vindicator entity,
                                   float limbSwing, float limbSwingAmount, float partialTick,
                                   float ageInTicks, float netHeadYaw, float headPitch) {
                    if (appearances.containsKey(entity.getUUID())) return;
                    super.render(pose, buffers, packedLight, entity, limbSwing, limbSwingAmount,
                            partialTick, ageInTicks, netHeadYaw, headPitch);
                }
            });
            addLayer(new RaidGearLayer(this, bot -> {
                var a = appearances.get(bot.getUUID());
                if (a == null || a.skin() != null && a.skin().getPath().endsWith("/civilian.png")) return null;
                return a.role();
            }, bot -> {
                var a = appearances.get(bot.getUUID());
                return a != null && a.skin() != null && a.skin().getPath().endsWith("/terminal/fox.png")
                        && bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).isEmpty();
            }));
        }

        @Override
        public void render(Vindicator bot, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
            getModel().crouching = bot.isCrouching();
            getModel().rightArmPose = bot.getMainHandItem().isEmpty() ? HumanoidModel.ArmPose.EMPTY
                    : bot.isAggressive() ? HumanoidModel.ArmPose.BOW_AND_ARROW : HumanoidModel.ArmPose.ITEM;
            super.render(bot, yaw, partial, pose, buffers, light);
        }

        @Override
        protected void setupRotations(Vindicator bot, PoseStack pose, float age, float yaw, float partial, float scale) {
            super.setupRotations(bot, pose, age, yaw, partial, scale);
            if (bot.getPose() == Pose.SWIMMING) {
                pose.mulPose(Axis.XP.rotationDegrees(-90));
                pose.translate(0, -.9, .28);
            }
        }

        @Override
        public ResourceLocation getTextureLocation(Vindicator bot) {
            var skin = skins.get(bot.getUUID());
            if (skin != null) return skin.texture();
            var appearance = appearances.get(bot.getUUID());
            if (appearance != null) {
                if (appearance.skin() != null) return appearance.skin();
                var roleSkin = RAID_SKINS.get(appearance.role());
                if (roleSkin != null) return roleSkin;
            }
            var team = bot.getTeam();
            if (team != null) {
                if (team.getName().startsWith("cs2dm_ct_")) return CT_SKIN;
                if (team.getName().startsWith("cs2dm_t_")) return T_SKIN;
            }
            return T_SKIN;
        }
    }
}
