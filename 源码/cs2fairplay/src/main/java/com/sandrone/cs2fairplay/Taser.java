package com.sandrone.cs2fairplay;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.joml.Vector3f;

final class Taser {
    static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath("cs2", "taser"));
    static final int HIDDEN = -2;
    static final int UNAVAILABLE = -1;
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder SOLO = ScoreHolder.forNameOnly("#solo");
    private static final ScoreHolder TRAIN_HOLD = ScoreHolder.forNameOnly("#train_hold");
    private static final ScoreHolder EPOCH = ScoreHolder.forNameOnly("#epoch");
    private static final String READY = "cs2_taser_ready";
    private static final String ROUND = "cs2_taser_round";
    private static final int RECHARGE = 600;
    private static final CustomModelData MODEL = new CustomModelData(725001);
    private static final double RANGE = 4.0;
    private static final DustParticleOptions ARC = new DustParticleOptions(new Vector3f(.28f, .86f, 1), .65f);
    private static final Map<ServerPlayer, Integer> SENT = new WeakHashMap<>();

    private Taser() {}

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.RightClickItem event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.CONSUME);
            }
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.RightClickBlock event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.CONSUME);
            }
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.EntityInteract event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.CONSUME);
            }
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.EntityInteractSpecific event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.CONSUME);
            }
        });
        bus.addListener((AttackEntityEvent event) -> {
            if (marked(event.getEntity().getMainHandItem())) event.setCanceled(true);
        });
        bus.addListener(Taser::tick);
        bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (!(event.getEntity() instanceof ServerPlayer player)) return;
            var inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                var stack = inventory.getItem(slot);
                var upgraded = withModel(stack);
                if (upgraded != stack) inventory.setItem(slot, upgraded);
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> SENT.remove(event.getEntity()));
    }

    static void registerPayload(PayloadRegistrar registrar) {
        registrar.playToClient(Status.TYPE, Status.CODEC, (status, context) -> TaserClient.accept(status.seconds()));
    }

    record Status(int seconds) implements CustomPacketPayload {
        static final Type<Status> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "taser_status"));
        static final StreamCodec<io.netty.buffer.ByteBuf, Status> CODEC =
                StreamCodec.composite(ByteBufCodecs.INT, Status::seconds, Status::new);

        @Override
        public Type<Status> type() { return TYPE; }
    }

    static boolean marked(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean("cs2_taser");
    }

    private static ItemStack withModel(ItemStack stack) {
        if ((!stack.is(Items.IRON_INGOT) && !stack.is(Items.BLAZE_ROD)) || !marked(stack)) return stack;
        if (stack.is(Items.IRON_INGOT) && MODEL.equals(stack.get(DataComponents.CUSTOM_MODEL_DATA))) return stack;
        var upgraded = stack.transmuteCopy(Items.IRON_INGOT);
        upgraded.set(DataComponents.CUSTOM_MODEL_DATA, MODEL);
        return upgraded;
    }

    private static void migrateHeld(ServerPlayer player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        var upgraded = withModel(stack);
        if (upgraded != stack) player.setItemInHand(hand, upgraded);
    }

    private static boolean handle(PlayerInteractEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !marked(event.getItemStack())) return false;
        var hand = event.getHand();
        migrateHeld(player, hand);
        if (hand == InteractionHand.MAIN_HAND) fire(player);
        return true;
    }

    private static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        migrateHeld(player, InteractionHand.MAIN_HAND);
        migrateHeld(player, InteractionHand.OFF_HAND);
        if (marked(player.getMainHandItem())) {
            syncStatus(player, status(player, canFire(player, training(player))));
        } else if (SENT.containsKey(player)) {
            syncStatus(player, HIDDEN);
            SENT.remove(player);
        }
    }

    private static void syncStatus(ServerPlayer player, int seconds) {
        if (Cs2FairPlay.hasChannel(player, Status.TYPE.id()) && !Integer.valueOf(seconds).equals(SENT.put(player, seconds))) {
            PacketDistributor.sendToPlayer(player, new Status(seconds));
        }
    }

    private static String statusText(int seconds) {
        return switch (seconds) {
            case UNAVAILABLE -> "电击枪 · 当前阶段不可用";
            case 0 -> "电击枪 · 可发射";
            default -> "电击枪充能中 · " + seconds + " 秒";
        };
    }

    static Component statusLabel(int seconds) {
        return Component.literal(statusText(seconds));
    }

    private static int score(ServerPlayer player, ScoreHolder holder, String objective) {
        return MatchFairPlay.score(player.getServer(), holder, objective);
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator()
                && score(player, player, "cs2_inmatch") == 1 && score(player, player, "cs2_alive") == 1;
    }

    private static boolean training(ServerPlayer player) {
        int mode = score(player, SOLO, "cs2_counts");
        return mode >= 1 && mode <= 2;
    }

    private static boolean canFire(ServerPlayer player, boolean training) {
        int state = score(player, STATE, "cs2_state");
        return (state == 3 || state == 4 || (training && state == 2 && score(player, TRAIN_HOLD, "cs2_counts") == 1))
                && eligible(player);
    }

    private static int status(ServerPlayer player, boolean canFire) {
        int round = score(player, EPOCH, "cs2_health_round");
        var board = player.getScoreboard();
        if (!canFire || round <= 0 || board.getObjective(READY) == null || board.getObjective(ROUND) == null) {
            return UNAVAILABLE;
        }
        int now = (int) player.serverLevel().getGameTime();
        int remaining = score(player, player, ROUND) == round ? score(player, player, READY) - now : 0;
        return (Math.clamp(remaining, 0, RECHARGE) + 19) / 20;
    }

    private static boolean validTarget(Entity entity, boolean training) {
        if (entity instanceof ServerPlayer other) return eligible(other);
        if (!training || !(entity instanceof LivingEntity living) || !living.isAlive()) return false;
        var tags = living.getTags();
        return tags.contains("cs2_training_dummy")
                || tags.contains("cs2_training_bot") && !tags.contains("cs2_editor_bot")
                && !tags.contains("cs2_expedition_bot") && !Deathmatch.isMatchBot(living);
    }

    private static void fire(ServerPlayer player) {
        boolean training = training(player);
        int seconds = status(player, canFire(player, training));
        boolean clientHud = Cs2FairPlay.hasChannel(player, Status.TYPE.id());
        if (seconds != 0) {
            if (!clientHud) player.displayClientMessage(statusLabel(seconds), true);
            return;
        }

        var level = player.serverLevel();
        var board = player.getScoreboard();
        board.getOrCreatePlayerScore(player, board.getObjective(ROUND)).set(score(player, EPOCH, "cs2_health_round"));
        board.getOrCreatePlayerScore(player, board.getObjective(READY)).set((int) level.getGameTime() + RECHARGE);
        syncStatus(player, RECHARGE / 20);
        if (!clientHud) player.displayClientMessage(statusLabel(RECHARGE / 20), true);

        Vec3 origin = player.getEyePosition();
        Vec3 limit = origin.add(player.getLookAngle().scale(RANGE));
        var block = level.clip(new ClipContext(origin, limit, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 end = block.getLocation();
        double blockDistance = origin.distanceToSqr(end);
        var target = ProjectileUtil.getEntityHitResult(player, origin, end, new AABB(origin, end).inflate(.05),
                entity -> validTarget(entity, training), RANGE * RANGE + 1.0e-6);
        if (target != null && (origin.distanceToSqr(target.getLocation()) > RANGE * RANGE
                || origin.distanceToSqr(target.getLocation()) > blockDistance)) {
            target = null;
        }

        Vec3 impact = target == null ? end : target.getLocation();
        player.swing(InteractionHand.MAIN_HAND, true);
        showArc(level, muzzle(player, origin, impact), impact,
                target != null || block.getType() == HitResult.Type.BLOCK);
        if (target != null) {
            var damage = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DAMAGE);
            target.getEntity().hurt(new DamageSource(damage, player), 30f);
        }
    }

    private static Vec3 muzzle(ServerPlayer player, Vec3 eye, Vec3 end) {
        if (eye.distanceToSqr(end) < .35 * .35) return eye;
        // Offset the visible arc so it leads from the held item toward the crosshair in first person.
        Vec3 forward = player.getLookAngle();
        Vec3 right = forward.cross(new Vec3(0, 1, 0)).normalize();
        double side = player.getMainArm() == HumanoidArm.RIGHT ? .21 : -.21;
        Vec3 start = eye.add(forward.scale(.22)).add(right.scale(side)).add(0, -.20, 0);
        var obstruction = player.serverLevel().clip(
                new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return obstruction.getType() == HitResult.Type.BLOCK && obstruction.getLocation().distanceToSqr(end) > .0001
                ? eye : start;
    }

    private static void showArc(ServerLevel level, Vec3 origin, Vec3 end, boolean impact) {
        int steps = Math.max(1, (int) Math.ceil(origin.distanceTo(end) / .18));
        for (int step = 1; step <= steps; step++) {
            Vec3 point = origin.lerp(end, (double) step / steps);
            level.sendParticles(ARC, point.x, point.y, point.z, 1, 0, 0, 0, 0);
        }
        if (impact) level.sendParticles(ParticleTypes.ELECTRIC_SPARK, end.x, end.y, end.z, 6, .07, .07, .07, .06);
    }
}
