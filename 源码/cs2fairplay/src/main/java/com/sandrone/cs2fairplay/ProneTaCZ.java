package com.sandrone.cs2fairplay;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.ModList;

public final class ProneTaCZ {
    private ProneTaCZ() {}

    static void serverAimOff(LivingEntity player) {
        if (ModList.get().isLoaded("tacz")) invoke(ServerOperator.AIM, player, false);
    }

    static void serverCrawl(LivingEntity player, boolean value) {
        if (ModList.get().isLoaded("tacz")) invoke(ServerOperator.CRAWL, player, value);
    }

    static void clientAimOff(LivingEntity player) {
        if (ModList.get().isLoaded("tacz")) invoke(ClientOperator.AIM, player, false);
    }

    public static Object rejectedShot() {
        return ShotResult.CANCELED;
    }

    /** 重登/复活后无条件重绑一次主手，避免 TaCZ 数据持有者残留导致 NOT_DRAW。 */
    private static void clearSyncedCooldowns(ServerPlayer player) {
        try {
            var mod = Class.forName("com.tacz.guns.entity.sync.ModSyncedEntityData");
            var dataType = Class.forName("com.tacz.guns.entity.sync.core.SyncedEntityData");
            Object data = dataType.getMethod("instance").invoke(null);
            var set = dataType.getMethod("set", net.minecraft.world.entity.Entity.class,
                    Class.forName("com.tacz.guns.entity.sync.core.SyncedDataKey"), Object.class);
            for (String name : new String[]{"SHOOT_COOL_DOWN_KEY", "MELEE_COOL_DOWN_KEY"}) {
                set.invoke(data, player, mod.getField(name).get(null), 0L);
            }
        } catch (Throwable error) {
            Cs2FairPlay.LOGGER.warn("Could not clear synced gun cooldowns", error);
        }
    }

