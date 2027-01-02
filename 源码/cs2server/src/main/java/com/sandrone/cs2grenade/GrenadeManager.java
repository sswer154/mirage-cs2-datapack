/*
 * Decompiled with CFR 0.152.
 *
 * Could not load the following classes:
 *  net.minecraft.commands.CommandSourceStack
 *  net.minecraft.core.BlockPos
 *  net.minecraft.core.Holder
 *  net.minecraft.core.Position
 *  net.minecraft.core.Vec3i
 *  net.minecraft.core.component.DataComponents
 *  net.minecraft.core.particles.ParticleOptions
 *  net.minecraft.core.particles.ParticleTypes
 *  net.minecraft.network.protocol.Packet
 *  net.minecraft.network.protocol.game.ClientboundSoundPacket
 *  net.minecraft.network.protocol.game.ClientboundStopSoundPacket
 *  net.minecraft.resources.ResourceLocation
 *  net.minecraft.server.MinecraftServer
 *  net.minecraft.server.ServerScoreboard
 *  net.minecraft.server.level.ServerLevel
 *  net.minecraft.server.level.ServerPlayer
 *  net.minecraft.sounds.SoundEvent
 *  net.minecraft.sounds.SoundEvents
 *  net.minecraft.sounds.SoundSource
 *  net.minecraft.util.RandomSource
 *  net.minecraft.world.entity.Display$ItemDisplay
 *  net.minecraft.world.entity.Entity
 *  net.minecraft.world.entity.EntityType
 *  net.minecraft.world.entity.LivingEntity
 *  net.minecraft.world.entity.player.Player
 *  net.minecraft.world.item.ItemStack
 *  net.minecraft.world.item.Items
 *  net.minecraft.world.item.component.CustomData
 *  net.minecraft.world.item.component.CustomModelData
 *  net.minecraft.world.level.BlockGetter
 *  net.minecraft.world.level.ClipContext
 *  net.minecraft.world.level.ClipContext$Block
 *  net.minecraft.world.level.ClipContext$Fluid
 *  net.minecraft.world.level.ItemLike
 *  net.minecraft.world.level.Level
 *  net.minecraft.world.level.block.Blocks
 *  net.minecraft.world.level.block.state.BlockState
 *  net.minecraft.world.phys.AABB
 *  net.minecraft.world.phys.BlockHitResult
 *  net.minecraft.world.phys.HitResult$Type
 *  net.minecraft.world.phys.Vec3
 *  net.minecraft.world.phys.shapes.CollisionContext
 *  net.minecraft.world.scores.Objective
 *  net.minecraft.world.scores.ScoreHolder
 */
package com.sandrone.cs2grenade;

import com.sandrone.cs2grenade.Cs2Grenade;
import com.sandrone.cs2grenade.GrenadeLoader;
import com.sandrone.cs2grenade.GrenadeType;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.world.entity.projectile.Projectile;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Position;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import com.sandrone.cs2taczcompat.Arena;
import com.sandrone.cs2taczcompat.DoorRecovery;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ScoreHolder;

