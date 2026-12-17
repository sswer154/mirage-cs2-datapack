package com.sandrone.cs2ai;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.WalkAnimationState;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.attachment.AttachmentType;

/**
 * Reflection-only soft bridge to Yes Steve Model 2.6.5-neoforge+mc1.21.1 for rendering Wedge
 * with the server-synced custom YSM model ("黑色酒狐.ysm").
 * Gracefully falls back to Wedge's native tactical skin + 3D gear if YSM or the model is unavailable.
 */
final class WedgeYsmBridge {
    private static final String YSM_MOD_ID = "yes_steve_model";
    private static final String SUPPORTED_VERSION = "2.6.5-neoforge+mc1.21.1";
    private static final org.slf4j.Logger LOG = LogUtils.getLogger();

    private static boolean initialized;
    private static boolean available;
    private static boolean faulted;

    private static Method isAvailableMethod;
    private static AttachmentType<Object> modelAttachment;
    private static Method getModelDataOpt;
    private static Method setModelAndTexture;
    private static Method isModelReady;
    private static Method getLoadedModelsMap;
    private static Method getModelDisplayName;
    private static Method getPlayerRenderer;
    private static Method renderYsmPlayer;

    // WalkAnimationState fields so the YSM proxy plays smooth run/walk locomotion animations.
    private static Field walkSpeedOldField;
    private static Field walkSpeedField;
    private static Field walkPosField;

    private static final Map<UUID, ProxyEntry> proxies = new HashMap<>();
    private static int cachedCatalogSize = -1;
    private static long lastLookupTick = Long.MIN_VALUE;
    private static final Map<String, String> resolvedIds = new HashMap<>();

    // YSM 2.6.5 checks the player's team itself and reads BELOW_NAME from its scoreboard.
    // Both objects belong only to the render proxy. Never register a team in the live level.
    static PlayerTeam newProxyTeam() {
        var team = new PlayerTeam(new Scoreboard(), "cs2ai_proxy");
        team.setNameTagVisibility(Team.Visibility.NEVER);
        return team;
    }

    static GameProfile proxyProfile(UUID botId) {
        return new GameProfile(botId, "");
    }

    private static final class ModelPlayer extends RemotePlayer {
        private static final PlayerTeam HIDDEN = newProxyTeam();

        ModelPlayer(ClientLevel level, UUID botId) {
            super(level, proxyProfile(botId));
        }

        @Override public PlayerTeam getTeam() { return HIDDEN; }
        @Override public Scoreboard getScoreboard() { return HIDDEN.getScoreboard(); }
        @Override public boolean shouldShowName() { return false; }
        @Override public Component getDisplayName() { return Component.empty(); }
    }

    private static final class ProxyEntry {
        ModelPlayer player;
        ClientLevel level;
        String boundModelId = "";
    }

    private WedgeYsmBridge() {}

    static void clear() {
        proxies.clear();
        resolvedIds.clear();
        cachedCatalogSize = -1;
        lastLookupTick = Long.MIN_VALUE;
    }

    static void forget(UUID entityId) {
        proxies.remove(entityId);
    }

