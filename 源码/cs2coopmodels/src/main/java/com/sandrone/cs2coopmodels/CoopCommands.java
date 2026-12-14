package com.sandrone.cs2coopmodels;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Server commands for artists and developers to preview Co-op enemy models, toggle animation states,
 * verify TaCZ body/head hitboxes, and hot-reload cs2coopmodels-profiles.json.
 */
public final class CoopCommands {
    private static final SuggestionProvider<CommandSourceStack> VARIANT_SUGGESTIONS =
            (ctx, builder) -> SharedSuggestionProvider.suggest(CoopProfile.all().keySet(), builder);
    private static final List<String> PREVIEW_STATES = List.of("normal", "casting", "charging", "phase1",
            "phase2", "phase3", "shield", "pulse", "resistance1", "resistance2", "resistance3", "frozen");

    private CoopCommands() {}

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2coop")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("list").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "§6[CS2CoopModels] 已加载兵种配置 (" + CoopProfile.all().size() + "): §f"
                                    + String.join(", ", CoopProfile.all().keySet())
                                    + " §7| 当前追踪实体: " + CoopEnemyTracker.trackedCount()), false);
                    return CoopProfile.all().size();
                }))
                .then(Commands.literal("reload").executes(ctx -> {
                    int loaded = CoopProfile.reloadFromDisk();
                    if (loaded < 0) {
                        ctx.getSource().sendFailure(Component.literal("§c重载 " + CoopProfile.CONFIG_FILE + " 失败，请检查 JSON 语法。"));
                        return 0;
                    }
                    int updated = CoopEnemyTracker.reapplyAllProfiles();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "§a已重载 " + CoopProfile.CONFIG_FILE + "（" + loaded + " 个配置），并同步刷新 " + updated + " 个已追踪实体。"), false);
                    return 1;
                }))
                .then(Commands.literal("dummy")
                        .then(Commands.argument("variant", StringArgumentType.word())
                                .suggests(VARIANT_SUGGESTIONS)
                                .executes(ctx -> spawnDummy(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "variant"), false))
                                .then(Commands.argument("walking", BoolArgumentType.bool())
                                        .executes(ctx -> spawnDummy(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "variant"),
                                                BoolArgumentType.getBool(ctx, "walking"))))))
                .then(Commands.literal("state")
                        .then(Commands.argument("state", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(PREVIEW_STATES, builder))
                                .executes(ctx -> setNearbyDummyState(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "state")))))
                .then(Commands.literal("clear").executes(ctx -> clearDummies(ctx.getSource()))));
    }

    private static int spawnDummy(CommandSourceStack source, String rawVariant, boolean walking) {
        String variant = CoopVariant.normalize(rawVariant);
        if (variant.isEmpty()) {
            source.sendFailure(Component.literal("§c无效的兵种 ID：" + rawVariant));
            return 0;
        }
        ServerLevel level = source.getLevel();
        Vec3 pos = source.getPosition();
        float yaw = 0f;
        if (source.getEntity() instanceof ServerPlayer player) {
            Vec3 look = player.getLookAngle();
            pos = player.position().add(look.x * 3.0, 0.0, look.z * 3.0);
            yaw = player.getYRot() + 180.0f;
        }
        boolean useHusk = variant.equals(CoopVariant.HEAVY)
                || variant.equals(CoopVariant.ELITE)
                || variant.equals(CoopVariant.BOSS);
        Zombie dummy = useHusk ? EntityType.HUSK.create(level) : EntityType.ZOMBIE.create(level);
        if (dummy == null) return 0;

        dummy.moveTo(pos.x, pos.y, pos.z, yaw, 0f);
        dummy.yBodyRot = yaw;
        dummy.yHeadRot = yaw;
        dummy.setBaby(false);
        dummy.setPersistenceRequired();
        dummy.setCanPickUpLoot(false);
        dummy.setNoAi(!walking);
        if (dummy.getAttribute(Attributes.MAX_HEALTH) != null) {
            dummy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200.0);
            dummy.setHealth(200.0f);
        }
        dummy.setCustomName(Component.literal("§e[预览] " + variant));
        dummy.setCustomNameVisible(true);
        dummy.getPersistentData().putString(CoopVariant.EXPLICIT_VARIANT_TAG, variant);
        dummy.getPersistentData().putInt(CoopVariant.EXPLICIT_ANIM_TAG, CoopVariant.FLAG_DUMMY);
        if (!level.addFreshEntity(dummy)) return 0;

        CoopEnemyTracker.registerOrRefresh(dummy, variant);
        CoopProfile profile = CoopProfile.get(variant);
        source.sendSuccess(() -> Component.literal(
                "§a已生成预览假人 §f" + variant + " §7(scale=" + profile.scale()
                        + ", body=" + profile.bodyWidth() + "x" + profile.bodyHeight()
                        + ", AI=" + (walking ? "开启" : "静止")
                        + ") · 客户端可执行 §b/cs2coopclient hitbox §7查看 TaCZ 命中盒"), false);
        return 1;
    }

    private static int setNearbyDummyState(CommandSourceStack source, String state) {
        int extra = switch (state.toLowerCase(java.util.Locale.ROOT)) {
            case "normal" -> 0;
            case "casting" -> CoopVariant.FLAG_CASTING;
            case "charging" -> CoopVariant.FLAG_CHARGING;
            case "phase1" -> CoopVariant.withPhase(0, 1);
            case "phase2" -> CoopVariant.withPhase(0, 2);
            case "phase3" -> CoopVariant.withPhase(0, 3);
            case "shield" -> CoopVariant.withPhase(CoopVariant.FLAG_SHIELD, 1);
            case "pulse" -> CoopVariant.FLAG_PULSE;
            case "resistance1" -> CoopVariant.withResistance(0, 1);
            case "resistance2" -> CoopVariant.withResistance(0, 2);
            case "resistance3" -> CoopVariant.withResistance(0, 3);
            case "frozen" -> CoopVariant.FLAG_FROZEN;
            default -> -1;
        };
        if (extra < 0) {
            source.sendFailure(Component.literal("§c未知状态：" + state + "（可选: " + String.join(", ", PREVIEW_STATES) + "）"));
            return 0;
        }
        AABB area = AABB.ofSize(source.getPosition(), 32, 16, 32);
        List<Zombie> dummies = source.getLevel().getEntitiesOfClass(Zombie.class, area,
                z -> (z.getPersistentData().getInt(CoopVariant.EXPLICIT_ANIM_TAG) & CoopVariant.FLAG_DUMMY) != 0);
        if (dummies.isEmpty()) {
            source.sendFailure(Component.literal("§c附近 16 格内没有预览假人。"));
            return 0;
        }
        for (Zombie dummy : dummies) {
            int flags = CoopVariant.FLAG_DUMMY | extra;
            dummy.getPersistentData().putInt(CoopVariant.EXPLICIT_ANIM_TAG, flags);
            String variant = dummy.getPersistentData().getString(CoopVariant.EXPLICIT_VARIANT_TAG);
            CoopEnemyTracker.registerOrRefresh(dummy, variant);
        }
        source.sendSuccess(() -> Component.literal("§a已将附近 " + dummies.size() + " 个预览假人切换为状态：§f" + state), false);
        return dummies.size();
    }

    private static int clearDummies(CommandSourceStack source) {
        AABB area = AABB.ofSize(source.getPosition(), 128, 64, 128);
        List<Zombie> dummies = source.getLevel().getEntitiesOfClass(Zombie.class, area,
                z -> (z.getPersistentData().getInt(CoopVariant.EXPLICIT_ANIM_TAG) & CoopVariant.FLAG_DUMMY) != 0);
        for (Zombie dummy : dummies) {
            dummy.discard();
        }
        source.sendSuccess(() -> Component.literal("§a已清除 " + dummies.size() + " 个预览假人。"), false);
        return dummies.size();
    }
}