public final class GrenadeManager {
    // ChallengePerks adds/removes this transient modifier with its revive state.
    // Unlike the other PvE modes, the challenge does not tag the player as downed.
    private static final ResourceLocation CHALLENGE_DOWNED = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_downed");
    private static final ResourceLocation MEDIA_MASK_CHANNEL =
            ResourceLocation.fromNamespaceAndPath("phantom_projection", "media_control");
    private static final ResourceLocation FAIRPLAY_FLASH_CHANNEL =
            ResourceLocation.fromNamespaceAndPath("cs2fairplay", "observed_flash_v2");
    static final ResourceKey<DamageType> FIRE_DAMAGE_TYPE = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath("cs2", "fire"));
    private static final List<Grenade> ACTIVE = new ArrayList<Grenade>();
    private static final String GRENADE_TAG = "cs2_grenade_visual";
    private static MinecraftServer serverRef;
    private static final Map<java.util.UUID, PendingMask> PENDING_MASKS;
    private static int sweepTimer;
    private static boolean startupSweepPending;
    private static final Set<ResourceKey<Level>> DIRTY_ORPHAN_DIMS;
    private static boolean purgedAfterStart;
    private static final Map<UUID, Integer> DRAW_READY;
    private static final Map<UUID, PendingThrow> PENDING_THROW;
    private static final Map<UUID, GrenadeThrowAuthority.PinState> PIN_STATE = new HashMap<>();
    private static final Map<UUID, Integer> LAST_PIN_SEQUENCE = new HashMap<>();
    private static final Map<UUID, Integer> LAST_WORLD_INTERACT_TICK = new HashMap<>();
    private static final Map<UUID, HeldGrenade> LAST_HELD = new HashMap<>();
    private static final Set<UUID> PERSIST_DISPLAYS;
    private static final List<SmokeZone> SMOKE_ZONES;
    private static final int SMOKE_HISS_SLOTS = 32;
    private static final float SMOKE_HISS_VOLUME = 0.8f;
    // hiss.ogg 长 8 秒，按实际时间续播，避免同一颗烟的两段音效重叠。
    private static final long SMOKE_HISS_DURATION_MS = 8_000;
    private record SmokeVoice(int slot, long nextPlay, GrenadeAudioConfig.Profile profile) {}
    private static final Map<UUID, Map<SmokeZone, SmokeVoice>> SMOKE_HISS_LISTENERS = new HashMap<>();
    private static int smokeVolumeId;
    private static final List<FireZone> FIRE_ZONES;
    private static final Map<UUID, Integer> BURN_STEPS;
    /** 每个受害者的火区叠层，按各自停留时间结算，不跟火区建成时刻绑定。 */
    private static final Map<UUID, FireVictim> FIRE_VICTIMS = new HashMap<UUID, FireVictim>();
    /** 火区一跳的间隔（tick），对应 0.5 秒。 */
    private static final int FIRE_HIT_INTERVAL = 10;
    /** 离开火区超过这个 tick 数就清掉叠层，防止贴着边缘进出无限重置。 */
    private static final int FIRE_STAY_GRACE = 10;

    private GrenadeManager() {
    }

    private static boolean isGrenadeVisual(Entity e) {
        if (!(e instanceof Display.ItemDisplay)) {
            return false;
        }
        Display.ItemDisplay d = (Display.ItemDisplay)e;
        ItemStack stack = d.getSlot(0).get();
        if (stack.isEmpty()) {
            return false;
        }
        CustomModelData cmd = (CustomModelData)stack.get(DataComponents.CUSTOM_MODEL_DATA);
        return cmd != null && (cmd.value() == 722001 || cmd.value() == 722002 || cmd.value() == 722003 || cmd.value() == 722004);
    }

    public static void cleanupOrphans(MinecraftServer server) {
        serverRef = server;
        PENDING_MASKS.clear();
        int entities = 0;
        int fires = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity e : level.getAllEntities()) {
                if (GrenadeManager.isOrphanVisual(e)) {
                    e.discard();
                    ++entities;
                }
            }
            fires += GrenadeManager.cleanupTrackedFire(level);
        }
        if (entities > 0 || fires > 0) {
            Cs2Grenade.LOGGER.info("[cs2] 启动清理残留投掷物实体 {} 个、火方块 {} 个", entities, fires);
        }
    }

    /**
     * 区块加载时清理上一局残留。重启后区块往往还没加载，只靠 getAllEntities 会漏；
     * 这里按标签即时清掉，且不会误删仍在 ACTIVE / 烟区 / 持久展示里的对象。
     */
    public static void cleanupChunk(ServerLevel level, LevelChunk chunk) {
        int entities = 0;
        AABB chunkBounds = new AABB(
                chunk.getPos().getMinBlockX(),
                level.getMinBuildHeight(),
                chunk.getPos().getMinBlockZ(),
                chunk.getPos().getMaxBlockX() + 1,
                level.getMaxBuildHeight(),
                chunk.getPos().getMaxBlockZ() + 1);
        for (Entity e : level.getEntitiesOfClass(Entity.class, chunkBounds)) {
            if (!e.isRemoved() && GrenadeManager.isOrphanVisual(e)) {
                e.discard();
                ++entities;
            }
        }
        int fires = 0;
        FireBlockTracker tracker = FireBlockTracker.get(level);
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        for (long packed : tracker.snapshot()) {
            BlockPos pos = BlockPos.of(packed);
            if ((pos.getX() >> 4) != chunkX || (pos.getZ() >> 4) != chunkZ) continue;
            if (level.getBlockState(pos).is(Blocks.FIRE)) {
                level.removeBlock(pos, false);
                ++fires;
            }
            tracker.remove(pos);
        }
        if (entities > 0 || fires > 0) {
            Cs2Grenade.debug("区块清理残留投掷物实体 {} 个、火方块 {} 个", entities, fires);
        }
    }

    private static boolean isOrphanVisual(Entity e) {
        if (e.isRemoved()) {
            return false;
        }
        if (e.getTags().contains(GRENADE_TAG) || GrenadeManager.isGrenadeVisual(e)) {
            for (Grenade g : ACTIVE) {
                if (g.display == e) return false;
            }
            return !PERSIST_DISPLAYS.contains(e.getUUID());
        }
        if (e.getTags().contains("cs2_smoke_canister")) {
            for (SmokeZone z : SMOKE_ZONES) {
                if (z.display == e) return false;
            }
            return true;
        }
        if (e.getTags().contains("cs2_smoke_card")) return true; // pre-voxel saves
        return false;
    }

    private static int cleanupTrackedFire(ServerLevel level) {
        FireBlockTracker tracker = FireBlockTracker.get(level);
        int removed = 0;
        for (long packed : tracker.snapshot()) {
            BlockPos pos = BlockPos.of(packed);
            if (level.getBlockState(pos).is(Blocks.FIRE)) {
                level.removeBlock(pos, false);
                ++removed;
            }
            tracker.remove(pos);
        }
        return removed;
    }

    public static boolean throwGrenade(Player player, ItemStack stack, int heldTicks) {
        return throwGrenade(player, stack, heldTicks,
                player.isShiftKeyDown() ? GrenadeThrowPayload.ThrowStrength.LOW : GrenadeThrowPayload.ThrowStrength.HIGH);
    }

    public static boolean throwGrenade(Player player, ItemStack stack, int heldTicks,
                                       GrenadeThrowPayload.ThrowStrength strength) {
        Level level = player.level();
        if (!(level instanceof ServerLevel)) {
            return false;
        }
        ServerLevel level2 = (ServerLevel)level;
        CustomData data = (CustomData)stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || !data.contains("cs2_util")) {
            return false;
        }
        var tags = data.copyTag();
        boolean raid = RaidGrenades.participant(player);
        if (tags.getBoolean("cs2_raid") && !raid) return false;
        String kind = tags.getString("cs2_util");
        ResourceLocation typeId = kind.contains(":") ? ResourceLocation.parse((String)kind) : ResourceLocation.fromNamespaceAndPath((String)"cs2", (String)kind);
        if (raid && "cs2:he_impact".equals(typeId.toString())) {
            typeId = ResourceLocation.fromNamespaceAndPath("cs2", "impact");
        }
        boolean exclusive = RaidGrenadeRules.exclusive(typeId.toString());
        if (exclusive && !raid) return false;
        GrenadeLoader.ensureLoaded(player.getServer());
        GrenadeType type = GrenadeLoader.get(typeId);
        if (exclusive && (type == null || !type.id().getPath().equals(type.effect()))) return false;
        if (type == null) {
            Cs2Grenade.LOGGER.warn("\u6ca1\u6709\u627e\u5230\u6295\u63b7\u7269\u914d\u7f6e {}\uff0c\u6309\u9ed8\u8ba4\u53c2\u6570\u6295\u51fa", (Object)typeId);
            type = GrenadeType.fallback(typeId);
        }
        Vec3 look = player.getLookAngle();
        double speed = throwSpeed(type, strength);
        // Include the first 0.4 blocks in collision detection for a point-blank impact.
        Vec3 pos = raid && "impact".equals(type.effect()) ? player.getEyePosition()
                : player.getEyePosition().add(look.scale(0.4));
        Vec3 velocity = look.scale(speed).add(player.getDeltaMovement().scale(type.inheritVelocity()));
        int fuse = throwFuse(type, heldTicks);
        var launch = new PracticeGrenadeReplay.Launch(level2, pos, velocity, fuse, type);
        if (!spawnGrenade(player, launch)) return false;

        consumeThrow(stack, player.isCreative());
        if (player instanceof ServerPlayer thrower) {
            if (!raid) PracticeGrenadeReplay.remember(thrower, launch);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new GrenadeThrownEvent(thrower, type.id(), "flash".equals(type.effect())));
        }
        return true;
    }

    public static double throwSpeed(GrenadeType type, boolean lowThrow) {
        return throwSpeed(type, lowThrow
                ? GrenadeThrowPayload.ThrowStrength.LOW
                : GrenadeThrowPayload.ThrowStrength.HIGH);
    }

    public static double throwSpeed(GrenadeType type, GrenadeThrowPayload.ThrowStrength strength) {
        return type.speed() * GrenadeThrowAuthority.speedMultiplier(type, strength);
    }

    public static int throwFuse(GrenadeType type, int heldTicks) {
        return Math.max(20, type.fuse() - heldTicks);
    }

    public static ResourceLocation utilityGrenadeId(ItemStack stack) {
        String kind = utilOf(stack);
        if (kind == null || SurgeryKit.profileOf(stack) != null) return null;
        return ResourceLocation.tryParse(kind.contains(":") ? kind : "cs2:" + kind);
    }

    private static void consumeThrow(ItemStack stack, boolean creative) {
        if (!creative) stack.shrink(1);
    }

    public static boolean throwBotGrenade(LivingEntity bot, ItemStack stack, int heldTicks, boolean lowThrow) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null && data.contains("cs2_raid") && !RaidGrenades.participant(bot)) return false;
        ResourceLocation id = utilityGrenadeId(stack);
        if (id == null || !throwBotGrenade(bot, id, heldTicks, lowThrow)) return false;
        consumeThrow(stack, false);
        return true;
    }

    public static boolean throwBotGrenade(LivingEntity bot, ResourceLocation grenadeId) {
        return throwBotGrenade(bot, grenadeId, 0, bot.isShiftKeyDown());
    }

    public static boolean throwBotGrenade(LivingEntity bot, ResourceLocation grenadeId, int heldTicks, boolean lowThrow) {
        if (!(bot.level() instanceof ServerLevel level) || !bot.getTags().contains("cs2_training_bot")) return false;
        GrenadeLoader.ensureLoaded(level.getServer());
        var type = GrenadeLoader.get(grenadeId);
        if (type == null || !RaidGrenadeRules.botAllowed(RaidGrenades.participant(bot),
                grenadeId.toString(), type.effect())) return false;
        var look = bot.getLookAngle();
        var origin = bot.getEyePosition().add(look.scale(.4));
        var velocity = look.scale(throwSpeed(type, lowThrow)).add(bot.getDeltaMovement().scale(type.inheritVelocity()));
        return spawnGrenade(bot, new PracticeGrenadeReplay.Launch(level, origin, velocity, throwFuse(type, heldTicks), type));
    }

    static boolean spawnGrenade(LivingEntity player, PracticeGrenadeReplay.Launch launch) {
        var level = launch.level();
        var pos = launch.origin();
        var type = launch.type();
        boolean raid = RaidGrenades.participant(player);
        if (RaidGrenadeRules.exclusive(type.id().toString()) && !raid) return false;
        if (raid && "impact".equals(type.effect()) && !(player instanceof Player)) return false;
        ItemStack model = new ItemStack(Items.SNOWBALL);
        model.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(type.displayCmd() > 0 ? type.displayCmd() : type.modelCmd()));
        Display.ItemDisplay display = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, level);
        display.setPos(pos.x, pos.y + type.renderOffsetY(), pos.z);
        display.getSlot(0).set(model);
        display.addTag(GRENADE_TAG);
        if (!level.addFreshEntity(display)) return false;
        markOrphanDirty(level);

        Grenade grenade = new Grenade(display, level, player, launch.velocity(), launch.fuse(), type);
        if (raid) grenade.lastPos = pos; // the display offset is visual only
        ACTIVE.add(grenade);
        level.sendParticles(ParticleTypes.SMOKE, pos.x, pos.y, pos.z, 2, 0.05, 0.05, 0.05, 0.01);
        return true;
    }

    /** 耳鸣：每个玩家一条，时长跟着黑屏走。 */
    private record Ring(int holdEnd, int fadeTicks, int nextTick, float volume, int fadeSec, ResourceLocation type, float gain) {
    }

    private static final java.util.Map<java.util.UUID, Ring> RING_STATE = new java.util.HashMap<>();

    private static void tickRings() {
        if (RING_STATE.isEmpty() || serverRef == null) {
            return;
        }
        int now = serverRef.getTickCount();
        var it = RING_STATE.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var player = serverRef.getPlayerList().getPlayer(e.getKey());
            if (player == null || player.isSpectator()) {
                if (player != null) stopRingSounds(player);
                it.remove();
                continue;
            }
            Ring r = e.getValue();
            var audio = GrenadeAudioConfig.get("flash_ring", r.type());
            if (!audio.enabled() || audio.gain() == 0) {
                stopRingSounds(player);
                it.remove();
                continue;
            }
            int end = r.holdEnd() + r.fadeTicks();
            if (now >= end) {
                Cs2Grenade.debug("耳鸣结束，停止播放 fadeSec={}", r.fadeSec());
                // 淡出素材可能比黑屏长，结束时要主动停掉，否则会一直响
                player4Stop(serverRef, e.getKey(), "flash.ring_long");
                if (r.fadeSec() > 0) {
                    player4Stop(serverRef, e.getKey(), "flash.ring_fade_" + r.fadeSec());
                }
                it.remove();
                continue;
            }
            if (now < r.nextTick()) {
                continue;
            }
            if (r.gain() != audio.gain()) {
                if (r.nextTick() != 0) stopRingSounds(player);
                r = new Ring(r.holdEnd(), r.fadeTicks(), 0, r.volume(), 0, r.type(), audio.gain());
                e.setValue(r);
            }
            boolean fading = now >= r.holdEnd();
            float fade = 1.0f;
            if (fading && r.fadeTicks() > 0) {
                fade = Math.max(0.0f, 1.0f - (now - r.holdEnd()) / (float) r.fadeTicks());
            }
            if (!fading) {
                if (r.nextTick() == 0) {
                    // 保持段：一整段 10 秒素材，不循环，没有接缝
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundEntityPacket(
                            net.minecraft.core.Holder.direct(SoundEvent.createVariableRangeEvent(
                                    ResourceLocation.fromNamespaceAndPath("cs2", "flash.ring_long"))),
                            SoundSource.PLAYERS, player,
                            r.volume() * audio.gain() * 0.5f, 1.0f, net.minecraft.util.RandomSource.create().nextLong()));
                    // 下一次唤醒点设在保持段结束，那一步才切进淡出
                    e.setValue(new Ring(r.holdEnd(), r.fadeTicks(), r.holdEnd(), r.volume(), 0, r.type(), r.gain()));
                }
            } else {
                if (r.nextTick() != -2) {
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundStopSoundPacket(
                            ResourceLocation.fromNamespaceAndPath("cs2", "flash.ring_long"), SoundSource.PLAYERS));
                    int sec = Math.max(1, Math.min(5, Math.round(r.fadeTicks() / 20.0f)));
                    Cs2Grenade.debug("耳鸣进入淡出: fadeTicks={} 使用{}秒档", r.fadeTicks(), sec);
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundEntityPacket(
                            net.minecraft.core.Holder.direct(SoundEvent.createVariableRangeEvent(
                                    ResourceLocation.fromNamespaceAndPath("cs2", "flash.ring_fade_" + sec))),
                            SoundSource.PLAYERS, player,
                            r.volume() * audio.gain() * 0.5f, 1.0f, net.minecraft.util.RandomSource.create().nextLong()));
                    e.setValue(new Ring(r.holdEnd(), r.fadeTicks(), -2, r.volume(), sec, r.type(), r.gain()));
                }
            }
        }
    }

    /** 停掉该玩家身上可能残留的所有耳鸣声实例，避免多颗闪光叠成一条噪音。 */
    private static void stopRingSounds(ServerPlayer player) {
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundStopSoundPacket(
                ResourceLocation.fromNamespaceAndPath("cs2", "flash.ring_long"), SoundSource.PLAYERS));
        for (int sec = 1; sec <= 5; sec++) {
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundStopSoundPacket(
                    ResourceLocation.fromNamespaceAndPath("cs2", "flash.ring_fade_" + sec), SoundSource.PLAYERS));
        }
    }

    private static void player4Stop(MinecraftServer server, java.util.UUID uuid, String id) {
        var pl = server.getPlayerList().getPlayer(uuid);
        if (pl == null || pl.connection == null) {
            return;
        }
        pl.connection.send(new net.minecraft.network.protocol.game.ClientboundStopSoundPacket(
                ResourceLocation.fromNamespaceAndPath("cs2", id), SoundSource.PLAYERS));
    }

    static void clearMaskOnReturn(ServerPlayer player) {
        PENDING_MASKS.computeIfPresent(player.getUUID(), (id, mask) -> mask.clearNow());
    }

    /** Authoritative visual timeline for a currently alive player. */
    public record FlashView(int color, int alpha, int holdEnd, int fadeTicks, long fadeStarted) {}

    public static FlashView currentFlash(ServerPlayer player) {
        var mask = PENDING_MASKS.get(player.getUUID());
        if (mask == null || mask.immediate() || !canReceiveFlash(player)
                || player.connection == null
                || !(usesFairPlayFlash(player)
                || GrenadeSoundPayload.supports(player, MEDIA_MASK_CHANNEL))) {
            return null;
        }
        return mask.view();
    }

    private static void processMasks() {
        if (PENDING_MASKS.isEmpty() || serverRef == null) return;
        int now = serverRef.getTickCount();
        long nowMillis = Util.getMillis();
        var pending = PENDING_MASKS.entrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            var player = serverRef.getPlayerList().getPlayer(entry.getKey());
            // An offline player cannot receive the clear command. Keep it until they return.
            if (player == null || player.connection == null) continue;
            var mask = entry.getValue();
            boolean clearNow = mask.immediate() || !canReceiveFlash(player);
            if (clearNow) {
                setFlashMask(player, mask.color(), 0, 0);
                pending.remove();
            } else if (mask.view().fadeStarted() >= 0) {
                if (nowMillis - mask.view().fadeStarted() >= mask.view().fadeTicks() * 50L) pending.remove();
            } else if (now >= mask.view().holdEnd()) {
                setFlashMask(player, mask.color(), 0, mask.view().fadeTicks());
                entry.setValue(mask.beginFade(nowMillis));
            }
        }
    }

    private static void setFlashMask(ServerPlayer player, String color, int alpha, int transition) {
        if (usesFairPlayFlash(player)) return;
        var source = player.createCommandSourceStack().withPermission(4).withSuppressedOutput();
        player.getServer().getCommands().performPrefixedCommand(source,
                "media mask " + color + " " + alpha + " " + transition + " @s");
    }

    private static boolean canReceiveFlash(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator()) return false;
        if (RaidGrenades.participant(player)) return true;
        var board = player.getScoreboard();
        var phase = board.getObjective("cs2_state");
        var state = phase == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#state"), phase);
        if (state == null || state.value() != 8) return inMatch(player);
        var deathmatch = board.getObjective("cs2_dm");
        var membership = deathmatch == null ? null : board.getPlayerScoreInfo(player, deathmatch);
        return membership != null && membership.value() == 1;
    }

    private static boolean usesFairPlayFlash(ServerPlayer player) {
        return GrenadeSoundPayload.supports(player, FAIRPLAY_FLASH_CHANNEL);
    }

    static void tick(boolean paused) {
        tickRings();
        GrenadeManager.processMasks();
        GrenadeManager.tickSmoke();
        GrenadeManager.tickSmokeHiss(paused, Util.getMillis());
        GrenadeManager.tickFires();
        TeargasCloud.tick(serverRef, SMOKE_ZONES);
        if (++sweepTimer >= 80) {
            sweepTimer = 0;
            if (shouldRunSweep(startupSweepPending, !ACTIVE.isEmpty(), !SMOKE_ZONES.isEmpty(),
                    !DIRTY_ORPHAN_DIMS.isEmpty())) {
                GrenadeManager.sweepOrphans();
            }
        }
        if (ACTIVE.isEmpty()) {
            return;
        }
        // A death callback may end the raid while a blast is being resolved.
        for (var g : List.copyOf(ACTIVE)) {
            if (g.fuse > 0) GrenadeManager.step(g);
        }
        ACTIVE.removeIf(g -> g.fuse <= 0);
    }

    public record BotThreat(UUID id, Vec3 position, int ticks, boolean flash,
                            Vec3 projectile, double radius, boolean audible) {}

    private static Vec3 bouncedVelocity(Vec3 velocity, Vec3 normal, double vn, GrenadeType type) {
        Vec3 normalPart = normal.scale(vn);
        Vec3 tangentPart = velocity.subtract(normalPart);
        boolean floorHit = normal.y > 0.7;
        double restitution = floorHit ? type.bounce() : type.bounceWall();
        double friction = floorHit ? BOUNCE_FRICTION_GROUND : BOUNCE_FRICTION_WALL;
        Vec3 bounced = tangentPart.scale(friction).subtract(normalPart.scale(restitution));
        // 反弹后竖直速度已经很小就直接压实，避免贴在地面上每 tick 抖一下
        if (floorHit && Math.abs(bounced.y) < BOUNCE_MIN_VERTICAL) {
            bounced = new Vec3(bounced.x, 0.0, bounced.z);
        }
        return bounced;
    }

    /** Predict a delayed raid throw without spawning entities, sounds or loading chunks. */
    public static Vec3 raidDetonation(ServerLevel level, LivingEntity thrower, GrenadeType type,
                                      Vec3 pos, Vec3 velocity, int fuse) {
        if (fuse <= 0 || fuse > 120) return null;
        for (int i = 0; i < fuse; i++) {
            velocity = velocity.add(0, -type.gravity(), 0).scale(type.drag());
            var next = pos.add(velocity);
            if (!level.hasChunkAt(BlockPos.containing(next))) return null;
            var hit = level.clip(new ClipContext(pos, next, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, thrower));
            if (hit.getType() == HitResult.Type.BLOCK) {
                var normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                velocity = bouncedVelocity(velocity, normal, velocity.dot(normal), type);
                next = hit.getLocation().add(normal.scale(.02));
            }
            pos = next;
            if (Math.abs(velocity.y) < BOUNCE_MIN_VERTICAL && hasSupportBelow(level, pos, false)) {
                velocity = velocity.multiply(GROUND_ROLL_FRICTION, 1, GROUND_ROLL_FRICTION);
                if (velocity.lengthSqr() < 1e-7) break;
            }
        }
        return pos;
    }

    /** Dimension-local delayed HE and flash warnings. Impact and gas have no evade cue. */
    public static List<BotThreat> raidThreats(ServerLevel level) {
        if (ACTIVE.isEmpty()) return List.of();
        var result = new ArrayList<BotThreat>();
        for (var grenade : ACTIVE) {
            if (!grenade.raid || grenade.level != level || grenade.fuse <= 0
                    || grenade.display.isRemoved()) continue;
            boolean flash = "flash".equals(grenade.type.effect());
            if (!flash && !"he".equals(grenade.type.effect())) continue;
            if (!RaidGrenadeRules.warn(grenade.thrower instanceof Player, grenade.age, grenade.bounces)) continue;
            result.add(new BotThreat(grenade.display.getUUID(), botImpactPoint(grenade), grenade.fuse,
                    flash, grenade.lastPos, flash ? Math.clamp(grenade.type.radius(), 6, 14) : RaidGrenadeRules.WARNING_RADIUS,
                    level.getServer().getTickCount() - grenade.lastSoundTick <= 12));
        }
        return List.copyOf(result);
    }

    public static ItemStack raidItem(String kind, int count) {
        return RaidGrenades.item(kind, count);
    }

    public static boolean inTeargas(LivingEntity entity) {
        return TeargasCloud.affects(entity, SMOKE_ZONES);
    }

    /** Clear this raid's projectiles and tear gas without touching legacy match state. */
    public static void clearRaid(ServerLevel level) {
        clearRaid(level, false);
    }

    public static void clearTerminal(ServerLevel level) {
        clearRaid(level, true);
        terminalListener = null;
    }

    private static boolean terminal(ServerLevel level, java.util.UUID id) {
        var owner = level.getServer() == null ? null : level.getServer().getPlayerList().getPlayer(id);
        return owner != null && owner.getTags().contains("cs2_terminal");
    }

    private static void clearRaid(ServerLevel level, boolean terminal) {
        TeargasCloud.clear(level, terminal);
        SMOKE_ZONES.removeIf(zone -> {
            if (!zone.raid || zone.level != level || zone.terminal != terminal) return false;
            removeSmoke(zone);
            return true;
        });
        ACTIVE.removeIf(grenade -> {
            if (!grenade.raid || grenade.level != level || grenade.terminal != terminal) return false;
            grenade.fuse = 0;
            grenade.display.discard();
            return true;
        });
        PENDING_THROW.entrySet().removeIf(entry -> entry.getValue().raidLevel() == level
                && terminal(level, entry.getKey()) == terminal);
        var pinIt = PIN_STATE.entrySet().iterator();
        while (pinIt.hasNext()) {
            var entry = pinIt.next();
            var pin = entry.getValue();
            if (pin.raidScope == level && terminal(level, entry.getKey()) == terminal) {
                ServerPlayer owner = level.getServer() == null ? null
                        : level.getServer().getPlayerList().getPlayer(entry.getKey());
                if (owner != null) {
                    GrenadeThrowPayload.sendCancel(owner, pin.seq, pin.slot);
                    resyncThrowInventory(owner);
                }
                pinIt.remove();
            }
        }
    }

    public static BotThreat nearbyBotThreat(ServerLevel level, Vec3 observer) {
        BotThreat closest = null;
        double closestDistance = Double.POSITIVE_INFINITY;
        for (var grenade : ACTIVE) {
            if (grenade.raid || grenade.level != level || grenade.display.isRemoved() || grenade.fuse <= 0) continue;
            boolean flash = "flash".equals(grenade.type.effect());
            if (!flash && !"he".equals(grenade.type.effect()) && !"fire".equals(grenade.type.effect()) && !"impact".equals(grenade.type.effect())) continue;
            var projectile = grenade.display.position();
            var point = botImpactPoint(grenade);
            double distance = point.distanceToSqr(observer);
            double radius = flash ? Math.clamp(grenade.type.radius(), 6, 14)
                    : Math.clamp(grenade.type.radius() + 1.5, 4, 12);
            if (distance <= radius * radius && distance < closestDistance) {
                closestDistance = distance;
                boolean audible = level.getServer().getTickCount() - grenade.lastSoundTick <= 12
                        && projectile.distanceToSqr(observer) <= 64;
                closest = new BotThreat(grenade.display.getUUID(), point, grenade.fuse, flash, projectile, radius, audible);
            }
        }
        return closest;
    }

    private static Vec3 botImpactPoint(Grenade grenade) {
        int now = grenade.level.getServer().getTickCount();
        if (grenade.botImpactTick == now) return grenade.botImpact;
        var position = grenade.raid ? grenade.lastPos : grenade.display.position();
        var velocity = grenade.vel;
        if (grenade.raid && "flash".equals(grenade.type.effect())) {
            var flash = raidDetonation(grenade.level, grenade.thrower, grenade.type, position, velocity, grenade.fuse);
            grenade.botImpactTick = now;
            return grenade.botImpact = flash == null ? position : flash;
        }
        if (grenade.raid) velocity = velocity.add(0, -grenade.type.gravity(), 0).scale(grenade.type.drag());
        for (int ticks = 0; ticks < Math.min(grenade.fuse, 16); ticks++) {
            if (velocity.lengthSqr() < .0025) break;
            var next = position.add(velocity);
            if (!grenade.level.hasChunkAt(BlockPos.containing(next))) break;
            var collision = grenade.level.clip(new ClipContext(position, next, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, grenade.thrower));
            if (collision.getType() != HitResult.Type.MISS) {
                position = collision.getLocation();
                break;
            }
            position = next;
            velocity = velocity.add(0, -grenade.type.gravity(), 0).scale(grenade.type.drag());
        }
        grenade.botImpactTick = now;
        grenade.botImpact = position;
        return position;
    }

    private static String utilOf(ItemStack stack) {
        CustomData data = (CustomData)stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        String util = data.copyTag().getString("cs2_util");
        return util.isEmpty() ? null : util;
    }

    private static ResourceLocation grenadeAudioType(String item) {
        return item == null ? null : ResourceLocation.tryParse(item.contains(":") ? item : "cs2:" + item);
    }

    static void markWorldInteract(ServerPlayer player) {
        int now = serverRef != null ? serverRef.getTickCount()
                : (player.getServer() == null ? 0 : player.getServer().getTickCount());
        LAST_WORLD_INTERACT_TICK.put(player.getUUID(), now);
    }

    private static boolean canPinOrThrow(ServerPlayer player, int slot) {
        if (!player.isAlive() || player.isDeadOrDying() || player.isSpectator()
                || player.containerMenu != player.inventoryMenu) {
            return false;
        }
        var movement = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        if (GrenadeThrowAuthority.isDowned(player.getTags())
                || movement != null && movement.hasModifier(CHALLENGE_DOWNED)) {
            return false;
        }
        if (C4Plant.isChanneling(player) || C4Defuse.isChanneling(player)
                || SurgeryKit.isChanneling(player.getUUID())) {
            return false;
        }
        if (slot < 0 || slot > 8 || player.getInventory().selected != slot) {
            return false;
        }
        ItemStack stack = player.getMainHandItem();
        if (!stack.is(Items.SNOWBALL) || SurgeryKit.isMedical(stack) || SurgeryKit.profileOf(stack) != null) {
            return false;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || data.contains("cs2_bomb") || !data.contains("cs2_util")) {
            return false;
        }
        var tags = data.copyTag();
        String kind = tags.getString("cs2_util");
        if (kind.isEmpty()) {
            return false;
        }
        boolean raid = RaidGrenades.participant(player);
        if (tags.getBoolean("cs2_raid") && !raid) {
            return false;
        }
        ResourceLocation typeId = kind.contains(":")
                ? ResourceLocation.tryParse(kind)
                : ResourceLocation.tryParse("cs2:" + kind);
        if (typeId == null) {
            return false;
        }
        if (raid && "cs2:he_impact".equals(typeId.toString())) {
            typeId = ResourceLocation.fromNamespaceAndPath("cs2", "impact");
        }
        boolean exclusive = RaidGrenadeRules.exclusive(typeId.toString());
        if (exclusive && !raid) {
            return false;
        }
        GrenadeLoader.ensureLoaded(player.getServer());
        GrenadeType type = GrenadeLoader.get(typeId);
        if (type == null) {
            return false;
        }
        return !exclusive || type.id().getPath().equals(type.effect());
    }

    private static boolean validPin(ServerPlayer player, GrenadeThrowAuthority.PinState pin) {
        return canPinOrThrow(player, pin.slot)
                && java.util.Objects.equals(pin.itemData, player.getMainHandItem().get(DataComponents.CUSTOM_DATA));
    }

    static void onThrowPayload(ServerPlayer player, GrenadeThrowPayload payload) {
        int now = serverRef != null ? serverRef.getTickCount()
                : (player.getServer() == null ? 0 : player.getServer().getTickCount());
        ServerLevel raidScope = RaidGrenades.participant(player) ? player.serverLevel() : null;
        String held = utilOf(player.getMainHandItem());
        switch (payload.action()) {
            case PIN_START -> {
                if (!GrenadeThrowAuthority.fresh(payload.seq(), LAST_PIN_SEQUENCE.get(player.getUUID()))) return;
                if (!canPinOrThrow(player, payload.slot())) {
                    GrenadeThrowPayload.sendCancel(player, payload.seq(), payload.slot());
                    return;
                }
                observeDraw(player, held, now);
                if (payload.strength() == GrenadeThrowPayload.ThrowStrength.LOW) {
                    if (GrenadeThrowAuthority.worldInteractRecent(LAST_WORLD_INTERACT_TICK.get(player.getUUID()), now)) {
                        GrenadeThrowPayload.sendCancel(player, payload.seq(), payload.slot());
                        return;
                    }
                    if (player.isShiftKeyDown() && C4Defuse.tryStartByAim(player)) {
                        GrenadeThrowPayload.sendCancel(player, payload.seq(), payload.slot());
                        return;
                    }
                }
                var start = GrenadeThrowAuthority.tryStart(
                        PIN_STATE.get(player.getUUID()),
                        PENDING_THROW.containsKey(player.getUUID()),
                        true,
                        now,
                        DRAW_READY.get(player.getUUID()),
                        payload.seq(),
                        payload.slot(),
                        held,
                        raidScope);
                if (!start.accepted()) {
                    GrenadeThrowPayload.sendCancel(player, payload.seq(), payload.slot());
                    return;
                }
                start.pin().itemData = player.getMainHandItem().get(DataComponents.CUSTOM_DATA);
                LAST_PIN_SEQUENCE.put(player.getUUID(), payload.seq());
                PIN_STATE.put(player.getUUID(), start.pin());
                GrenadeAudio.burst(player.serverLevel(), player.position(),
                        GrenadeAudioConfig.get("pin", grenadeAudioType(held)), .7f, 1f, "grenade.pin");
            }
            case RELEASE -> {
                var pin = PIN_STATE.get(player.getUUID());
                boolean eligible = pin != null && validPin(player, pin) && pin.slot == payload.slot();
                var res = GrenadeThrowAuthority.handleRelease(
                        pin, eligible, now, payload.seq(), payload.slot(), held, raidScope, payload.strength());
                switch (res.kind()) {
                    case IGNORE, QUEUED -> {
                    }
                    case INVALID_CANCEL -> {
                        PIN_STATE.remove(player.getUUID());
                        GrenadeThrowPayload.sendCancel(player, pin.seq, pin.slot);
                        resyncThrowInventory(player);
                    }
                    case THROW_NOW -> {
                        PIN_STATE.remove(player.getUUID());
                        executePinThrow(player, res.strength(), grenadeAudioType(held));
                    }
                }
            }
            case CANCEL -> {
                var pin = PIN_STATE.get(player.getUUID());
                if (GrenadeThrowAuthority.matchesCancel(pin, payload.seq())) {
                    PIN_STATE.remove(player.getUUID());
                    resyncThrowInventory(player);
                }
            }
        }
    }

    private static void executePinThrow(ServerPlayer player, GrenadeThrowPayload.ThrowStrength strength,
                                        ResourceLocation type) {
        if (GrenadeManager.throwGrenade((Player)player, player.getMainHandItem(), 0, strength)) {
            int pick = 1 + ThreadLocalRandom.current().nextInt(3);
            GrenadeAudio.burst(player.serverLevel(), player.position(),
                    GrenadeAudioConfig.get("fuse", type), .55f, 1f, "grenade.fuze_" + pick);
        }
        resyncThrowInventory(player);
    }

    static void cancelPin(ServerPlayer player) {
        PENDING_THROW.remove(player.getUUID());
        var pin = PIN_STATE.remove(player.getUUID());
        if (pin != null) {
            GrenadeThrowPayload.sendCancel(player, pin.seq, pin.slot);
            resyncThrowInventory(player);
        }
    }

    static void onLogout(ServerPlayer player) {
        UUID id = player.getUUID();
        PIN_STATE.remove(id);
        PENDING_THROW.remove(id);
        DRAW_READY.remove(id);
        LAST_HELD.remove(id);
        LAST_PIN_SEQUENCE.remove(id);
        LAST_WORLD_INTERACT_TICK.remove(id);
    }

    private record HeldGrenade(String util, int slot) {}

    // A selected-slot packet and the pin request may arrive before ServerTick.Post.
    // The tick and both input paths must observe the same draw, exactly once.
    private static ResourceLocation observeDraw(ServerPlayer player, String held, int now) {
        UUID id = player.getUUID();
        HeldGrenade last = LAST_HELD.get(id);
        ResourceLocation type = grenadeAudioType(held);
        if (type == null || GrenadeLoader.get(type) == null) {
            if (last != null) {
                LAST_HELD.remove(id);
                DRAW_READY.remove(id);
            }
            return null;
        }
        int slot = player.getInventory().selected;
        if (last == null || slot != last.slot() || !held.equals(last.util())) {
            LAST_HELD.put(id, new HeldGrenade(held, slot));
            DRAW_READY.put(id, now + 10);
            player.getCooldowns().addCooldown(player.getMainHandItem().getItem(), 10);
            GrenadeAudio.burst(player.serverLevel(), player.position(), GrenadeAudioConfig.get("draw", type), .6f, 1f, "grenade.draw");
        }
        return type;
    }

    public static void playerTick(ServerPlayer player, int now) {
        String held = GrenadeManager.utilOf(player.getMainHandItem());
        ResourceLocation type = observeDraw(player, held, now);
        var pin = PIN_STATE.get(player.getUUID());
        if (pin != null) {
            boolean eligible = validPin(player, pin);
            ServerLevel raidScope = RaidGrenades.participant(player) ? player.serverLevel() : null;
            var tr = GrenadeThrowAuthority.tickPin(pin, eligible, now, player.getInventory().selected, held, raidScope);
            switch (tr.kind()) {
                case NONE, KEEP -> {
                }
                case CANCEL -> {
                    PIN_STATE.remove(player.getUUID());
                    GrenadeThrowPayload.sendCancel(player, pin.seq, pin.slot);
                    resyncThrowInventory(player);
                }
                case THROW -> {
                    PIN_STATE.remove(player.getUUID());
                    executePinThrow(player, tr.strength(), type);
                }
            }
        }
        PendingThrow pt = PENDING_THROW.get(player.getUUID());
        if (pt == null) {
            return;
        }
        if (type == null || !canPinOrThrow(player, pt.slot()) || !pt.util().equals(held)
                || !java.util.Objects.equals(pt.data(), player.getMainHandItem().get(DataComponents.CUSTOM_DATA))
                || pt.raidLevel() != (RaidGrenades.participant(player) ? player.serverLevel() : null)) {
            PENDING_THROW.remove(player.getUUID());
            resyncThrowInventory(player);
            return;
        }
        if (now < pt.endTick()) {
            return;
        }
        PENDING_THROW.remove(player.getUUID());
        if (GrenadeManager.throwGrenade((Player)player, player.getMainHandItem(), 0)) {
            int pick = 1 + ThreadLocalRandom.current().nextInt(3);
            GrenadeAudio.burst(player.serverLevel(), player.position(), GrenadeAudioConfig.get("fuse", type), .55f, 1f, "grenade.fuze_" + pick);
        }
        // Right-click is predicted on the client, but the throw resolves later on the server.
        resyncThrowInventory(player);
    }

    private static void resyncThrowInventory(ServerPlayer player) {
        player.inventoryMenu.broadcastFullState();
        if (player.containerMenu != player.inventoryMenu) {
            player.containerMenu.broadcastFullState();
        }
    }

    public static boolean requestThrow(ServerPlayer player) {
        int now = serverRef == null ? 0 : serverRef.getTickCount();
        UUID id = player.getUUID();
        int slot = player.getInventory().selected;
        if (!canPinOrThrow(player, slot) || PIN_STATE.containsKey(id) || PENDING_THROW.containsKey(id)) return true;
        String util = utilOf(player.getMainHandItem());
        if (observeDraw(player, util, now) == null || now < DRAW_READY.getOrDefault(id, now)) return true;
        PENDING_THROW.put(id, new PendingThrow(now + GrenadeThrowAuthority.PIN_MIN_TICKS, slot, util,
                RaidGrenades.participant(player) ? player.serverLevel() : null,
                player.getMainHandItem().get(DataComponents.CUSTOM_DATA)));
        GrenadeAudio.burst(player.serverLevel(), player.position(), GrenadeAudioConfig.get("pin", grenadeAudioType(util)), .7f, 1f, "grenade.pin");
        return true;
    }

    static void clearRoundGrenades(MinecraftServer server) {
        PENDING_MASKS.replaceAll((id, mask) -> mask.clearNow());
        for (Grenade grenade : ACTIVE) {
            if (grenade.raid) continue;
            if (grenade.display != null) {
                grenade.display.discard();
            }
        }
        ACTIVE.removeIf(grenade -> !grenade.raid);
        PENDING_THROW.entrySet().removeIf(entry -> entry.getValue().raidLevel() == null);
        var pinIt = PIN_STATE.entrySet().iterator();
        while (pinIt.hasNext()) {
            var entry = pinIt.next();
            var pin = entry.getValue();
            if (pin.raidScope == null) {
                ServerPlayer owner = server == null ? null : server.getPlayerList().getPlayer(entry.getKey());
                if (owner != null) {
                    GrenadeThrowPayload.sendCancel(owner, pin.seq, pin.slot);
                    resyncThrowInventory(owner);
                }
                pinIt.remove();
            }
        }
        FIRE_ZONES.forEach(GrenadeManager::extinguish);
        FIRE_ZONES.clear();
        FIRE_VICTIMS.clear();

        SMOKE_ZONES.removeIf(zone -> {
            if (zone.raid) return false;
            removeSmoke(zone);
            return true;
        });
        stopAllSmokeHiss(server);
    }

    public static void purgeTransientVisuals(MinecraftServer server) {
        if (server == null) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            int before = 0;
            ArrayList<Entity> doomed = new ArrayList<Entity>();
            for (Entity e : level.getAllEntities()) {
                if (!e.getTags().contains("cs2_smoke_card") && !e.getTags().contains("cs2_smoke_canister")) continue;
                doomed.add(e);
            }
            for (Entity e : doomed) {
                e.discard();
                ++before;
            }
            if (before <= 0) continue;
            Cs2Grenade.debug("\u6e05\u7406\u6b8b\u7559\u70df\u7247 {} \u4e2a", before);
        }
        for (ServerLevel level : server.getAllLevels()) TeargasCloud.clear(level);
        SMOKE_ZONES.forEach(GrenadeManager::removeSmoke);
        SMOKE_ZONES.clear();
        SMOKE_PASSAGES.clear();
        // Resource reload purges old clouds, but the current raid still owns the listener.
        stopAllSmokeHiss(server);
    }

    static void onVisualLoaded(ServerLevel level, Entity entity) {
        var tags = entity.getTags();
        if (tags.contains(GRENADE_TAG) || tags.contains("cs2_smoke_card")
                || tags.contains("cs2_smoke_canister") || isGrenadeVisual(entity)) {
            markOrphanDirty(level);
        }
    }

    static void markOrphanDirty(ServerLevel level) {
        if (level != null) {
            DIRTY_ORPHAN_DIMS.add(level.dimension());
        }
    }

    static boolean shouldRunSweep(boolean startup, boolean hasActive, boolean hasSmoke, boolean hasDirtyDims) {
        return startup || hasActive || hasSmoke || hasDirtyDims;
    }

    static boolean shouldSweepDimension(boolean startup, boolean dirty, boolean hasActiveInDim) {
        return startup || dirty || hasActiveInDim;
    }

    static void resetOrphanSweepState() {
        sweepTimer = 0;
        startupSweepPending = true;
        DIRTY_ORPHAN_DIMS.clear();
    }

    private static void sweepOrphans() {
        if (serverRef == null) {
            return;
        }
        boolean scanAll = startupSweepPending;
        startupSweepPending = false;
        if (!shouldRunSweep(scanAll, !ACTIVE.isEmpty(), !SMOKE_ZONES.isEmpty(), !DIRTY_ORPHAN_DIMS.isEmpty())) {
            return;
        }
        HashSet<UUID> alive = new HashSet<UUID>();
        HashSet<ServerLevel> activeLevels = new HashSet<ServerLevel>();
        for (Grenade g : ACTIVE) {
            activeLevels.add(g.level);
            if (g.display == null) continue;
            alive.add(g.display.getUUID());
        }
        for (SmokeZone z : SMOKE_ZONES) {
            activeLevels.add(z.level);
        }
        alive.addAll(PERSIST_DISPLAYS);
        for (ServerLevel level : serverRef.getAllLevels()) {
            ResourceKey<Level> dim = level.dimension();
            boolean hasActiveInDim = activeLevels.contains(level);
            boolean dirty = DIRTY_ORPHAN_DIMS.contains(dim);
            if (!shouldSweepDimension(scanAll, dirty, hasActiveInDim)) {
                continue;
            }
            HashSet<UUID> activeCanisters = new HashSet<UUID>();
            for (SmokeZone z : SMOKE_ZONES) {
                if (z.level != level) continue;
                if (z.display != null && !z.display.isRemoved()) {
                    activeCanisters.add(z.display.getUUID());
                }
            }
            ArrayList<Entity> doomed = new ArrayList<Entity>();
            for (Entity e : level.getAllEntities()) {
                if (e.isRemoved()) continue;
                if (e.getTags().contains("cs2_smoke_canister")) {
                    if (!activeCanisters.contains(e.getUUID())) doomed.add(e);
                    continue;
                }
                if (e.getTags().contains("cs2_smoke_card")) {
                    doomed.add(e);
                    continue;
                }
                if (alive.contains(e.getUUID())
                        || (!e.getTags().contains(GRENADE_TAG) && !GrenadeManager.isGrenadeVisual(e))) continue;
                doomed.add(e);
            }
            for (Entity e : doomed) {
                e.discard();
            }
            if (!doomed.isEmpty()) {
                Cs2Grenade.debug("清理无主手雷/烟片/罐体 {} 个", doomed.size());
            } else if (!hasActiveInDim) {
                DIRTY_ORPHAN_DIMS.remove(dim);
            }
        }
    }

    private static boolean inMatch(ServerPlayer player) {
        if (serverRef == null) {
            return false;
        }
        ServerScoreboard board = serverRef.getScoreboard();
        Objective obj = board.getObjective("cs2_inmatch");
        if (obj == null) {
            return false;
        }
        return board.getOrCreatePlayerScore((ScoreHolder)player, obj).get() == 1;
    }

    private static boolean isFrozenInPreparation(LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player) || serverRef == null || !inMatch(player)) {
            return false;
        }
        ServerScoreboard board = serverRef.getScoreboard();
        Objective stateObj = board.getObjective("cs2_state");
        if (stateObj == null) {
            return false;
        }
        var stateInfo = board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#state"), stateObj);
        if (stateInfo == null || stateInfo.value() != 2) {
            return false;
        }
        Objective countsObj = board.getObjective("cs2_counts");
        if (countsObj != null) {
            var solo = board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#solo"), countsObj);
            var hold = board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#train_hold"), countsObj);
            if (solo != null && solo.value() >= 1 && hold != null && hold.value() == 1) {
                return false;
            }
        }
        return true;
    }

    private static boolean isEnemy(LivingEntity source, LivingEntity victim) {
        if (source == null || !(victim instanceof Player target) || target == source) {
            return false;
        }
        var sourceTeam = source.getTeam();
        var victimTeam = target.getTeam();
        return sourceTeam != null && victimTeam != null && !sourceTeam.getName().equals(victimTeam.getName());
    }

    private static void addDamageScore(LivingEntity source, String objectiveName, float amount) {
        if (!(source instanceof ServerPlayer player) || amount <= 0.0f || serverRef == null) {
            return;
        }
        if (!GrenadeManager.inMatch(player)) {
            return;
        }
        Objective objective = serverRef.getScoreboard().getObjective(objectiveName);
        if (objective == null) {
            return;
        }
        serverRef.getScoreboard().getOrCreatePlayerScore((ScoreHolder)player, objective).add(Math.round(amount));
    }

    /** C4 安放开始音：给附近玩家。 */
    static void playPlantSound(ServerLevel level, Vec3 pos) {
        GrenadeManager.playCs2(level, pos, "c4.plant_start", 1.0f, 1.0f);
    }

    /** C4 拆除开始音：给附近玩家。 */
    static void playDefuseSound(ServerLevel level, Vec3 pos) {
        GrenadeManager.playCs2(level, pos, "c4.defuse_start", 2.0f, 1.0f);
    }

    /** 数据包通过计分板信号触发的 C4 音效。 */
    static void playC4Sfx(ServerPlayer player, Vec3 pos, String id, float volume) {
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("cs2", id);
        SoundEvent sound = SoundEvent.createVariableRangeEvent(loc);
        long seed = player.getServer().overworld().getRandom().nextLong();
        if ("c4.planted".equals(id) || "c4.defused".equals(id)) {
            if (player.connection != null) {
                player.connection.send(new ClientboundSoundEntityPacket(
                        Holder.direct(sound), SoundSource.PLAYERS, player, volume, 1.0f, seed));
                if ("c4.planted".equals(id)) {
                    player.connection.send(new ClientboundSoundEntityPacket(
                            Holder.direct(net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_SET_SPAWN),
                            SoundSource.PLAYERS, player, volume, 1.0f, seed));
                }
            }
            return;
        }
        GrenadeManager.sendSoundPacket(player, sound, pos, volume, 1.0f, seed);
    }

    /** 中断时掐掉安放开始音。 */
    static void stopPlantSound(ServerLevel level, Vec3 pos) {
        GrenadeManager.stopSound(level, pos, "c4.plant_start");
    }

    private static void playCs2(ServerLevel level, Vec3 pos, String id, float volume, float pitch) {
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath((String)"cs2", (String)id);
        SoundEvent sound = SoundEvent.createVariableRangeEvent((ResourceLocation)loc);
        Cs2Grenade.debug("\u64ad\u653e\u6295\u63b7\u97f3\u6548 {} vol={} pitch={} at {} {} {}", id, volume, pitch, (int)pos.x, (int)pos.y, (int)pos.z);
        double range = 16.0 * (double)volume;
        for (ServerPlayer p : level.players()) {
            if (p.distanceToSqr(pos) > range * range) continue;
            GrenadeManager.sendSoundPacket(p, sound, pos, volume, pitch, level.getRandom().nextLong());
        }
    }

    /** 只给单个玩家停某条自定义音效。 */
    static void stopSoundFor(ServerPlayer p, String id) {
        if (p.connection == null) return;
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("cs2", id);
        p.connection.send(new ClientboundStopSoundPacket(loc, SoundSource.PLAYERS));
    }

    /** 只给单个玩家播自定义音效。 */
    static void playCs2For(ServerPlayer p, ServerLevel level, Vec3 pos, String id, float volume, float pitch) {
        playCs2For(p, pos, id, volume, pitch, level.getRandom().nextLong());
    }

    static void playCs2ForRange(ServerPlayer p, Vec3 pos, String id, float volume, float pitch, long seed, float range) {
        var loc = ResourceLocation.fromNamespaceAndPath("cs2", id);
        sendSoundPacket(p, SoundEvent.createFixedRangeEvent(loc, range), pos, volume, pitch, seed);
    }

    static void playCs2For(ServerPlayer p, Vec3 pos, String id, float volume, float pitch, long seed) {
        var loc = ResourceLocation.fromNamespaceAndPath("cs2", id);
        sendSoundPacket(p, SoundEvent.createVariableRangeEvent(loc), pos, volume, pitch, seed);
    }

    private static void stopSound(ServerLevel level, Vec3 pos, String id) {
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath((String)"cs2", (String)id);
        for (ServerPlayer p : level.players()) {
            if (p.distanceToSqr(pos) > 4096.0) continue;
            p.connection.send((Packet)new ClientboundStopSoundPacket(loc, SoundSource.PLAYERS));
        }
    }

    private static void sendSoundPacket(ServerPlayer p, SoundEvent sound, Vec3 pos, float volume, float pitch, long seed) {
        if (p.connection == null) {
            return;
        }
        p.connection.send(new ClientboundSoundPacket(Holder.direct(sound), SoundSource.PLAYERS, pos.x, pos.y, pos.z, volume, pitch, seed));
    }

    private static void playHit(Grenade grenade, Vec3 pos, BlockState surface, double normalSpeed,
                                float baseVolume, float basePitch) {
        int tick = grenade.level.getServer().getTickCount();
        if (normalSpeed < .10 || tick - grenade.lastSoundTick < 10) return;
        grenade.lastSoundTick = tick;
        boolean heavy = normalSpeed >= .32;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new GrenadeImpactEvent(grenade.level, grenade.thrower, pos, heavy));
        String group = switch (grenade.type.effect()) {
            case "flash" -> heavy ? "impact_flash" : "collide_flash";
            case "smoke", "fire" -> heavy ? "impact_smoke" : "collide_smoke";
            default -> heavy ? "collide_he" : "collide_short";
        };
        int variants = group.equals("collide_flash") || group.equals("collide_smoke") ? 4 : 3;
        String event = "grenade." + group + "_" + (grenade.level.getRandom().nextInt(variants) + 1);
        var sound = surface.getSoundType();
        float materialPitch = sound == SoundType.METAL || sound == SoundType.CHAIN ? 1.12f
                : sound == SoundType.WOOD ? .92f : 1f;
        float gain = (float) Math.clamp(baseVolume * (heavy ? 1.8 : 1.05) * normalSpeed / .32, .12, 1);
        GrenadeAudio.burst(grenade.level, pos, GrenadeAudioConfig.get(heavy ? "bounce_heavy" : "bounce_light", grenade.type.id()),
                gain, basePitch * materialPitch, event);
    }

    /** 地面反弹时切向速度的保留比例（带一点摩擦，避免落地后像冰壶一样滑）。 */
    private static final double BOUNCE_FRICTION_GROUND = 0.82;
    /** 墙面反弹时切向速度的保留比例，墙面基本不吃摩擦，回弹更明显。 */
    private static final double BOUNCE_FRICTION_WALL = 0.96;
    /** 反弹后的竖直速度低于这个值就直接压到 0，避免停在方块上每 tick 抖一下。 */
    private static final double BOUNCE_MIN_VERTICAL = 0.05;
    /** 贴地滑行时每 tick 的水平速度保留比例。 */
    private static final double GROUND_ROLL_FRICTION = 0.78;
    private static final int PROJECTILE_CHUNK_WAIT_TICKS = 100;

    /** 弹体正下方 0.08 格内有没有碰撞面，用来判断是不是贴着地面在滑。 */
    static BlockHitResult clipSmoke(ServerLevel level, Entity thrower, Vec3 from, Vec3 to) {
        // 栅栏等碰撞体会伸入上一格，普通方块射线可能不会访问其所在的格子。
        BlockHitResult nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (VoxelShape shape : level.getBlockCollisions(thrower, new AABB(from, to).inflate(1.0E-6))) {
            // getBlockCollisions 返回的形状已经位于世界坐标。
            BlockHitResult hit = shape.clip(from, to, BlockPos.ZERO);
            if (hit == null) continue;
            double candidate = from.distanceToSqr(hit.getLocation());
            if (candidate < distance) {
                nearest = hit;
                distance = candidate;
            }
        }
        return nearest;
    }

    private static boolean hasSupportBelow(ServerLevel level, Vec3 pos, boolean smoke) {
        Vec3 below = pos.add(0.0, -0.08, 0.0);
        BlockHitResult hit = smoke ? clipSmoke(level, null, pos, below)
                : level.clip(new ClipContext(pos, below,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP && !hit.isInside();
    }

    private static void waitForProjectileChunk(Grenade grenade) {
        if (++grenade.chunkWaitTicks < PROJECTILE_CHUNK_WAIT_TICKS) return;
        if (grenade.display != null) grenade.display.discard();
        grenade.fuse = 0;
    }

    private static void step(Grenade g) {
        Vec3 from = g.lastPos;
        if (!g.level.isLoaded(BlockPos.containing(from))) {
            waitForProjectileChunk(g);
            return;
        }
        Vec3 previousVel = g.vel;
        ++g.age;
        g.vel = g.vel.add(0.0, -g.type.gravity(), 0.0).scale(g.type.drag());
        Vec3 to = from.add(g.vel);
        if (!g.level.isLoaded(BlockPos.containing(to))) {
            g.vel = previousVel;
            waitForProjectileChunk(g);
            return;
        }
        g.chunkWaitTicks = 0;
        // 燃烧弹把水也当成碰撞面：落水时在水面爆开，而不是一路沉到水底才炸
        ClipContext.Fluid fluidClip = "fire".equals(g.type.effect()) ? ClipContext.Fluid.WATER : ClipContext.Fluid.NONE;
        boolean smoke = "smoke".equals(g.type.effect());
        boolean raidImpact = g.raid && "impact".equals(g.type.effect());
        BlockHitResult hit = smoke || raidImpact ? clipSmoke(g.level, g.thrower, from, to)
                : g.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, fluidClip, g.thrower));
        if (raidImpact) {
            // Sweep actual voxel shapes (including protruding fences) and entity hit boxes before bounce.
            Vec3 contact = RaidGrenades.impact(g.level, g.thrower, from, to, hit);
            if (contact != null) {
                g.fuse = 0;
                explode(g, contact);
                return;
            }
        }
        if (hit != null && hit.getType() == HitResult.Type.BLOCK) {
            Vec3 normal = Vec3.atLowerCornerOf((Vec3i)hit.getDirection().getNormal());
            // 只对法向做反弹、切向按摩擦保留：以前整条速度一起乘 bounce，落地一脚就趴下
            double vn = g.vel.dot(normal);
            g.vel = bouncedVelocity(g.vel, normal, vn, g.type);
            to = hit.getLocation().add(normal.scale(0.02));
            ++g.bounces;
            if ("fire".equals(g.type.effect()) && isWater(g.level, hit.getBlockPos())) {
                // 水面（或从侧面扎进水里）也算引爆面：爆点抬到水柱顶面，火焰就贴着水面烧
                double surfaceY = waterSurfaceY(g.level, hit.getBlockPos());
                Vec3 at = new Vec3(hit.getLocation().x, surfaceY, hit.getLocation().z);
                g.level.sendParticles((ParticleOptions)ParticleTypes.SPLASH, at.x, at.y, at.z, 24, 0.45, 0.1, 0.45, 0.08);
                g.level.sendParticles((ParticleOptions)ParticleTypes.CLOUD, at.x, at.y + 0.2, at.z, 8, 0.35, 0.15, 0.35, 0.02);
                g.fuse = 0;
                GrenadeManager.explode(g, at);
                return;
            }
            if ("fire".equals(g.type.effect()) && normal.y > 0.7) {
                g.fuse = 0;
                GrenadeManager.explode(g, hit.getLocation());
                return;
            }
            if ("impact".equals(g.type.effect()) && g.travel >= 4.0) {
                g.fuse = 0;
                GrenadeManager.explode(g, hit.getLocation());
                return;
            }
            boolean floor = normal.y > .7;
            playHit(g, hit.getLocation(), g.level.getBlockState(hit.getBlockPos()), Math.abs(vn),
                    floor ? g.type.hitVolume() : g.type.hitVolumeWall(),
                    floor ? g.type.hitPitch() : g.type.hitPitchWall());
        }
        g.travel += from.distanceTo(to);
        Vec3 after = to;
        if (g.display.horizontalCollision || g.display.verticalCollision) {
            Vec3 v = g.vel;
            if (g.display.verticalCollision) {
                v = new Vec3(v.x, -v.y * 0.35, v.z);
            }
            if (g.display.horizontalCollision) {
                v = new Vec3(-v.x * 0.35, v.y, v.z);
            }
            g.vel = v.scale(0.9);
            to = after;
        }
        // 贴地滑行：竖直速度已经被压平、下面又有支撑面时，水平速度每 tick 掉一点
        double verticalSpeed = Math.abs(g.vel.y);
        boolean supported = verticalSpeed < BOUNCE_MIN_VERTICAL * (smoke ? 3.0 : 1.0)
                && hasSupportBelow(g.level, to, smoke);
        if (supported && verticalSpeed < BOUNCE_MIN_VERTICAL) {
            g.vel = new Vec3(g.vel.x * GROUND_ROLL_FRICTION, g.vel.y, g.vel.z * GROUND_ROLL_FRICTION);
        }
        g.lastPos = to;
        if (g.display != null && g.display.isAlive()) {
            g.display.setPos(to.x, to.y + g.type.renderOffsetY(), to.z);
        }
        if ((g.age & 1) == 0) {
            g.level.sendParticles((ParticleOptions)ParticleTypes.SMOKE, to.x, to.y, to.z, 1, 0.0, 0.0, 0.0, 0.0);
        }
        if (smoke) {
            // 烟雾弹没有引信：只有真正贴地停稳、或碰到火才起烟。
            // 下方没有支撑面的一律不算停稳：抛物线顶点、卡方块边缘、被击退的短暂零速都不起烟。
            if (supported && g.vel.horizontalDistanceSqr() < 0.12 * 0.12) {
                ++g.smokeRest;
            } else {
                g.smokeRest = 0;
            }
            if (to.y < g.level.getMinBuildHeight() - 8) {
                // 掉进虚空的兜底：直接移除，不在虚空里凭空起烟
                if (g.display != null && !g.display.isRemoved()) {
                    g.display.discard();
                }
                g.fuse = 0;
                return;
            }
            net.minecraft.core.BlockPos at = net.minecraft.core.BlockPos.containing(to);
            boolean burning = g.level.getBlockState(at).is(net.minecraft.world.level.block.Blocks.FIRE)
                    || g.level.getBlockState(at).is(net.minecraft.world.level.block.Blocks.LAVA)
                    || inFireZone(g.level, at);
            // 不再递减兜底引信：飞行时间再长也不在空中起烟
            if (g.smokeRest >= 3 || burning) {
                g.fuse = 0;
            }
        } else if (--g.fuse == 20) {
            // empty if block
        }
        if (g.fuse <= 0) {
            GrenadeManager.explode(g, to);
        }
    }

    /** 落点是否在已铺开的火区里（燃烧瓶自己铺的火也算）。 */
    private static boolean inFireZone(ServerLevel level, net.minecraft.core.BlockPos pos) {
        for (FireZone z : FIRE_ZONES) {
            if (z.level != level) {
                continue;
            }
            Vec3 at = Vec3.atCenterOf(pos);
            for (FireNode node : z.nodes) {
                if (node.pos.distanceTo(at) <= 2.0) {
                    return true;
                }
            }
            if (z.center.distanceTo(at) <= 2.0) {
                return true;
            }
        }
        return false;
    }

    private static void igniteFire(Grenade g, Vec3 pos) {
        ServerLevel level = g.level;
        int life = 140;
        int startTick = serverRef == null ? 0 : serverRef.getTickCount();
        FireZone zone = new FireZone(level, pos, startTick, life, g.thrower);
        // 落点没有可用支撑面时也要给引爆反馈，但不能在空中留下伤害区。
        placeFire(zone, 4.0);
        zone.lastPlaceTick = startTick;
        if (zone.nodes.isEmpty()) {
            if (g.thrower instanceof ServerPlayer player) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("落点无法起火。"), true);
            }
            level.sendParticles(ParticleTypes.SMOKE, pos.x, pos.y, pos.z, 8, 0.25, 0.15, 0.25, 0.03);
        } else {
            FIRE_ZONES.add(zone);
        }
        GrenadeAudio.burst(level, pos, GrenadeAudioConfig.get("fire", g.type.id()), .8f, 1.1f, "minecraft:block.glass.break");
        if (g.display != null && !g.display.isRemoved()) {
            g.display.discard();
        }
    }

    private static final double FIRE_NODE_RADIUS = 0.8;
    private static final int MAX_FIRE_NODES = 320;
    private static final double FIRE_VERTICAL_TOLERANCE = 0.65;
    private static final int FIRE_NEARBY_RADIUS = 2;
    private static final double FIRE_HEADROOM = 1.8;
    private static final double FIRE_SURFACE_OFFSET = 0.05;
    private static final double FIRE_STEP_HEIGHT = 1.0 + 1.0e-6;

    private static void placeFire(FireZone zone, double radius) {
        zone.nodes.clear();
        BlockPos origin = BlockPos.containing(zone.center);
        Map<BlockPos, Optional<FireSurface>> surfaces = new HashMap<>();
        FireSurface center = findFireCenter(zone.level, zone.center, origin, surfaces);
        if (center == null) {
            center = findFireCenterNearby(zone.level, zone.center, origin, surfaces);
        }
        if (center == null) {
            center = findFireImpactSurface(zone.level, zone.center);
        }
        if (center == null) {
            return;
        }
        double maxY = center.pos().y + FIRE_STEP_HEIGHT;
        PriorityQueue<FireStep> queue = new PriorityQueue<>(Comparator.comparingDouble(FireStep::distance));
        Map<BlockPos, Double> shortest = new HashMap<>();
        shortest.put(center.cell(), 0.0);
        queue.add(new FireStep(center, 0.0));
        while (!queue.isEmpty() && zone.nodes.size() < MAX_FIRE_NODES) {
            FireStep step = queue.remove();
            FireSurface current = step.surface();
            if (step.distance() > shortest.get(current.cell())) continue;
            addFireNodeAt(zone, current.pos());
            for (int dx = -1; dx <= 1; ++dx) {
                for (int dz = -1; dz <= 1; ++dz) {
                    if (dx == 0 && dz == 0) continue;
                    boolean diagonal = dx != 0 && dz != 0;
                    double distance = step.distance() + (diagonal ? Math.sqrt(2.0) : 1.0);
                    if (distance > radius) continue;
                    FireSurface next = findFireGround(zone.level, current, dx, dz, surfaces);
                    if (next == null || next.pos().y > maxY
                            || distance >= shortest.getOrDefault(next.cell(), Double.POSITIVE_INFINITY)) continue;
                    if (!fireSpreadPathAllowed(zone.level, current, next)) continue;
                    if (diagonal && !canSpreadDiagonally(zone.level, current, next, dx, dz, surfaces)) continue;
                    shortest.put(next.cell(), distance);
                    queue.add(new FireStep(next, distance));
                }
            }
        }
    }

    private static boolean canSpreadDiagonally(ServerLevel level, FireSurface from, FireSurface to,
            int dx, int dz, Map<BlockPos, Optional<FireSurface>> cache) {
        // 薄层可留在同一条斜向路径里。真实台阶仍走直向，且两侧都必须能通行。
        if (Math.abs(from.pos().y - to.pos().y) > 0.25) return false;
        FireSurface xSide = findFireGround(level, from, dx, 0, cache);
        FireSurface zSide = findFireGround(level, from, 0, dz, cache);
        double maxSideHeight = Math.max(from.pos().y, to.pos().y) + 0.25;
        return xSide != null && zSide != null
                && xSide.pos().y <= maxSideHeight && zSide.pos().y <= maxSideHeight
                && fireSpreadPathAllowed(level, from, xSide) && fireSpreadPathAllowed(level, xSide, to)
                && fireSpreadPathAllowed(level, from, zSide) && fireSpreadPathAllowed(level, zSide, to);
    }

    private record FireSurface(BlockPos cell, Vec3 pos) {}
    private record FireStep(FireSurface surface, double distance) {}

    private static FireSurface findFireCenter(ServerLevel level, Vec3 impact, BlockPos column,
            Map<BlockPos, Optional<FireSurface>> cache) {
        FireSurface best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        Vec3 start = impact.add(0.0, 0.1, 0.0);
        for (int dy = -4; dy <= 2; ++dy) {
            FireSurface candidate = fireSurface(level, column.above(dy), cache);
            if (candidate == null) continue;
            double distance = impact.distanceToSqr(candidate.pos());
            if (distance < bestDistance && fireRayClear(level, start, candidate.pos())) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static FireSurface findFireImpactSurface(ServerLevel level, Vec3 impact) {
        // 薄立板和台阶边缘可能支撑弹体，但不经过方块中心的火区采样点。
        BlockHitResult hit = clipSmoke(level, null, impact.add(0.0, 0.1, 0.0), impact.add(0.0, -0.25, 0.0));
        if (hit == null || hit.isInside() || hit.getDirection() != Direction.UP) return null;
        Vec3 surface = hit.getLocation().add(0.0, FIRE_SURFACE_OFFSET, 0.0);
        return fireRayClear(level, surface, surface.add(0.0, FIRE_HEADROOM, 0.0))
                ? new FireSurface(BlockPos.containing(surface), surface) : null;
    }

    private static FireSurface findFireCenterNearby(ServerLevel level, Vec3 impact, BlockPos origin,
            Map<BlockPos, Optional<FireSurface>> cache) {
        FireSurface best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int dx = -FIRE_NEARBY_RADIUS; dx <= FIRE_NEARBY_RADIUS; ++dx) {
            for (int dz = -FIRE_NEARBY_RADIUS; dz <= FIRE_NEARBY_RADIUS; ++dz) {
                if (dx == 0 && dz == 0) continue;
                FireSurface candidate = findFireCenter(level, impact, origin.offset(dx, 0, dz), cache);
                if (candidate == null) continue;
                double distance = impact.distanceToSqr(candidate.pos());
                if (distance < bestDistance) {
                    best = candidate;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    private static FireSurface findFireGround(ServerLevel level, FireSurface from, int dx, int dz,
            Map<BlockPos, Optional<FireSurface>> cache) {
        BlockPos column = BlockPos.containing(from.pos()).offset(dx, 0, dz);
        for (int dy = 2; dy >= -1; --dy) {
            FireSurface next = fireSurface(level, column.above(dy), cache);
            if (next != null && Math.abs(next.pos().y - from.pos().y) <= FIRE_STEP_HEIGHT) return next;
        }
        return null;
    }

    private static FireSurface fireSurface(ServerLevel level, BlockPos cell,
            Map<BlockPos, Optional<FireSurface>> cache) {
        return cache.computeIfAbsent(cell, pos -> Optional.ofNullable(sampleFireSurface(level, pos))).orElse(null);
    }

    private static FireSurface sampleFireSurface(ServerLevel level, BlockPos cell) {
        BlockPos support = cell.below();
        if (!level.isLoaded(support) || isWater(level, cell)) return null;
        double x = support.getX() + 0.5;
        double z = support.getZ() + 0.5;
        double bottom = support.getY();
        VoxelShape shape = level.getBlockState(support).getCollisionShape(level, support);
        // 只认格子中心能支撑的上表面，如关闭的活板门。草、铁轨等由下面的方块支撑。
        BlockHitResult hit = shape.clip(new Vec3(x, bottom + 2.0, z), new Vec3(x, bottom - 0.01, z), support);
        double height = hit == null || hit.getDirection() != Direction.UP ? 0.0 : hit.getLocation().y - bottom;
        FluidState fluid = level.getFluidState(support);
        if (fluid.is(FluidTags.WATER)) {
            height = Math.max(height, fluid.getHeight(level, support));
        }
        if (height <= 0.0) return null;
        Vec3 surface = new Vec3(x, bottom + height + FIRE_SURFACE_OFFSET, z);
        return fireRayClear(level, surface, surface.add(0.0, FIRE_HEADROOM, 0.0)) ? new FireSurface(cell, surface) : null;
    }

    /** 该格是不是水（含水源、流动水和含水方块）。 */
    private static boolean isWater(ServerLevel level, BlockPos pos) {
        FluidState fluid = level.getFluidState(pos);
        return fluid.is(FluidTags.WATER);
    }

    /** 从某格的水面往上找到水柱顶面（最多 32 格），用于把水面当引爆面。 */
    private static double waterSurfaceY(ServerLevel level, BlockPos pos) {
        BlockPos top = pos;
        for (int i = 0; i < 32 && isWater(level, top.above()); ++i) {
            top = top.above();
        }
        return top.getY() + level.getFluidState(top).getHeight(level, top);
    }

    private static void addFireNodeAt(FireZone zone, Vec3 at) {
        if (zone.extinguished.contains(at)) return;
        if (GrenadeManager.smokeCovers(zone.level, at)) {
            zone.extinguished.add(at);
            return;
        }
        zone.nodes.add(new FireNode(at, (float)FIRE_NODE_RADIUS));
    }

    private static boolean fireSpreadPathAllowed(ServerLevel level, FireSurface from, FireSurface to) {
        Vec3 start = from.pos();
        Vec3 end = to.pos();
        if (Math.abs(start.y - end.y) > FIRE_STEP_HEIGHT) return false;
        // 高的一侧为踏步高度，两格中心之间仍须有净空。
        double height = Math.max(start.y, end.y);
        return fireRayClear(level, new Vec3(start.x, height, start.z), new Vec3(end.x, height, end.z));
    }

    private static boolean fireRayClear(ServerLevel level, Vec3 start, Vec3 end) {
        return level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    public static boolean botFireAt(ServerLevel level, Vec3 position) {
        for (FireZone zone : FIRE_ZONES) {
            if (zone.level == level && zone.center.distanceToSqr(position) < 18 * 18 && inFire(zone, position)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inFire(FireZone zone, LivingEntity e) {
        return inFire(zone, e.position());
    }

    private static boolean inFire(FireZone zone, Vec3 position) {
        double ex = position.x;
        double ey = position.y;
        double ez = position.z;
        for (FireNode node : zone.nodes) {
            double dx = ex - node.pos.x;
            double dz = ez - node.pos.z;
            if (dx * dx + dz * dz > (double)node.radius * (double)node.radius) continue;
            if (Math.abs(ey - node.pos.y) > FIRE_VERTICAL_TOLERANCE) continue;
            return true;
        }
        return false;
    }

    static double smokeBlastRadius(double shockRadius) {
        return shockRadius > 0 ? shockRadius + 3.0 : 0;
    }

    private static void disperseSmoke(ServerLevel level, Vec3 blast, double shockRadius) {
        if (shockRadius <= 0.0) return;
        int now = level.getServer().getTickCount();
        for (SmokeZone zone : SMOKE_ZONES) if (zone.level == level) zone.blast(blast, smokeBlastRadius(shockRadius), now);
    }

    static boolean trackingSmoke() { return !SMOKE_ZONES.isEmpty(); }

    /** Local server hook for actual crossings. No packet or per-mob projectile scan. */
    public interface SmokeListener {
        void crossed(ServerPlayer player, Projectile round, Vec3 from, Vec3 to, int volume, boolean prior, int now);
    }

    private static SmokeListener smokeListener, terminalListener;
    public static void terminalListener(SmokeListener listener) { terminalListener = listener; }
    public static void smokeListener(SmokeListener listener) { smokeListener = listener; }

    // Weak keys and immutable segment data only. Keep the start even when the
    // projectile impact event is delivered before the damage callback.
    private record Passage(int volume, int tick, Vec3 from, double distance, double previous) {}
    private static final Map<Projectile, Passage> SMOKE_PASSAGES = new java.util.WeakHashMap<>();

    private static Passage recent(Projectile round, int now) {
        var prev = SMOKE_PASSAGES.get(round);
        return prev != null && now >= prev.tick && now - prev.tick <= 80 ? prev : null;
    }

    static void traceSmoke(ServerLevel level, Projectile round, Vec3 from, Vec3 to) {
        if (SMOKE_ZONES.isEmpty() || from.distanceToSqr(to) < 1e-8) return;
        int now = level.getServer().getTickCount();
        var ray = new SmokeRay(from, to);
        var player = round.getOwner() instanceof ServerPlayer p && p.getTags().contains("cs2_icebreaker") ? p : null;
        var prev = player == null ? null : recent(round, now);
        Passage best = prev;
        for (SmokeZone zone : SMOKE_ZONES) {
            if (zone.level != level) continue;
            if (player != null && zone.opaque(now)) {
                double crossed = ray.passage(zone.grid, zone.frontAt(now), zone.holes, now - zone.startTick);
                if (crossed > 0) {
                    double before = prev != null && prev.volume == zone.volumeId && prev.tick < now ? prev.distance : 0;
                    double distance = Math.min(.5, crossed + before);
                    if (best == null || best.distance < distance || best == prev && distance >= .5) {
                        best = new Passage(zone.volumeId, now, from, distance, before);
                    }
                }
            }
            zone.bullet(ray, now);
        }
        if (best != null && best != prev) SMOKE_PASSAGES.put(round, best);
        var listener = player != null && player.getTags().contains("cs2_terminal") ? terminalListener : smokeListener;
        if (best != null && best.distance >= .5 && listener != null && activeSmoke(level, best.volume)
                && round instanceof com.tacz.guns.entity.EntityKineticBullet) {
            listener.crossed(player, round, from, to, best.volume, best.tick < now || best.previous >= .5, now);
        }
    }

    /** Returns the id of a crossed bank. Small shot channels are not blast holes. */
    public static int smokePassage(ServerLevel level, Vec3 from, Vec3 end) {
        return passage(level, from, end, null);
    }

    private static int passage(ServerLevel level, Vec3 from, Vec3 end, Passage prev) {
        if (SMOKE_ZONES.isEmpty()) return -1;
        int now = level.getServer().getTickCount();
        var ray = new SmokeRay(from, end);
        for (SmokeZone zone : SMOKE_ZONES) {
            if (zone.level != level || !zone.opaque(now)) continue;
            double previous = prev == null || prev.volume != zone.volumeId ? 0 :
                    prev.tick < now ? prev.distance : prev.previous;
            if (previous + ray.passage(zone.grid, zone.frontAt(now), zone.holes, now - zone.startTick) >= .5 - 1e-8)
                return zone.volumeId;
        }
        return -1;
    }

    /** Only count the flight before the victim. The shooter may have moved since firing. */
    public static int smokePassage(Projectile round, LivingEntity victim) {
        if (SMOKE_ZONES.isEmpty() || !(round.level() instanceof ServerLevel level) || victim.level() != level) return -1;
        int now = level.getServer().getTickCount();
        Passage prior = recent(round, now);
        if (prior != null && prior.tick < now && prior.distance >= .5 && activeSmoke(level, prior.volume))
            return prior.volume;

        Vec3 from = prior != null && prior.tick == now ? prior.from : SmokeProjectiles.segmentStart(round);
        Vec3 travel = round.getDeltaMovement();
        double length = travel.length();
        if (!Double.isFinite(length) || length < 1e-5) return -1;
        Vec3 direction = travel.scale(1 / length);
        var body = victim.getBoundingBox();
        if (body.contains(from)) return -1;
        double distance = body.getCenter().subtract(from).dot(direction);
        if (!(distance > 0 && distance <= length + 1)) return -1;
        Vec3 end = from.add(direction.scale(Math.min(length, distance)));
        return passage(level, from, body.clip(from, end).orElse(end), prior);
    }

    /** Fixed smoke geometry for teammates, including the channel just cut by the triggering bullet.
     * Call only after verifying a crossing, sound or loss of visible contact. */
    public static Vec3 smokeContact(ServerLevel level, int id, Vec3 start, Vec3 end) {
        int now = level.getServer().getTickCount();
        for (SmokeZone zone : SMOKE_ZONES) {
            if (zone.volumeId == id && zone.level == level && zone.opaque(now))
                return new SmokeRay(start, end).contact(zone.grid, zone.frontAt(now));
        }
        return null;
    }

    public static boolean activeSmoke(ServerLevel level, int id) {
        int now = level.getServer().getTickCount();
        for (SmokeZone zone : SMOKE_ZONES) {
            if (zone.volumeId == id && zone.level == level && zone.opaque(now)) return true;
        }
        return false;
    }

    /** Holes cut by bullets are not walkable corridors for a repositioning unit. */
    public static boolean insideSmoke(ServerLevel level, Vec3 point) {
        int now = level.getServer().getTickCount();
        for (SmokeZone zone : SMOKE_ZONES) {
            if (zone.level == level && zone.opaque(now) && zone.grid.contains(point, zone.frontAt(now))) return true;
        }
        return false;
    }

    static void forgetSmoke(ServerPlayer player) {
        for (SmokeZone zone : SMOKE_ZONES) zone.forget(player);
    }

    static void syncSmoke(int now) {
        for (SmokeZone zone : SMOKE_ZONES) zone.sync(now);
    }

    /** 当前生效中的视觉烟团快照（球心、当前视觉半径、剩余 tick），供可见性判定使用。 */
    public record SmokeVolume(ResourceKey<Level> dimension, double x, double y, double z, double radius, int remainingTicks) {
    }

    public static boolean hasActiveSmoke(ServerLevel level) {
        if (SMOKE_ZONES.isEmpty() || serverRef == null || level == null) {
            return false;
        }
        int now = serverRef.getTickCount();
        for (SmokeZone s : SMOKE_ZONES) {
            if (s.level == level && s.opaque(now)) {
                return true;
            }
        }
        return false;
    }

    public static List<SmokeVolume> activeSmokeVolumes(ServerLevel level) {
        if (SMOKE_ZONES.isEmpty() || serverRef == null || level == null) {
            return List.of();
        }
        int now = serverRef.getTickCount();
        ArrayList<SmokeVolume> result = new ArrayList<>();
        for (SmokeZone s : SMOKE_ZONES) {
            if (s.level != level) continue;
            int remaining = s.lifeTicks - (now - s.startTick);
            if (!s.opaque(now)) continue;
            double radius = s.coverRadius(now);
            if (radius <= 0.0) continue;
            result.add(new SmokeVolume(level.dimension(), s.pos.x, s.pos.y + 0.6, s.pos.z, radius, remaining));
        }
        return result;
    }

    /** Keep both bridge signatures. Merge occupied segments after subtracting each cloud's own holes. */
    public static boolean isRayOccludedBySmoke(ServerLevel level, Vec3 start, Vec3 end) {
        return isRayOccludedBySmoke(level, start, end, true);
    }

    public static boolean isRayOccludedBySmoke(ServerLevel level, Vec3 start, Vec3 end, boolean includeTeargas) {
        return smokeOccludesAfter(level, start, end, includeTeargas, 0);
    }

    /** Project only already known clouds and openings to the predicted fuse tick. */
    public static boolean smokeOccludesAfter(ServerLevel level, Vec3 start, Vec3 end,
                                              boolean includeTeargas, int ticks) {
        if (level == null || SMOKE_ZONES.isEmpty() || serverRef == null || ticks < 0 || ticks > 120) return false;
        int now = serverRef.getTickCount() + ticks;
        SmokeRay ray = null;
        for (SmokeZone s : SMOKE_ZONES) {
            if (s.level != level || !s.opaque(now) || (s.teargas && !includeTeargas)) continue;
            if (ray == null) ray = new SmokeRay(start, end);
            if (ray.obscured(s.grid, s.frontAt(now), s.holes, now - s.startTick)) return true;
        }
        return false;
    }

    private static boolean smokeCovers(ServerLevel level, Vec3 pos) {
        if (SMOKE_ZONES.isEmpty()) return false;
        int now = level.getServer().getTickCount();
        for (SmokeZone s : SMOKE_ZONES) if (s.level == level && !s.teargas && s.covers(pos, now)) return true;
        return false;
    }

    private static void extinguish(FireZone z) {
        z.nodes.clear();
    }

    private static void emitFireParticles(FireZone zone, double radius, int elapsed) {
        if (zone.nodes.isEmpty()) {
            return;
        }
        int remaining = Math.max(0, zone.lifeTicks - elapsed);
        int maxSamples = Math.min(16, Math.max(9, (int)Math.round(7.0 + radius)));
        if (remaining < 60) {
            maxSamples = Math.max(4, maxSamples * remaining / 60);
        }
        RandomSource random = zone.level.random;
        int samples = Math.min(maxSamples, zone.nodes.size());
        for (int i = 0; i < samples; ++i) {
            FireNode node = zone.nodes.get(random.nextInt(zone.nodes.size()));
            double x = node.pos.x + (random.nextDouble() - 0.5) * 0.45;
            double y = node.pos.y;
            double z = node.pos.z + (random.nextDouble() - 0.5) * 0.45;
            if ((i & 7) == 0) {
                zone.level.sendParticles(ParticleTypes.LAVA, x, y + 0.02, z, 1, 0.02, 0.02, 0.02, 0.0);
            }
            zone.level.sendParticles(ParticleTypes.FLAME, x, y + 0.08, z, 1, 0.04, 0.02, 0.04, 0.0);
            if ((i & 1) == 0) {
                zone.level.sendParticles(ParticleTypes.SMALL_FLAME, x, y + 0.18, z, 1, 0.04, 0.03, 0.04, 0.0);
            }
            if (i % 4 == 0) {
                zone.level.sendParticles(ParticleTypes.SMOKE, x, y + 0.5, z, 1, 0.02, 0.08, 0.02, 0.0);
            }
        }
    }

    static boolean canSpreadFire(int remainingNodes, int sincePlacement) {
        // igniteFire has already placed the initial patch. No live node means no source of spread.
        return remainingNodes > 0 && sincePlacement >= 20;
    }

    private static void tickFires() {
        if (FIRE_ZONES.isEmpty() || serverRef == null) {
            return;
        }
        int now = serverRef.getTickCount();
        ArrayList<FireZone> dead = new ArrayList<FireZone>();
        HashMap<UUID, LivingEntity> inFireNow = new HashMap<UUID, LivingEntity>();
        HashMap<UUID, LivingEntity> fireSources = new HashMap<>();
        for (FireZone fireZone : FIRE_ZONES) {
            int elapsed = now - fireZone.startTick;
            if (elapsed > fireZone.lifeTicks) {
                GrenadeManager.extinguish(fireZone);
                dead.add(fireZone);
                continue;
            }
            int stage = Math.max(1, (elapsed + 10) / 20);
            double radius = 4.0 + Math.min(5.0, (double)(stage - 1));
            // 只熄灭落在烟范围内的火格，烟外的火继续烧
            fireZone.nodes.removeIf(node -> {
                if (!GrenadeManager.smokeCovers(fireZone.level, node.pos)) return false;
                fireZone.extinguished.add(node.pos);
                return true;
            });
            if (canSpreadFire(fireZone.nodes.size(), now - fireZone.lastPlaceTick)) {
                GrenadeManager.placeFire(fireZone, radius);
                fireZone.lastPlaceTick = now;
            }
            if (fireZone.nodes.isEmpty()) {
                GrenadeManager.extinguish(fireZone);
                dead.add(fireZone);
                continue;
            }
            if (elapsed % 2 == 0) {
                emitFireParticles(fireZone, radius, elapsed);
            }
            // 收集本 tick 处在火里的实体；伤害在循环外按每个人自己的停留节奏结算，
            // 这样后进火区的人不会直接吃到后面阶段的伤害，多火区也只算一跳
            for (LivingEntity e : fireZone.level.getEntitiesOfClass(LivingEntity.class, new AABB(fireZone.center, fireZone.center).inflate(radius + 1.0, 8.0, radius + 1.0))) {
                Player p;
                if (e instanceof Player && (p = (Player)e).isSpectator()) continue;
                double dx = e.getX() - fireZone.center.x;
                double dz = e.getZ() - fireZone.center.z;
                if (dx * dx + dz * dz > radius * radius) continue;
                if (!inFire(fireZone, e)) continue;
                inFireNow.putIfAbsent(e.getUUID(), e);
                LivingEntity source = fireZone.thrower;
                if (source != null) fireSources.putIfAbsent(e.getUUID(), source);
            }
            if (elapsed >= fireZone.lifeTicks) {
                GrenadeManager.extinguish(fireZone);
                dead.add(fireZone);
            }
        }
        // 火区伤害：从每个人自己进火区那 tick 起，每 FIRE_HIT_INTERVAL tick 结算一跳，
        // 伤害按停留时间 1 -> 2 -> 3 -> 4 封顶，与火区已经烧了多久无关
        for (Map.Entry<UUID, LivingEntity> entry : inFireNow.entrySet()) {
            LivingEntity victim = entry.getValue();
            if (victim.isRemoved() || victim.isDeadOrDying()) {
                FIRE_VICTIMS.remove(entry.getKey());
                continue;
            }
            FireVictim rec = FIRE_VICTIMS.get(entry.getKey());
            if (rec == null || now - rec.lastSeenTick > FIRE_STAY_GRACE) {
                rec = new FireVictim(now);
                FIRE_VICTIMS.put(entry.getKey(), rec);
            }
            rec.lastSeenTick = now;
            LivingEntity source = fireSources.get(entry.getKey());
            if (source != null) rec.thrower = source;
            if (now < rec.nextHitTick) continue;
            float fireDamage = Math.min(4.0f, (float)(rec.stage + 1));
            if (hurtFromFire(victim, rec.thrower, fireDamage) && isEnemy(rec.thrower, victim)) {
                GrenadeManager.addDamageScore(rec.thrower, "cs2_fire_dmg", fireDamage);
            }
            ++rec.stage;
            rec.nextHitTick = now + FIRE_HIT_INTERVAL;
        }
        FIRE_VICTIMS.entrySet().removeIf(entry -> now - entry.getValue().lastSeenTick > FIRE_STAY_GRACE);
        FIRE_ZONES.removeAll(dead);
    }

    private static boolean hurtFromFire(LivingEntity victim, LivingEntity thrower, float amount) {
        int previousCooldown = victim.invulnerableTime;
        float previousDamage = victim.lastHurt;
        try {
            // cs2:fire 绕过受伤冷却。结算后恢复普通攻击原有的冷却和伤害记录。
            return victim.hurt(victim.level().damageSources().source(FIRE_DAMAGE_TYPE, thrower), amount);
        } finally {
            victim.invulnerableTime = previousCooldown;
            victim.lastHurt = previousDamage;
        }
    }

    private static void smokeExplode(Grenade g, Vec3 pos) {
        var zone = new SmokeZone(g.level, pos, g.level.getServer().getTickCount(), g.type,
                ++smokeVolumeId, g.display, g.raid, g.icebreaker, g.terminal);
        if (zone.grid.cells.length == 0) {
            if (g.display != null) g.display.discard();
            return;
        }
        SMOKE_ZONES.add(zone);
        if (g.display != null && !g.display.isRemoved()) {
            PERSIST_DISPLAYS.add(g.display.getUUID());
            g.display.addTag("cs2_smoke_canister");
        }
    }

    private static void removeSmoke(SmokeZone zone) {
        zone.remove();
        if (zone.display != null) {
            PERSIST_DISPLAYS.remove(zone.display.getUUID());
            zone.display.discard();
        }
    }

    private static void tickSmoke() {
        if (SMOKE_ZONES.isEmpty() || serverRef == null) return;
        int now = serverRef.getTickCount();
        var it = SMOKE_ZONES.iterator();
        while (it.hasNext()) {
            SmokeZone zone = it.next();
            int remaining = zone.lifeTicks - (now - zone.startTick);
            if (remaining <= 0) {
                removeSmoke(zone);
                it.remove();
            } else if (!zone.fadedOut && remaining <= zone.fade) {
                zone.fadedOut = true;
                GrenadeAudio.burst(zone.level, zone.pos, GrenadeAudioConfig.get("smoke_end", zone.type), .8f, 1f, "smoke.end");
            }
        }
    }

    private static boolean canHearSmoke(ServerPlayer player, SmokeZone zone, GrenadeAudioConfig.Profile profile) {
        return !zone.fadedOut && profile.enabled() && profile.gain() > 0 && player.level() == zone.level
                && GrenadeAudio.listener(player).getEyePosition().distanceToSqr(zone.pos) < profile.range() * profile.range();
    }

    private static String hiss(int slot) {
        return "smoke.hiss_slot_" + slot;
    }

    private static void tickSmokeHiss(boolean paused, long now) {
        if (serverRef == null || SMOKE_ZONES.isEmpty() && SMOKE_HISS_LISTENERS.isEmpty()) return;
        if (paused) {
            stopAllSmokeHiss(serverRef);
            return;
        }
        for (ServerPlayer player : serverRef.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            Map<SmokeZone, SmokeVoice> sounds = SMOKE_HISS_LISTENERS.computeIfAbsent(id, key -> new HashMap<>());
            var voices = sounds.entrySet().iterator();
            while (voices.hasNext()) {
                var voice = voices.next();
                var profile = GrenadeAudioConfig.get("smoke_hiss", voice.getKey().type);
                if (!SMOKE_ZONES.contains(voice.getKey()) || !canHearSmoke(player, voice.getKey(), profile)
                        || !voice.getValue().profile().equals(profile)) {
                    stopSoundFor(player, hiss(voice.getValue().slot()));
                    voices.remove();
                }
            }
            for (SmokeZone zone : SMOKE_ZONES) {
                var profile = GrenadeAudioConfig.get("smoke_hiss", zone.type);
                if (!canHearSmoke(player, zone, profile)) continue;
                var voice = sounds.get(zone);
                if (voice != null && now < voice.nextPlay()) continue;
                int slot = voice == null ? freeSmokeSlot(sounds.values()) : voice.slot();
                if (slot < 0) continue;
                if (voice != null) stopSoundFor(player, hiss(slot));
                sounds.put(zone, new SmokeVoice(slot, now + SMOKE_HISS_DURATION_MS, profile));
                GrenadeAudio.smokeHiss(player, zone.level, zone.pos, profile, SMOKE_HISS_VOLUME, hiss(slot));
            }
            if (sounds.isEmpty()) SMOKE_HISS_LISTENERS.remove(id);
        }
    }

    private static int freeSmokeSlot(java.util.Collection<SmokeVoice> sounds) {
        int used = 0;
        for (var sound : sounds) used |= 1 << sound.slot();
        int slot = Integer.numberOfTrailingZeros(~used);
        return slot < SMOKE_HISS_SLOTS ? slot : -1;
    }

    static void clearSmokeListener(ServerPlayer player) {
        var sounds = SMOKE_HISS_LISTENERS.remove(player.getUUID());
        if (sounds != null && player.connection != null) {
            for (var voice : sounds.values()) stopSoundFor(player, hiss(voice.slot()));
        }
    }

    private static void stopAllSmokeHiss(MinecraftServer server) {
        for (UUID id : List.copyOf(SMOKE_HISS_LISTENERS.keySet())) {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null) clearSmokeListener(player);
        }
        SMOKE_HISS_LISTENERS.clear();
    }

    private static boolean fireFragment(ServerLevel level, Vec3 origin, Vec3 dir, float fragDamage, double fragInner, double fragOuter, LivingEntity thrower, ResourceLocation grenadeId) {
        double segLen;
        Vec3 cur = origin;
        Vec3 d = dir.normalize();
        double remaining = fragOuter;
        for (int bounce = 0; bounce < 4 && remaining > 0.2; remaining -= segLen, ++bounce) {
            BlockHitResult blockHit = level.clip(new ClipContext(cur, cur.add(d.scale(remaining)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            segLen = blockHit.getType() == HitResult.Type.MISS ? remaining : Math.max(0.2, blockHit.getLocation().distanceTo(cur) - 0.05);
            Vec3 segEnd = cur.add(d.scale(segLen));
            AABB segBox = new AABB(cur, segEnd).inflate(1.2);
            LivingEntity victim = null;
            double bestAlong = Double.MAX_VALUE;
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, segBox)) {
                double along;
                Player p;
                if (e instanceof Player && (p = (Player)e).isSpectator() || isFrozenInPreparation(e) || e.isDeadOrDying() || e.getHealth() <= 0.0f) continue;
                AABB box = e.getBoundingBox().inflate(0.3);
                if (box.contains(cur)) {
                    if (!(bestAlong > 0.0)) continue;
                    bestAlong = 0.0;
                    victim = e;
                    continue;
                }
                Optional clip = box.clip(cur, segEnd);
                if (clip.isEmpty() || !((along = ((Vec3)clip.get()).subtract(cur).dot(d)) < bestAlong)) continue;
                bestAlong = along;
                victim = e;
            }
            if (victim != null) {
                double dist = victim.position().distanceTo(origin);
                if (dist <= fragOuter) {
                    float factor = dist <= fragInner ? 1.0f : (float)(1.0 - 0.25 * (dist - fragInner) / (fragOuter - fragInner));
                    victim.invulnerableTime = 0;
                    if (victim.hurt(new GrenadeExplosionDamageSource(level, thrower, grenadeId), fragDamage * factor) && isEnemy(thrower, victim)) {
                        GrenadeManager.addDamageScore(thrower, "cs2_grenade_dmg", fragDamage * factor);
                    }
                }
                return true;
            }
            if (blockHit.getType() == HitResult.Type.MISS) {
                return false;
            }
            Vec3 normal = Vec3.atLowerCornerOf((Vec3i)blockHit.getDirection().getNormal());
            d = d.subtract(normal.scale(2.0 * d.dot(normal))).normalize();
            cur = blockHit.getLocation().add(normal.scale(0.05));
        }
        return false;
    }

    private static void flashExplode(Grenade g, Vec3 pos) {
        ServerLevel level = g.level;
        double range = g.type.radius() > 0.0 ? g.type.radius() : 50.0;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new FlashDetonatedEvent(level, pos, range, g.type.maskSeconds(), g.raid));
        double fullDist = Math.max(5.0, range * 0.125);
        double falloffSpan = Math.max(1.0, range - fullDist);
        for (ServerPlayer p : level.players()) {
            if (p.position().distanceTo(pos) > range) continue;
            level.sendParticles(p, (ParticleOptions)ParticleTypes.FLASH, true, pos.x, pos.y, pos.z, 1, 0.0, 0.0, 0.0, 0.0);
        }
        java.util.Map<java.util.UUID, Double> flashPower = new java.util.HashMap<>();
        for (ServerPlayer pp : level.players()) {
            double dd = pp.position().distanceTo(pos);
            if (g.raid != RaidGrenades.participant(pp) || !canReceiveFlash(pp) || dd > range) {
                continue;
            }
            BlockHitResult h0 = level.clip(new ClipContext(pp.getEyePosition(), pos,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, (Entity)pp));
            boolean blk = h0.getType() == HitResult.Type.BLOCK
                    && !(h0.getLocation().distanceTo(pos) < 0.6);
            if (blk) {
                continue;
            }
            double df = dd <= fullDist ? 1.0 : Math.max(0.2, 1.0 - 0.8 * (dd - fullDist) / falloffSpan);
            Vec3 tf = pos.subtract(pp.getEyePosition()).normalize();
            double dt = tf.dot(pp.getLookAngle());
            double af = dt <= 0.0 ? 0.03 : dt * dt;
            double it = Math.min(1.0, df * af);
            if (it >= 0.005) {
                flashPower.put(pp.getUUID(), it);
            }
        }
        GrenadeAudio.flash(level, pos, g.type.id(), flashPower);
        for (ServerPlayer p : level.players()) {
            Double power = flashPower.get(p.getUUID());
            if (power == null) continue;
            double intensity = power;
            int alpha = 255;
            int ticks = Math.max(6, (int)Math.round((double)(g.type.maskSeconds() * 20) * intensity));
            int fadeTicks = Math.max(6, (int)Math.round(100.0 * intensity));
            if (g.raid && !usesFairPlayFlash(p) && !GrenadeSoundPayload.supports(p, MEDIA_MASK_CHANNEL)) {
                p.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.BLINDNESS, ticks, 0, false, false));
                continue;
            }
            // 同一玩家同一时刻只保留一条耳鸣声：先停掉上一颗闪光留下的实例，再登记新的。
            // 与黑屏遮罩一致——更弱/更短的一颗不覆盖当前这条，免得把长耳鸣截短。
            int ringNow = serverRef == null ? 0 : serverRef.getTickCount();
            Ring prevRing = RING_STATE.get(p.getUUID());
            int prevRemaining = prevRing == null ? 0 : prevRing.holdEnd() + prevRing.fadeTicks() - ringNow;
            float ringVolume = (float)(0.35 + 0.85 * intensity);
            var ringAudio = GrenadeAudioConfig.get("flash_ring", g.type.id());
            if (ringAudio.enabled() && ringAudio.gain() > 0
                    && (prevRemaining <= 0 || ringVolume >= prevRing.volume() && ticks + fadeTicks > prevRemaining)) {
                Cs2Grenade.debug("耳鸣登记 {} 强度={} 保持={}t 淡出={}t",
                        p.getScoreboardName(), String.format(Locale.ROOT, "%.2f", intensity), ticks, fadeTicks);
                stopRingSounds(p);
                RING_STATE.put(p.getUUID(), new Ring(ringNow + ticks, fadeTicks, 0, ringVolume, 0, g.type.id(), ringAudio.gain()));
            }
            PendingMask current = PENDING_MASKS.get(p.getUUID());
            if (current != null && !current.immediate()) {
                int nowTick0 = serverRef == null ? 0 : serverRef.getTickCount();
                int remainingHold = current.view().holdEnd() - nowTick0;
                if (remainingHold > 0 && ticks <= remainingHold) continue;
            }
            String color = g.type.maskColor();
            String hex = color.startsWith("#") ? color.substring(1) : color;
            if (hex.length() != 6) continue;
            int rgb;
            try {
                rgb = java.util.HexFormat.fromHexDigits(hex);
            } catch (IllegalArgumentException e) {
                continue;
            }
            setFlashMask(p, hex, alpha, 0);
            var view = new FlashView(rgb, alpha, level.getServer().getTickCount() + ticks,
                    Math.max(20, fadeTicks), -1);
            PENDING_MASKS.put(p.getUUID(), new PendingMask(hex, view, false));
            if (g.thrower instanceof ServerPlayer thrower && thrower != p) {
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new FlashAppliedEvent(thrower, p, g.type.id(), ticks + view.fadeTicks()));
            }
        }
        level.sendParticles((ParticleOptions)ParticleTypes.END_ROD, pos.x, pos.y, pos.z, 40, 0.6, 0.6, 0.6, 0.25);
        if (g.display != null) {
            g.display.discard();
        }
    }

    public static void explodeAt(ServerLevel level, Vec3 pos, Player thrower) {
        Grenade g = new Grenade(null, level, thrower, Vec3.ZERO, 0, GrenadeType.fallback(ResourceLocation.fromNamespaceAndPath((String)"cs2", (String)"he")));
        GrenadeManager.explode(g, pos);
    }

    private static void explode(Grenade g, Vec3 pos) {
        ServerLevel level = g.level;
        if (g.raid && "teargas".equals(g.type.effect())) {
            // Timed detonation can occur in midair. Do not leave a floating canister there.
            if (g.display != null) g.display.discard();
            smokeExplode(g, pos);
            return;
        }
        if (g.raid && ("he".equals(g.type.effect()) || "impact".equals(g.type.effect()))) {
            if (g.display != null) g.display.discard();
            disperseSmoke(level, pos, g.type.pierceOuter());
            RaidGrenades.blast(level, pos, g.thrower, g.type);
            return;
        }
        if ("flash".equals(g.type.effect())) {
            GrenadeManager.flashExplode(g, pos);
            return;
        }
        if ("smoke".equals(g.type.effect())) {
            GrenadeManager.smokeExplode(g, pos);
            return;
        }
        if ("fire".equals(g.type.effect())) {
            GrenadeManager.igniteFire(g, pos);
            return;
        }
        double pierceInner = g.type.pierceInner();
        double pierceOuter = g.type.pierceOuter();
        float pierceDamage = g.type.pierceDamage();
        if (pierceDamage > 0.0f && ("he".equals(g.type.effect()) || "impact".equals(g.type.effect()))) {
            disperseSmoke(level, pos, pierceOuter);
        }
        AABB pierceBox = new AABB(pos, pos).inflate(pierceOuter);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, pierceBox)) {
            double dist;
            Player p;
            if (e instanceof Player && (p = (Player)e).isSpectator() || isFrozenInPreparation(e) || (dist = e.position().distanceTo(pos)) > pierceOuter) continue;
            float factor = dist <= pierceInner ? 1.0f : (float)(1.0 - (dist - pierceInner) / (pierceOuter - pierceInner));
            if (e.hurt(new GrenadeExplosionDamageSource(level, g.thrower, g.type.id()), pierceDamage * factor) && isEnemy(g.thrower, e)) {
                GrenadeManager.addDamageScore(g.thrower, "cs2_grenade_dmg", pierceDamage * factor);
            }
        }
        int rays = g.type.fragRays();
        float fragDamage = g.type.fragDamage();
        double fragInner = g.type.fragInner();
        double fragOuter = g.type.fragOuter();
        RandomSource random = level.random;
        for (int r = 0; r < rays; ++r) {
            double theta = random.nextDouble() * Math.PI * 2.0;
            double cosPhi = random.nextDouble() * 2.0 - 1.0;
            double sinPhi = Math.sqrt(1.0 - cosPhi * cosPhi);
            Vec3 dir = new Vec3(Math.cos(theta) * sinPhi, cosPhi, Math.sin(theta) * sinPhi);
            GrenadeManager.fireFragment(level, pos, dir, fragDamage, fragInner, fragOuter, g.thrower, g.type.id());
        }
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, new AABB(pos, pos).inflate(fragOuter))) {
            Vec3 center;
            Vec3 base;
            Player p;
            if (target instanceof Player && (p = (Player)target).isSpectator() || (base = (center = target.position().add(0.0, (double)target.getBbHeight() * 0.5, 0.0)).subtract(pos)).lengthSqr() < 0.04) continue;
            base = base.normalize();
            for (int k = 0; k < 2; ++k) {
                Vec3 jitter = new Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5).scale(0.12);
                GrenadeManager.fireFragment(level, pos, base.add(jitter).normalize(), fragDamage, fragInner, fragOuter, g.thrower, g.type.id());
            }
        }
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, pierceBox)) {
            double dist;
            Player p;
            if (e instanceof Player && (p = (Player)e).isSpectator() || isFrozenInPreparation(e) || (dist = e.position().distanceTo(pos)) > pierceOuter) continue;
            float f = dist <= 1.0 ? 1.0f : (float)(1.0 - dist / pierceOuter);
            Vec3 push = e.position().subtract(pos).normalize().scale((double)g.type.knockback() * Math.max(0.1, (double)f));
            e.push(push.x, push.y + 0.3 * Math.max(0.1, (double)f), push.z);
        }
        level.sendParticles((ParticleOptions)ParticleTypes.EXPLOSION, pos.x, pos.y, pos.z, 6, 0.3, 0.3, 0.3, 0.05);
        for (ServerPlayer p : level.players()) {
            if (p != g.thrower && !GrenadeManager.inMatch(p)) continue;
            level.sendParticles(p, (ParticleOptions)ParticleTypes.EXPLOSION_EMITTER, true, pos.x, pos.y, pos.z, 1, 0.0, 0.0, 0.0, 0.0);
            level.sendParticles(p, (ParticleOptions)ParticleTypes.EXPLOSION, true, pos.x, pos.y, pos.z, 4, 0.6, 0.6, 0.6, 0.05);
        }
        level.sendParticles((ParticleOptions)ParticleTypes.EXPLOSION_EMITTER, pos.x, pos.y, pos.z, 1, 0.0, 0.0, 0.0, 0.0);
        // Damage and fragmentation still see the doors as they stood at detonation.
        if (g.breach != null) DoorRecovery.blast(level, pos, g.breach);
        GrenadeAudio.explosion(level, pos, g.type.id(), "impact".equals(g.type.effect()));
        if (g.display != null) {
            g.display.discard();
        }
    }

    static {
        PENDING_MASKS = new HashMap<>();
        sweepTimer = 0;
        startupSweepPending = true;
        DIRTY_ORPHAN_DIMS = new HashSet<ResourceKey<Level>>();
        purgedAfterStart = false;
        DRAW_READY = new HashMap<UUID, Integer>();
        PENDING_THROW = new HashMap<UUID, PendingThrow>();
        PERSIST_DISPLAYS = new HashSet<UUID>();
        SMOKE_ZONES = new ArrayList<SmokeZone>();
        smokeVolumeId = 0;
        FIRE_ZONES = new ArrayList<FireZone>();
        BURN_STEPS = new HashMap<UUID, Integer>();
    }

    private static final class Grenade {
        final Display.ItemDisplay display;
        final ServerLevel level;
        final LivingEntity thrower;
        final GrenadeType type;
        final boolean raid, icebreaker, terminal;
        final Arena breach;
        Vec3 vel;
        Vec3 lastPos;
        int fuse;
        int bounces;
        int lastSoundTick = -100;
        int botImpactTick = -1;
        Vec3 botImpact;
        int nextFuzeTick = 0;
        int smokeRest;
        /** 弹体存活的 tick 数，用于尾迹等周期性效果，不再借用 fuse。 */
        int age;
        int chunkWaitTicks;
        double travel;

        Grenade(Display.ItemDisplay display, ServerLevel level, LivingEntity thrower, Vec3 vel, int fuse, GrenadeType type) {
            this.display = display;
            this.level = level;
            this.thrower = thrower;
            this.type = type;
            this.raid = RaidGrenades.participant(thrower);
            // Snapshot the mode before a death, disconnect or round change can remove the tag.
            this.terminal = raid && thrower.getTags().contains("cs2_terminal");
            this.icebreaker = raid && !terminal && thrower.getTags().contains("cs2_icebreaker");
            this.breach = DoorRecovery.arm(level, thrower, type.effect(), raid);
            this.vel = vel;
            this.lastPos = display == null ? Vec3.ZERO : display.position();
            this.fuse = fuse;
        }
    }

    private record PendingMask(String color, FlashView view, boolean immediate) {
        PendingMask clearNow() { return immediate ? this : new PendingMask(color, view, true); }

        PendingMask beginFade(long now) {
            return new PendingMask(color, new FlashView(view.color(), view.alpha(), view.holdEnd(), view.fadeTicks(), now), false);
        }
    }

    private record PendingThrow(int endTick, int slot, String util, ServerLevel raidLevel, CustomData data) {
    }

    private record FireNode(Vec3 pos, float radius) {
    }

    private static final class FireZone {
        final ServerLevel level;
        final Vec3 center;
        final int startTick;
        final int lifeTicks;
        final LivingEntity thrower;
        int lastDamageTick;
        int lastPlaceTick;
        final List<FireNode> nodes = new ArrayList<FireNode>();
        final Set<Vec3> extinguished = new HashSet<>();
        final Map<UUID, Integer> burnSteps = new HashMap<UUID, Integer>();

        FireZone(ServerLevel level, Vec3 center, int startTick, int lifeTicks, LivingEntity thrower) {
            this.level = level;
            this.center = center;
            this.startTick = startTick;
            this.lifeTicks = lifeTicks;
            this.thrower = thrower;
            this.lastPlaceTick = startTick - 20;
        }
    }

    /** 单个受害者的火区叠层：stage = 已经吃了几跳，nextHitTick = 下一跳的 tick。 */
    private static final class FireVictim {
        LivingEntity thrower;
        int stage;
        int nextHitTick;
        int lastSeenTick;

        FireVictim(int now) {
            this.nextHitTick = now + FIRE_HIT_INTERVAL;
            this.lastSeenTick = now;
        }
    }
}

