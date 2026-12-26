package com.sandrone.cs2fairplay;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.ModList;

public final class ProneTaCZ {
    private static final int DIAG_COOLDOWN_TICKS = 100;
    private static final Map<UUID, Long> LAST_REBIND_DIAG = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_SHOOT_DIAG = new ConcurrentHashMap<>();

    // A supplier that reads inventory[slot] also returns the replacement stack, even if its cache is stale.
    private record Binding(WeakReference<ItemStack> stack, WeakReference<Object> cache) {}
    private static final Map<UUID, Binding> BINDINGS = new ConcurrentHashMap<>();

    private ProneTaCZ() {}

    private static Object suppliedStack(Supplier<?> supplier) {
        if (supplier == null) return null;
        try {
            return supplier.get();
        } catch (RuntimeException invalidSlot) {
            return null;
        }
    }

    private static boolean staleCache(ServerPlayer player, ItemStack stack, Object cache) {
        Binding known = BINDINGS.get(player.getUUID());
        return known != null && known.cache().get() == cache && known.stack().get() != stack;
    }

    private static void remember(ServerPlayer player, ItemStack stack, Object cache) {
        if (cache == null) return;
        Binding known = BINDINGS.get(player.getUUID());
        if (known != null && known.stack().get() == stack && known.cache().get() == cache) return;
        BINDINGS.put(player.getUUID(), new Binding(new WeakReference<>(stack), new WeakReference<>(cache)));
    }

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
        if (player.getServer() == null || !player.isAlive() || player.isSpectator()
                || player.getCamera() != player || !ModList.get().isLoaded("tacz")) {
            Cs2FairPlay.debug("[rebind] skip player={} alive={} spectator={} cameraSelf={} tacz={}",
                    player.getScoreboardName(), player.isAlive(), player.isSpectator(),
                    player.getCamera() == player, ModList.get().isLoaded("tacz"));
            return;
        }
        if (!isGunStack(player.getMainHandItem())) {
            Cs2FairPlay.debug("[rebind] skip player={} mainhand={}",
                    player.getScoreboardName(), BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()));
            return;
        }
        var inventory = player.getInventory();
        int slot = inventory.selected;
        clearSyncedCooldowns(player);
        var draw = GunDraw.METHOD;
        if (draw == null || !draw.getDeclaringClass().isInstance(player)) {
            Cs2FairPlay.debug("[rebind] unavailable player={} draw={} holder={} field={}",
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
            if (holder != null) refreshBoundGun(player);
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
        NebFlushBridge.flush(player);
        Cs2FairPlay.debug("[rebind] nudge player={} {}->{}", player.getScoreboardName(), slot, other);
        player.getServer().execute(() -> {
            if (!player.isAlive()) return;
            inventory.selected = slot;
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket(slot));
            NebFlushBridge.flush(player);
            player.getServer().execute(() -> forceRebind(player));
        });
    }

    private static boolean isGunStack(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var item = stack.getItem();
        return GunDraw.GUN_ITEM.equals(BuiltInRegistries.ITEM.getKey(item))
                || (GunDraw.IGUN != null && GunDraw.IGUN.isInstance(item));
    }

    /** 主手当前是否持有 TaCZ 枪械。 */
    public static boolean holdingGun(ServerPlayer player) {
        return isGunStack(player.getMainHandItem());
    }

    /** 判断绑定是否健康；返回 null 表示正常，否则返回失配原因。 */
    static String diagnoseBinding(boolean hasSupplier, boolean stackMatches, boolean hasCache) {
        if (hasSupplier && stackMatches && hasCache) return null;
        StringBuilder reason = new StringBuilder();
        if (!hasSupplier) reason.append("null_supplier");
        else if (!stackMatches) reason.append("stale_stack");
        if (!hasCache) {
            if (reason.length() > 0) reason.append('+');
            reason.append("null_cache");
        }
        return reason.toString();
    }

    /** 主手绑定是否已经恢复；同时检查 cacheProperty 非空。 */
    public static boolean bound(ServerPlayer player) {
        if (player.getServer() == null || !player.isAlive() || !ModList.get().isLoaded("tacz")) return false;
        ItemStack mainHand = player.getMainHandItem();
        if (!isGunStack(mainHand)) return false;
        if (GunDraw.HOLDER == null || GunDraw.CURRENT_GUN == null) return false;
        try {
            Object holder = GunDraw.HOLDER.invoke(player);
            if (holder == null) return false;
            if (!(GunDraw.CURRENT_GUN.get(holder) instanceof Supplier<?> current)
                    || suppliedStack(current) != mainHand) return false;
            if (GunDraw.CACHE_PROPERTY == null) return true;
            Object cache = GunDraw.CACHE_PROPERTY.get(holder);
            if (cache == null || staleCache(player, mainHand, cache)) return false;
            remember(player, mainHand, cache);
            return true;
        } catch (ReflectiveOperationException error) {
            return false;
        }
    }

    /**
     * 在 LivingEntityShoot.shoot() HEAD 处就地修复 currentGunItem / cacheProperty 脱同步（全模式生效）。
     * 不调用 draw()，避免覆盖 drawTimestamp 导致当前一发被 IS_DRAWING 拦截，同时保留正常切枪冷却。
     */
    public static String ensureShootBinding(ServerPlayer player) {
        return ensureShootBinding(player, false);
    }

    private static String ensureShootBinding(ServerPlayer player, boolean forceRefresh) {
        if (player == null || player.getServer() == null || !player.isAlive() || player.isSpectator()
                || player.getCamera() != player || !ModList.get().isLoaded("tacz") || ProneServer.blocksHands(player)) {
            return null;
        }
        ItemStack mainHand = player.getMainHandItem();
        if (!isGunStack(mainHand) || GunDraw.HOLDER == null || GunDraw.CURRENT_GUN == null) return null;
        try {
            Object holder = GunDraw.HOLDER.invoke(player);
            if (holder == null) return null;
            Object rawCurrent = GunDraw.CURRENT_GUN.get(holder);
            Supplier<?> current = rawCurrent instanceof Supplier<?> s ? s : null;
            Object currentStack = suppliedStack(current);
            Object previousCache = GunDraw.CACHE_PROPERTY == null ? null : GunDraw.CACHE_PROPERTY.get(holder);
            String reason = diagnoseBinding(current != null, currentStack == mainHand,
                    GunDraw.CACHE_PROPERTY == null || previousCache != null);
            if (reason == null && staleCache(player, mainHand, previousCache)) reason = "stale_cache";
            if (reason == null && !forceRefresh) {
                remember(player, mainHand, previousCache);
                return null;
            }
            var inventory = player.getInventory();
            int slot = inventory.selected;
            if (current == null || currentStack != mainHand) {
                Supplier<ItemStack> held = () -> inventory.getItem(slot);
                GunDraw.CURRENT_GUN.set(holder, held);
            }
            if (GunDraw.POST_CHANGE_EVENT != null) {
                GunDraw.POST_CHANGE_EVENT.invoke(null, player, mainHand);
            }
            // r6 allocates a new cache on a successful change event. Missing gun data leaves it untouched.
            if ((GunDraw.CACHE_PROPERTY != null && GunDraw.CACHE_PROPERTY.get(holder) == previousCache)
                    || !bound(player)) {
                if (shouldLog(LAST_REBIND_DIAG, player.getUUID(), player.getServer().getTickCount())) {
                    Cs2FairPlay.LOGGER.warn("[tacz-fix] binding still invalid player={} slot={}", player.getScoreboardName(), slot);
                }
                return null;
            }
            if (reason != null && shouldLog(LAST_REBIND_DIAG, player.getUUID(), player.getServer().getTickCount())) {
                Cs2FairPlay.LOGGER.info("[tacz-fix] auto-rebound shoot player={} slot={} reason={}",
                        player.getScoreboardName(), slot, reason);
            }
            return reason;
        } catch (ReflectiveOperationException error) {
            if (shouldLog(LAST_REBIND_DIAG, player.getUUID(), player.getServer().getTickCount())) {
                Cs2FairPlay.LOGGER.warn("Could not repair TaCZ shoot binding", error);
            }
            return null;
        }
    }

    /** 服务端替换主手枪栈后主动刷新绑定与附件缓存，并立即按序刷出 NEB 队列中的槽位同步包。 */
    public static void refreshBoundGun(ServerPlayer player) {
        if (player == null || player.getServer() == null || !player.isAlive() || !ModList.get().isLoaded("tacz")) return;
        if (holdingGun(player)) ensureShootBinding(player, true);
        NebFlushBridge.flush(player);
    }

    public static void logShootDiagnostic(ServerPlayer player, String result) {
        if (player == null || player.getServer() == null) return;
        if (shouldLog(LAST_SHOOT_DIAG, player.getUUID(), player.getServer().getTickCount())) {
            Cs2FairPlay.LOGGER.info("[tacz-fix] shoot result player={} result={} mainhand={} bound={}",
                    player.getScoreboardName(), result,
                    BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()), bound(player));
        }
    }

    public static void forget(UUID playerId) {
        if (playerId == null) return;
        BINDINGS.remove(playerId);
        LAST_REBIND_DIAG.remove(playerId);
        LAST_SHOOT_DIAG.remove(playerId);
    }

    private static boolean shouldLog(Map<UUID, Long> tracker, UUID id, int tick) {
        if (tracker.size() > 256) tracker.clear();
        long now = tick;
        Long prev = tracker.get(id);
        if (prev != null && now >= prev && now - prev < DIAG_COOLDOWN_TICKS) return false;
        tracker.put(id, now);
        return true;
    }

    public static void recoverUndrawnGun(ServerPlayer player) {
        ensureShootBinding(player);
    }

    private static final class GunDraw {
        private static final Method METHOD = find(ServerOperator.CLASS, "draw", Supplier.class);
        private static final Method HOLDER = find(ServerOperator.CLASS, "getDataHolder");
        private static final Field CURRENT_GUN = holderField("currentGunItem");
        private static final Field CACHE_PROPERTY = holderField("cacheProperty");
        private static final Method POST_CHANGE_EVENT = find(
                "com.tacz.guns.resource.modifier.AttachmentPropertyManager", "postChangeEvent",
                LivingEntity.class, ItemStack.class);
        private static final Class<?> IGUN = loadClass("com.tacz.guns.api.item.IGun");
        private static final ResourceLocation GUN_ITEM =
                ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");

        private static Field holderField(String name) {
            if (HOLDER == null) return null;
            try {
                return HOLDER.getReturnType().getField(name);
            } catch (ReflectiveOperationException | LinkageError error) {
                Cs2FairPlay.LOGGER.warn("TaCZ prone integration: missing {}", name, error);
                return null;
            }
        }

        private static Class<?> loadClass(String name) {
            try {
                return Class.forName(name);
            } catch (ReflectiveOperationException | LinkageError error) {
                Cs2FairPlay.LOGGER.warn("TaCZ prone integration: missing {}", name, error);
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