    public static void forceRebind(ServerPlayer player) {
        clearSyncedCooldowns(player);
        if (player.getServer() == null || !player.isAlive() || player.isSpectator()
                || player.getCamera() != player || !ModList.get().isLoaded("tacz")) {
            Cs2FairPlay.LOGGER.info("[rebind] skip player={} alive={} spectator={} cameraSelf={} tacz={}",
                    player.getScoreboardName(), player.isAlive(), player.isSpectator(),
                    player.getCamera() == player, ModList.get().isLoaded("tacz"));
            return;
        }
        var heldKey = BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem());
        if (!GunDraw.GUN_ITEM.equals(heldKey)) {
            Cs2FairPlay.LOGGER.info("[rebind] skip player={} mainhand={}", player.getScoreboardName(), heldKey);
            return;
        }
        var inventory = player.getInventory();
        int slot = inventory.selected;
        var draw = GunDraw.METHOD;
        if (draw == null || !draw.getDeclaringClass().isInstance(player)) {
            Cs2FairPlay.LOGGER.info("[rebind] unavailable player={} draw={} holder={} field={}",
                    player.getScoreboardName(), draw, GunDraw.HOLDER, GunDraw.CURRENT_GUN);
            return;
        }
        Supplier<ItemStack> held = () -> inventory.getItem(slot);
        try {
            Object holder = GunDraw.HOLDER == null ? null : GunDraw.HOLDER.invoke(player);
            if (holder != null && GunDraw.CURRENT_GUN != null && GunDraw.CURRENT_GUN.get(holder) != null) {
                // 残留的 currentGunItem 会让 draw 直接跳过，先清掉再重绑。
                GunDraw.CURRENT_GUN.set(holder, null);
            }
            draw.invoke(player, held);
        } catch (ReflectiveOperationException error) {
            Cs2FairPlay.LOGGER.warn("Could not force rebind TaCZ held gun", error);
        }
    }

    /** 切换一次手持槽再切回，强制客户端 TaCZ 重新执行 draw。 */
    public static void nudgeHeldSlot(ServerPlayer player) {
        if (player.getServer() == null || !player.isAlive() || !holdingGun(player)) return;
        var inventory = player.getInventory();
        int slot = inventory.selected;
        int other = (slot + 1) % 9;
        inventory.selected = other;
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket(other));
        Cs2FairPlay.LOGGER.info("[rebind] nudge player={} {}->{}", player.getScoreboardName(), slot, other);
        player.getServer().execute(() -> {
            if (!player.isAlive()) return;
            inventory.selected = slot;
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket(slot));
            player.getServer().execute(() -> forceRebind(player));
        });
    }

    /** 主手当前是否持有 TaCZ 枪械。 */
    public static boolean holdingGun(ServerPlayer player) {
        return GunDraw.GUN_ITEM.equals(BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()));
    }

    /** 主手绑定是否已经恢复；用于复活重试的提前退出。 */
    public static boolean bound(ServerPlayer player) {
        if (player.getServer() == null || !player.isAlive() || !ModList.get().isLoaded("tacz")) return false;
        if (!GunDraw.GUN_ITEM.equals(BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()))) return false;
        if (GunDraw.HOLDER == null || GunDraw.CURRENT_GUN == null) return false;
        try {
            Object holder = GunDraw.HOLDER.invoke(player);
            return holder != null && GunDraw.CURRENT_GUN.get(holder) instanceof Supplier<?> held
                    && held.get() == player.getMainHandItem();
        } catch (ReflectiveOperationException error) {
            return false;
        }
    }

    public static void recoverUndrawnGun(ServerPlayer player) {
        var server = player.getServer();
        if (server == null || !player.isAlive() || player.isSpectator() || player.getCamera() != player
                || !ModList.get().isLoaded("tacz") || ProneServer.blocksHands(player)) return;
        int phase = MatchFairPlay.state(server, "#state", "cs2_state");
        boolean lobby = phase == 0 || phase == 7;
        boolean activeBomb = MatchFairPlay.active(server) && MatchFairPlay.participant(player)
                && MatchFairPlay.score(server, player, "cs2_alive") == 1;
        boolean deathmatch = phase == 8 && MatchFairPlay.score(server, player, "cs2_dm") == 1;
        if (!lobby && !activeBomb && !deathmatch) return;
        var heldItem = BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem());
        if (!GunDraw.GUN_ITEM.equals(heldItem)) return;
        var inventory = player.getInventory();
        int slot = inventory.selected;
        var draw = GunDraw.METHOD;
        if (draw == null || GunDraw.HOLDER == null || GunDraw.CURRENT_GUN == null
                || !draw.getDeclaringClass().isInstance(player)) return;
        Supplier<ItemStack> held = () -> inventory.getItem(slot);
        try {
            Object holder = GunDraw.HOLDER.invoke(player);
            if (holder != null && GunDraw.CURRENT_GUN.get(holder) == null) draw.invoke(player, held);
        } catch (ReflectiveOperationException error) {
            Cs2FairPlay.LOGGER.warn("Could not restore TaCZ held gun binding", error);
        }
    }

    private static final class GunDraw {
        private static final Method METHOD = find(ServerOperator.CLASS, "draw", Supplier.class);
        private static final Method HOLDER = find(ServerOperator.CLASS, "getDataHolder");
        private static final Field CURRENT_GUN = currentGunField();
        private static final ResourceLocation GUN_ITEM =
                ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");

        private static Field currentGunField() {
            if (HOLDER == null) return null;
            try {
                return HOLDER.getReturnType().getField("currentGunItem");
            } catch (ReflectiveOperationException | LinkageError error) {
                Cs2FairPlay.LOGGER.warn("TaCZ prone integration: missing currentGunItem", error);
                return null;
            }
        }
    }

    private static Method find(String owner, String method, Class<?>... parameters) {
        try {
            return Class.forName(owner).getMethod(method, parameters);
        } catch (ReflectiveOperationException | LinkageError error) {
            Cs2FairPlay.LOGGER.warn("TaCZ prone integration: missing {}.{}", owner, method, error);
            return null;
        }
    }

    private static void invoke(Method method, LivingEntity player, boolean value) {
        if (method == null || !method.getDeclaringClass().isInstance(player)) return;
        try {
            method.invoke(player, value);
        } catch (ReflectiveOperationException error) {
            Cs2FairPlay.LOGGER.warn("TaCZ prone integration: could not call {}", method.getName(), error);
        }
    }

    private static final class ServerOperator {
        private static final String CLASS = "com.tacz.guns.api.entity.IGunOperator";
        private static final Method AIM = find(CLASS, "aim", boolean.class);
        private static final Method CRAWL = find(CLASS, "crawl", boolean.class);
    }

    private static final class ClientOperator {
        private static final Method AIM = find("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator", "aim", boolean.class);
    }

    private static final class ShotResult {
        private static final Object CANCELED = load();

        private static Object load() {
            try {
                return Class.forName("com.tacz.guns.api.entity.ShootResult").getField("FORGE_EVENT_CANCEL").get(null);
            } catch (ReflectiveOperationException | LinkageError error) {
                Cs2FairPlay.LOGGER.warn("TaCZ prone integration: no cancelled shot result", error);
                return null;
            }
        }
    }
}
