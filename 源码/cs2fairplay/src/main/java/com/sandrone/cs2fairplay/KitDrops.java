package com.sandrone.cs2fairplay;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;

final class KitDrops {
    private static final String TAG = "cs2_defuse_kit_drop";
    private static final String ROUND = "Cs2DefuseKitRound";
    private static final ScoreHolder EPOCH = ScoreHolder.forNameOnly("#epoch");
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");

    private KitDrops() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, KitDrops::onDeath);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, KitDrops::pickup);
    }

    private static int score(ServerPlayer p, ScoreHolder holder, String objective) {
        return MatchFairPlay.score(p.getServer(), holder, objective);
    }

    private static boolean active(ServerPlayer p) {
        int phase = score(p, STATE, "cs2_state");
        return phase >= 2 && phase <= 4 && score(p, p, "cs2_inmatch") == 1
                && score(p, p, "cs2_team") == 2;
    }

    private static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !active(p) || score(p, p, "cs2_kit") != 1) return;
        ServerLevel level = p.serverLevel();
        int round = score(p, EPOCH, "cs2_health_round");
        if (round <= 0 || p.getY() < level.getMinBuildHeight()
                || !level.getWorldBorder().isWithinBounds(p.blockPosition())) return;
        var kit = new ItemStack(Items.SHEARS);
        kit.set(DataComponents.CUSTOM_NAME, Component.literal("拆弹钳"));
        kit.set(DataComponents.CUSTOM_MODEL_DATA, new net.minecraft.world.item.component.CustomModelData(721003));
        CustomData.update(DataComponents.CUSTOM_DATA, kit, tag -> tag.putBoolean(TAG, true));
        var item = new ItemEntity(level, p.getX(), p.getY() + .12, p.getZ(), kit);
        item.addTag(TAG);
        item.setDefaultPickUpDelay();
        item.getPersistentData().putInt(ROUND, round);
        if (level.addFreshEntity(item)) setKit(p, 0);
    }

    private static void pickup(ItemEntityPickupEvent.Pre event) {
        var item = event.getItemEntity();
        if (!item.getTags().contains(TAG)) return;
        event.setCanPickup(TriState.FALSE);
        if (!(event.getPlayer() instanceof ServerPlayer p) || !p.isAlive() || p.isSpectator()) return;
        int phase = score(p, STATE, "cs2_state");
        if (phase < 2 || phase > 4 || item.getPersistentData().getInt(ROUND) != score(p, EPOCH, "cs2_health_round")) {
            item.discard();
            return;
        }
        if (!active(p) || score(p, p, "cs2_alive") != 1 || score(p, p, "cs2_kit") == 1) return;
        setKit(p, 1);
        item.discard();
        p.displayClientMessage(Component.literal("已拾取拆弹钳"), true);
    }

    private static void setKit(ServerPlayer p, int count) {
        var board = p.getScoreboard();
        var objective = board.getObjective("cs2_kit");
        if (objective != null) board.getOrCreatePlayerScore(p, objective).set(count);
    }
}
