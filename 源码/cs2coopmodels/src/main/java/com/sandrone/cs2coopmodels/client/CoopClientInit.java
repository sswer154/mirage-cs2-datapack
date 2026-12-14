package com.sandrone.cs2coopmodels.client;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client-only bootstrapper; never classloaded on dedicated servers. */
public final class CoopClientInit {
    private CoopClientInit() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(CoopModelRegistry::onRegisterLayerDefinitions);
        modBus.addListener((RegisterClientReloadListenersEvent event) ->
                event.registerReloadListener((ResourceManagerReloadListener) CoopModelRegistry::onResourceReload));

        ClientEnemyState.setUpdateListener(entityId -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                Entity entity = mc.level.getEntity(entityId);
                if (entity != null) entity.refreshDimensions();
            }
        });

        NeoForge.EVENT_BUS.register(CoopClientRenderer.class);
        NeoForge.EVENT_BUS.register(CoopHitboxDebugRenderer.class);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> ClientEnemyState.clear());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> {
            if (event.getLevel().isClientSide()) ClientEnemyState.clear();
        });
        NeoForge.EVENT_BUS.addListener((EntityLeaveLevelEvent event) -> {
            if (event.getLevel().isClientSide()) {
                ClientEnemyState.remove(event.getEntity().getId(), event.getEntity().getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (!Minecraft.getInstance().isPaused()) ClientEnemyState.tick();
        });
        NeoForge.EVENT_BUS.addListener(CoopClientInit::registerClientCommands);
    }

    private static void registerClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2coopclient")
                .then(Commands.literal("hitbox").executes(ctx -> {
                    boolean on = CoopHitboxDebugRenderer.toggle();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            on ? "§a[CS2CoopModels] 已开启 TaCZ 命中盒线框（§a绿=身体 §c红/§e黄=爆头区§a）"
                               : "§7[CS2CoopModels] 已关闭 TaCZ 命中盒线框"), false);
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "§6[CS2CoopModels] §f已同步实体: " + ClientEnemyState.size()
                                    + " §7| 已注册自定义 3D 模型: " + CoopModelRegistry.customModelCount()
                                    + " §7| 命中盒线框: " + (CoopHitboxDebugRenderer.isEnabled() ? "§a开" : "§7关")), false);
                    return 1;
                })));
    }
}