    /**
     * Pure model ID matching helper (tested offline).
     * Supports exact path IDs ("黑色酒狐", "ysm/黑色酒狐", "custom/ysm/黑色酒狐"), .ysm suffix stripping,
     * metadata display name matching, and substring fallback.
     */
    static String matchModelId(Map<String, String> idToDisplayName, String target) {
        if (idToDisplayName == null || idToDisplayName.isEmpty() || target == null || target.isBlank()) return null;
        String want = normalize(target);
        if (want.isEmpty()) return null;

        // 1. Exact ID or path basename match.
        for (var entry : idToDisplayName.entrySet()) {
            String keyNorm = normalize(entry.getKey());
            if (keyNorm.equals(want) || basename(keyNorm).equals(want)) {
                return entry.getKey();
            }
        }
        // 2. Exact display name match.
        for (var entry : idToDisplayName.entrySet()) {
            if (normalize(entry.getValue()).equals(want)) {
                return entry.getKey();
            }
        }
        // 3. Contains match on ID or display name.
        for (var entry : idToDisplayName.entrySet()) {
            if (normalize(entry.getKey()).contains(want) || normalize(entry.getValue()).contains(want)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String norm = s.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (norm.endsWith(".ysm")) norm = norm.substring(0, norm.length() - 4);
        while (norm.startsWith("/")) norm = norm.substring(1);
        return norm;
    }

    private static String basename(String normPath) {
        int slash = normPath.lastIndexOf('/');
        return slash >= 0 ? normPath.substring(slash + 1) : normPath;
    }

    @SuppressWarnings("unchecked")
    private static boolean ensureInit() {
        if (faulted) return false;
        if (initialized) return available;
        initialized = true;
        try {
            var mod = ModList.get().getModContainerById(YSM_MOD_ID);
            if (mod.isEmpty() || !SUPPORTED_VERSION.equals(mod.get().getModInfo().getVersion().toString())) {
                return false;
            }
            var loader = WedgeYsmBridge.class.getClassLoader();
            Class<?> ysmMain = Class.forName("com.elfmcys.yesstevemodel.YesSteveModel", false, loader);
            isAvailableMethod = ysmMain.getMethod("isAvailable");

            Class<?> modelDataCls = Class.forName("com.elfmcys.yesstevemodel.OoooO0OO0000O00oo0Oo00OO", false, loader);
            modelAttachment = (AttachmentType<Object>) modelDataCls.getField("oOo0OO0O0o000OO0O000oo0o").get(null);
            getModelDataOpt = modelDataCls.getMethod("oOoo00O0o0oO0o0oO00OO0O0", Player.class);
            setModelAndTexture = modelDataCls.getMethod("oOo0OO0O0o000OO0O000oo0o", String.class, String.class);
            isModelReady = modelDataCls.getMethod("oOooO00OOooOO0ooo000o0o0");

            Class<?> cacheCls = Class.forName("com.elfmcys.yesstevemodel.oo0o0Oooo0OOO00OOo0OO000", false, loader);
            getLoadedModelsMap = cacheCls.getMethod("oOoo00O0o0oO0o0oO00OO0O0");

            Class<?> modelEntryCls = Class.forName("com.elfmcys.yesstevemodel.o0o0o00oo0OO0o000OOo0oo0", false, loader);
            getModelDisplayName = modelEntryCls.getMethod("oOo0OO0O0o000OO0O000oo0o", String.class);

            Class<?> renderHolderCls = Class.forName("com.elfmcys.yesstevemodel.oooO0Ooo0oOOOOooOoo00Oo0", false, loader);
            getPlayerRenderer = renderHolderCls.getMethod("oOo0OO0O0o000OO0O000oo0o");

            Class<?> playerRendererCls = Class.forName("com.elfmcys.yesstevemodel.Oo00o00OOooooO0OooooOooO", false, loader);
            renderYsmPlayer = playerRendererCls.getMethod("oOo0OO0O0o000OO0O000oo0o",
                    Player.class, float.class, float.class, PoseStack.class, MultiBufferSource.class, int.class);

            // WalkAnimationState fields (speedOld, speed, position) for smooth leg animation.
            try {
                for (Field f : WalkAnimationState.class.getDeclaredFields()) {
                    if (f.getType() != float.class) continue;
                    f.setAccessible(true);
                    if (f.getName().equals("speedOld")) walkSpeedOldField = f;
                    else if (f.getName().equals("speed")) walkSpeedField = f;
                    else if (f.getName().equals("position")) walkPosField = f;
                }
            } catch (Throwable ignored) {
                // Non-fatal: model still renders with idle/weapon pose.
            }

            available = true;
            LOG.info("[cs2ai] YSM 2.6.5 bridge initialized for Wedge custom model rendering");
            return true;
        } catch (Throwable ex) {
            LOG.warn("[cs2ai] YSM 2.6.5 bridge unavailable; Wedge will use built-in tactical skin + 3D gear", ex);
            available = false;
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static String resolveModelId(String targetName, long gameTick) throws ReflectiveOperationException {
        Map<String, Object> loaded = (Map<String, Object>) getLoadedModelsMap.invoke(null);
        if (loaded == null || loaded.isEmpty()) return null;
        int size = loaded.size();
        if (size != cachedCatalogSize) {
            cachedCatalogSize = size;
            resolvedIds.clear();
        }
        String cached = resolvedIds.get(targetName);
        if (cached != null && loaded.containsKey(cached)) return cached;
        if (gameTick - lastLookupTick < 20 && resolvedIds.containsKey(targetName)) return null;
        lastLookupTick = gameTick;

        Map<String, String> catalog = new HashMap<>(size * 2);
        for (var entry : loaded.entrySet()) {
            String id = entry.getKey();
            String display = id;
            try {
                Object val = entry.getValue();
                if (val != null) {
                    Object disp = getModelDisplayName.invoke(val, id);
                    if (disp instanceof String s && !s.isBlank()) display = s;
                }
            } catch (Throwable ignored) {
                // Keep raw key as display name.
            }
            catalog.put(id, display);
        }
        String matched = matchModelId(catalog, targetName);
        resolvedIds.put(targetName, matched);
        if (matched != null) {
            LOG.info("[cs2ai] Resolved YSM model '{}' -> '{}' (catalog size={})", targetName, matched, size);
        }
        return matched;
    }

    /**
     * Attempts to render the given bot (Wedge) using YSM 2.6.5.
     * Returns true if rendered via YSM, or false to fall back to native BotRenderer.
     */
    static boolean render(Vindicator bot, String targetModelName, float partialTick,
                          PoseStack pose, MultiBufferSource buffers, int packedLight) {
        if (targetModelName == null || targetModelName.isBlank() || !ensureInit()) return false;
        var level = Minecraft.getInstance().level;
        if (level == null) return false;
        try {
            if (!Boolean.TRUE.equals(isAvailableMethod.invoke(null))) return false;
            String modelId = resolveModelId(targetModelName, level.getGameTime());
            if (modelId == null) return false;

            Object renderer = getPlayerRenderer.invoke(null);
            if (renderer == null) return false;

            RemotePlayer proxy = syncProxy(bot, level, modelId);
            if (proxy == null) return false;

            Object modelData = ((Optional<?>) getModelDataOpt.invoke(null, proxy)).orElse(null);
            if (modelData == null || !Boolean.TRUE.equals(isModelReady.invoke(modelData))) {
                return false;
            }

            renderYsmPlayer.invoke(renderer, proxy, bot.getYRot(), partialTick, pose, buffers, packedLight);
            return true;
        } catch (Throwable ex) {
            faulted = true;
            proxies.clear();
            LOG.warn("[cs2ai] YSM render faulted for Wedge '{}'; falling back to native tactical renderer", targetModelName, ex);
            return false;
        }
    }

    private static RemotePlayer syncProxy(Vindicator bot, ClientLevel level, String modelId)
            throws ReflectiveOperationException {
        ProxyEntry entry = proxies.computeIfAbsent(bot.getUUID(), ignored -> new ProxyEntry());
        if (entry.player == null || entry.level != level) {
            entry.player = new ModelPlayer(level, bot.getUUID());
            entry.level = level;
            entry.boundModelId = "";
        }
        RemotePlayer p = entry.player;

        // Sync transforms, velocity, posture, hurt flash, swing, and TaCZ weapon in hands.
        p.setPosRaw(bot.getX(), bot.getY(), bot.getZ());
        p.xo = bot.xo;
        p.yo = bot.yo;
        p.zo = bot.zo;
        p.xOld = bot.xOld;
        p.yOld = bot.yOld;
        p.zOld = bot.zOld;
        p.setDeltaMovement(bot.getDeltaMovement());
        p.setOnGround(bot.onGround());

        p.setYRot(bot.getYRot());
        p.yRotO = bot.yRotO;
        p.setXRot(bot.getXRot());
        p.xRotO = bot.xRotO;
        p.yBodyRot = bot.yBodyRot;
        p.yBodyRotO = bot.yBodyRotO;
        p.yHeadRot = bot.yHeadRot;
        p.yHeadRotO = bot.yHeadRotO;

        p.tickCount = bot.tickCount;
        p.hurtTime = bot.hurtTime;
        p.hurtDuration = bot.hurtDuration;
        p.deathTime = bot.deathTime;
        p.setPose(bot.getPose());
        p.setShiftKeyDown(bot.isCrouching());
        p.setSprinting(bot.isSprinting());
        p.swinging = bot.swinging;
        p.swingTime = bot.swingTime;
        p.attackAnim = bot.attackAnim;
        p.oAttackAnim = bot.oAttackAnim;

        // Sync mainhand/offhand (TaCZ rifle) without vanilla armor so the YSM model isn't clipped by vanilla helmets.
        p.setItemInHand(InteractionHand.MAIN_HAND, bot.getMainHandItem());
        p.setItemInHand(InteractionHand.OFF_HAND, bot.getOffhandItem());
        for (var slot : RaidArmor.SLOTS) {
            if (!p.getItemBySlot(slot).isEmpty()) p.setItemSlot(slot, ItemStack.EMPTY);
        }

        if (walkSpeedOldField != null && walkSpeedField != null && walkPosField != null) {
            walkSpeedOldField.setFloat(p.walkAnimation, walkSpeedOldField.getFloat(bot.walkAnimation));
            walkSpeedField.setFloat(p.walkAnimation, walkSpeedField.getFloat(bot.walkAnimation));
            walkPosField.setFloat(p.walkAnimation, walkPosField.getFloat(bot.walkAnimation));
        }

        Object data = p.getData(modelAttachment);
        if (data == null) return null;
        if (!modelId.equals(entry.boundModelId)) {
            setModelAndTexture.invoke(data, modelId, "");
            entry.boundModelId = modelId;
        }
        return p;
    }
}
