package com.sandrone.cs2fairplay;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class Taser {
    static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath("cs2", "taser"));
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder EPOCH = ScoreHolder.forNameOnly("#epoch");
    private static final String READY = "cs2_taser_ready";
    private static final String ROUND = "cs2_taser_round";
    private static final int RECHARGE = 600;
    private static final double RANGE = 4.0;

    private Taser() {}

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((PlayerInteractEvent.RightClickItem event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
        });
        bus.addListener((PlayerInteractEvent.RightClickBlock event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
        });
        bus.addListener((PlayerInteractEvent.EntityInteract event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
        });
        bus.addListener((PlayerInteractEvent.EntityInteractSpecific event) -> {
            if (handle(event)) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
        });
        bus.addListener((AttackEntityEvent event) -> {
            if (marked(event.getEntity().getMainHandItem())) event.setCanceled(true);
        });
    }

    static boolean marked(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean("cs2_taser");
    }

    private static boolean handle(PlayerInteractEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !marked(event.getItemStack())) return false;
        if (event.getHand() == InteractionHand.MAIN_HAND) fire(player);
        return true;
    }

    private static int score(ServerPlayer p, ScoreHolder holder, String objective) {
        return MatchFairPlay.score(p.getServer(), holder, objective);
    }

    private static boolean eligible(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && score(p, p, "cs2_inmatch") == 1 && score(p, p, "cs2_alive") == 1;
    }

    private static void fire(ServerPlayer p) {
        int state = score(p, STATE, "cs2_state");
        if ((state != 3 && state != 4) || !eligible(p)) return;
        var level = p.serverLevel();
        int now = (int) level.getGameTime();
        int round = score(p, EPOCH, "cs2_health_round");
        if (round <= 0) return;
        var board = p.getScoreboard();
        var ready = board.getObjective(READY);
        var epoch = board.getObjective(ROUND);
        if (ready == null || epoch == null) return;
        int remaining = score(p, p, ROUND) == round ? score(p, p, READY) - now : 0;
        if (remaining > 0) {
            p.displayClientMessage(Component.literal("电击枪充能中 · " + ((remaining + 19) / 20) + " 秒"), true);
            return;
        }
        board.getOrCreatePlayerScore(p, epoch).set(round);
        board.getOrCreatePlayerScore(p, ready).set(now + RECHARGE);
        p.displayClientMessage(Component.literal("电击枪充能中 · 30 秒"), true);

        var origin = p.getEyePosition();
        var end = origin.add(p.getLookAngle().scale(RANGE));
        var block = level.clip(new ClipContext(origin, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        var target = ProjectileUtil.getEntityHitResult(p, origin, block.getLocation(),
                new AABB(origin, block.getLocation()).inflate(.05),
                entity -> entity instanceof ServerPlayer other && eligible(other), RANGE * RANGE + 1.0e-6);
        if (target == null || target.getLocation().distanceToSqr(origin) > RANGE * RANGE
                || target.getLocation().distanceToSqr(origin) > block.getLocation().distanceToSqr(origin)) return;
        var damage = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DAMAGE);
        target.getEntity().hurt(new net.minecraft.world.damagesource.DamageSource(damage, p), 30f);
    }
}
