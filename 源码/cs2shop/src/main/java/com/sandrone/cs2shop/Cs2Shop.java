package com.sandrone.cs2shop;

import com.mojang.logging.LogUtils;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.slf4j.Logger;

/**
 * CS2 商店界面：服务端专用。
 * 用原版箱子菜单渲染，内容来自数据包 data/&lt;命名空间&gt;/shop/*.json，点击执行指令。
 * 客户端不需要装这个模组（mods.toml 里已忽略客户端版本）。
 */
@Mod(Cs2Shop.MODID)
public class Cs2Shop {
    public static final String MODID = "cs2shop";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue DEBUG;
    public static final ModConfigSpec.ConfigValue<String> RENAME_INPUT;
    static final ModConfigSpec.DoubleValue PURCHASE_VOLUME;
    static final ModConfigSpec.DoubleValue PURCHASE_PITCH;
    private final Map<ServerPlayer, Integer> shopClicks = new WeakHashMap<>();

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        DEBUG = builder
                .comment("输出逐点击 / 逐指令的调试日志（打开、切换、点击、执行指令）。默认关闭。")
                .define("debug", false);
        RENAME_INPUT = builder.comment("Preset rename input: chat, anvil or book.")
                .define("lobbyRenameInput", "chat", value -> value instanceof String method
                        && java.util.List.of("chat", "anvil", "book").contains(method));
        PURCHASE_VOLUME = builder.defineInRange("deathmatchPurchaseVolume", 0.55, 0.0, 1.0);
        PURCHASE_PITCH = builder.defineInRange("deathmatchPurchasePitch", 1.1, 0.5, 2.0);
        SPEC = builder.build();
    }

    public Cs2Shop(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, SPEC,
                Cs2ConfigLayout.relativePath("cs2shop-common.toml"));
        NeoForge.EVENT_BUS.addListener(this::onReload);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStartingEvent event) ->
                MapWhitelist.reload(event.getServer()));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.OnDatapackSyncEvent event) -> {
            if (event.getPlayer() == null) LobbyMaps.invalidate(event.getPlayerList().getServer());
        });
        NeoForge.EVENT_BUS.addListener(this::onCommands);
        NeoForge.EVENT_BUS.addListener(LobbyMenu::commands);
        NeoForge.EVENT_BUS.addListener(LobbyMaps::commands);
        NeoForge.EVENT_BUS.addListener(MapStateReset::commands);
        NeoForge.EVENT_BUS.addListener(MapStateReset::tick);
        NeoForge.EVENT_BUS.addListener(GunPurchase::cleanup);
        NeoForge.EVENT_BUS.addListener(LobbyRename::chat);
        NeoForge.EVENT_BUS.addListener(LobbyMenu::protect);
        NeoForge.EVENT_BUS.addListener(LobbyRename::tick);
        NeoForge.EVENT_BUS.addListener(this::onLogin);
        NeoForge.EVENT_BUS.addListener(this::onPlayerTick);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
                LobbyMenu.discardSelection(player);
                LobbyMenu.forget(player);
                LobbyRename.forget(player);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player && RainportLobby.selected(player.server)) {
                LobbyMenu.discardSelection(player);
                LobbyMenu.forget(player);
            }
        });
        NeoForge.EVENT_BUS.addListener(MatchHistory::register);
        NeoForge.EVENT_BUS.addListener(this::onRightClick);
        NeoForge.EVENT_BUS.addListener(MapBoundaryTool::left);
        NeoForge.EVENT_BUS.addListener(MapBoundaryTool::right);
        NeoForge.EVENT_BUS.addListener(MapPolygonTool::click);
        NeoForge.EVENT_BUS.addListener(MapPolygonTool::air);
        NeoForge.EVENT_BUS.addListener(this::onLobbyBlockClick);
        NeoForge.EVENT_BUS.addListener(this::onContainerClose);
        NeoForge.EVENT_BUS.addListener(MatchLoot::onToss);
        NeoForge.EVENT_BUS.addListener(MatchLoot::beforePickup);
        NeoForge.EVENT_BUS.addListener(MatchLoot::afterPickup);
        LOGGER.info("[cs2shop] CS2 Shop GUI 已加载（服务端专用）");
    }

    /** 只在 config/cs2/cs2shop-common.toml 的 debug=true 时输出，避免刷屏。 */
    public static void debug(String format, Object... args) {
        if (DEBUG.get()) {
            LOGGER.info("[cs2shop] " + format, args);
        }
    }

    private void onContainerClose(net.neoforged.neoforge.event.entity.player.PlayerContainerEvent.Close event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getContainer() instanceof ShopMenu menu
                && menu.displays(LobbyMaps.id("lobby/menu"))) {
            LobbyMapEditor.forgetDelete(player);
            if (player.connection != null && player.connection.isAcceptingMessages()) LobbyMenu.commitSelection(player);
            else LobbyMenu.discardSelection(player);
        }
        if (!(event.getContainer() instanceof ShopMenu)) {
            return;
        }
        debug("容器关闭: {} ({})", event.getContainer().getClass().getSimpleName(), event.getEntity().getScoreboardName());
    }

    private void onReload(AddReloadListenerEvent event) {
        event.addListener(new ShopLoader());
    }

    private void onCommands(RegisterCommandsEvent event) {
        MapPointRanges.register(event);
        MapBoundaryTool.register(event);
        ShopCommand.register(event.getDispatcher(), event.getBuildContext());
    }

    private void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) LobbyMenu.migrateLegacyItems(player);
    }

    private void onPlayerTick(PlayerTickEvent.Post event) {
        // A match can restore a saved inventory long after the player logs in.
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (player.containerMenu instanceof ShopMenu menu) {
            if (!menu.stillValid(player)) player.closeContainer();
            else menu.tickChallenge();
        }
        if ((player.tickCount + player.getId()) % 10 == 0) {
            MapBoundaryTool.heldPreview(player);
            MapPolygonTool.heldPreview(player);
        }
        if ((player.tickCount + player.getId()) % 20 == 0) LobbyMenu.migrateLegacyItems(player);
    }

    private void onLobbyBlockClick(PlayerInteractEvent.RightClickBlock event) {
        if (!useShopItem(event)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    private void onRightClick(PlayerInteractEvent.RightClickItem event) {
        if (!useShopItem(event)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    private boolean useShopItem(PlayerInteractEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return false;
        var stack = event.getItemStack();
        if (LobbyMapEditor.useTool(player, stack)) return true;
        var target = handheldTarget(stack);
        if (target == null) return false;
        // A vanilla client may send both use-on-block and use-item for one click.
        int tick = player.server.getTickCount();
        var previous = shopClicks.put(player, tick);
        if (previous == null || previous != tick) ShopCommand.open(player, target);
        return true;
    }

    static ResourceLocation handheldTarget(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        var tag = data.copyTag();
        if (!tag.getBoolean("cs2_shop_item") && !LobbyMenu.isMenuItem(stack)) return null;
        String id = tag.getString("cs2_shop_id");
        if (id.isEmpty()) id = "main";
        return ResourceLocation.tryParse(id.contains(":") ? id : "cs2:" + id);
    }
}
