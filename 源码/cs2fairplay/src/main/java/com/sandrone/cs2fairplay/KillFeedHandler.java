package com.sandrone.cs2fairplay;

import java.util.List;
import java.util.Optional;

import com.sandrone.cs2grenade.GrenadeExplosionDamageSource;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/**
 * 精确击杀播报：直接读取 DamageSource 的因果实体，不再依赖数据包的
 * “最近击杀者”全局标签，因此同 tick 连杀、同归于尽和投掷物击杀都不会错配。
 */
public final class KillFeedHandler {
    private static final ResourceLocation TACZ_BULLET = ResourceLocation.fromNamespaceAndPath("tacz", "bullet");
    private static final ResourceLocation TACZ_GUN = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");
    private static final ResourceLocation ZERO_TIME = ResourceLocation.fromNamespaceAndPath("claymore", "zerotime");
    private static final ResourceLocation CEREMONIAL_SWORD = ResourceLocation.fromNamespaceAndPath("claymore", "ceremonial_sword");
    private static final ResourceLocation KILL_REWARD = ResourceLocation.fromNamespaceAndPath("cs2", "kill_reward");
    private static final ResourceKey<DamageType> FIRE_DAMAGE = ResourceKey.create(
            Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath("cs2", "fire"));

    private KillFeedHandler() {
    }

    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity victimEntity = event.getEntity();
        if (!(victimEntity instanceof ServerPlayer victim)) {
            return;
        }
        DamageSource source = event.getSource();
        TaczHitAttribution.Hit gunHit = TaczHitAttribution.consume(victim, source);
        if (Deathmatch.death(victim, source, gunHit)) {
            return;
        }
        MinecraftServer server = victim.getServer();
        if (server == null || !isInMatch(server, victim)) {
            return;
        }

        int state = score(server, "cs2_state", "#state");
        if (state != 3 && state != 4) {
            return;
        }

        BombMatchTracker.endLife(server, victim);

        Entity attackerEntity = sourceAttacker(source);
        if (gunHit != null) {
            attackerEntity = gunHit.attacker();
        }
        boolean selfKill = attackerEntity == victim && isGrenadeDamage(source);
        ServerPlayer killer = attackerEntity instanceof ServerPlayer p && p != victim ? p : null;
        int victimTeam = team(server, victim);
        int killerTeam = killer == null ? 0 : team(server, killer);

        ItemStack weapon = source.getWeaponItem();
        ResourceLocation gunId = gunHit != null ? gunHit.gunId() : lethalGunId(source, weapon);
        Component message = buildMessage(source, victim, victimTeam, killer, killerTeam, selfKill,
                source.is(Taser.DAMAGE) ? Component.literal("电击枪") : weaponLabel(source, weapon, gunId));
        for (ServerPlayer receiver : server.getPlayerList().getPlayers()) {
            if (isInMatch(server, receiver) || MatchFairPlay.competitiveCaster(receiver)) {
                receiver.sendSystemMessage(message);
            }
        }

        boolean playerKill = killer != null && isInMatch(server, killer) && (killerTeam == 1 || killerTeam == 2)
                && (victimTeam == 1 || victimTeam == 2);
        boolean enemyKill = playerKill && killerTeam != victimTeam;
        if (playerKill || attackerEntity == victim) {
            // 自伤和友伤只掉枪，敌方击杀额外掉落一件投掷物。
            String lootCommand = enemyKill ? "drop_enemy_loot" : "drop_death_gun";
            var commands = server.getCommands();
            if (commands.getDispatcher().findNode(List.of("cs2shop", lootCommand)) != null) {
                commands.performPrefixedCommand(
                        victim.createCommandSourceStack().withPermission(4).withSuppressedOutput(), "cs2shop " + lootCommand);
            }
        }

        if (enemyKill) {
            // 友伤保留播报，只有击杀敌方参赛者计入击杀统计。
            command(server, "scoreboard players add " + killer.getScoreboardName() + " cs2_kills 1");
            command(server, "scoreboard players add " + killer.getScoreboardName() + " cs2_round_kills 1");
            boolean grenadeKill = isGrenadeDamage(source);
            boolean meleeKill = !grenadeKill && (ZERO_TIME.equals(gunId) || CEREMONIAL_SWORD.equals(gunId)
                    || (gunHit == null && source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() == killer));
            boolean headshotKill = !grenadeKill && !meleeKill && gunHit != null && gunHit.headshot();
            if (grenadeKill) {
                command(server, "scoreboard players add " + killer.getScoreboardName() + " cs2_grenade_kills 1");
            } else if (headshotKill) {
                command(server, "scoreboard players add " + killer.getScoreboardName() + " cs2_headshot_kills 1");
            } else if (meleeKill) {
                command(server, "scoreboard players add " + killer.getScoreboardName() + " cs2_melee_kills 1");
            }
            BombMatchTracker.recordEnemyKill(server, killer, victim, killerTeam, victimTeam,
                    grenadeKill, meleeKill, headshotKill, source, gunHit);
            // 击杀奖金/CT 团队击杀仍由数据包计算；同队击杀不会获得奖金。
            String rewardCommand;
            if (source.is(Taser.DAMAGE)) {
                rewardCommand = "function cs2:econ/kill/reward_taser";
                var sound = net.minecraft.sounds.SoundEvent.createVariableRangeEvent(
                        ResourceLocation.fromNamespaceAndPath("cs2", "taser.kill"));
                victim.serverLevel().playSound(null, victim.getX(), victim.getY(), victim.getZ(), sound,
                        net.minecraft.sounds.SoundSource.PLAYERS, .85f, 1f);
            } else if (isGrenadeDamage(source)) {

                String enemyTeam = victimTeam == 1 ? "cs2_ct" : "cs2_t";
                rewardCommand = "execute if entity @s[team=" + enemyTeam + "] run function cs2:econ/kill/reward_grenade";
            } else {
                CompoundTag reward = new CompoundTag();
                reward.putString("gun", gunId == null ? "" : gunId.toString());
                Entity bullet = gunHit != null ? gunHit.bullet() : source.getDirectEntity();
                if (TaczHitAttribution.isP90HollowPoint(gunId, bullet)) {
                    reward.putBoolean("p90_hollow_point", true);
                }
                server.getCommandStorage().set(KILL_REWARD, reward);
                rewardCommand = "function cs2:econ/kill/" + (victimTeam == 1 ? "on_t" : "on_ct");
            }
            server.getCommands().performPrefixedCommand(
                    killer.createCommandSourceStack().withPermission(4).withSuppressedOutput(),
                    rewardCommand
            );
        } else if (playerKill) {
            BombMatchTracker.recordTeamKill(server, killer, victim, killerTeam);
            server.getCommands().performPrefixedCommand(
                    killer.createCommandSourceStack().withPermission(4).withSuppressedOutput(),
                    "function cs2:econ/kill/team_kill_penalty"
            );
        } else {
            BombMatchTracker.recordOtherDeath(server, victim, victimTeam);
        }
    }

    private static Component buildMessage(DamageSource source, ServerPlayer victim, int victimTeam,
                                          ServerPlayer killer, int killerTeam, boolean selfKill, Component weapon) {
        if (selfKill) {
            return selfUtilityMessage(source, victim);
        }
        if (killer == null) {
            return victim.getCombatTracker().getDeathMessage();
        }
        boolean teamKill = victimTeam == killerTeam && victimTeam != 0;
        MutableComponent result = Component.empty();
        if (teamKill) {
            result.append(Component.literal("[友伤] ").withStyle(ChatFormatting.DARK_RED));
        }
        result.append(teamTag(killer.getScoreboard(), killerTeam))
                .append(killer.getDisplayName());
        if (weapon != null) {
            result.append(Component.literal(" [").withStyle(ChatFormatting.GRAY))
                    .append(weapon)
                    .append(Component.literal("] ").withStyle(ChatFormatting.GRAY));
        } else {
            result.append(Component.literal(" "));
        }
        result.append(Component.literal("击杀了 ").withStyle(ChatFormatting.GRAY))
                .append(teamTag(victim.getScoreboard(), victimTeam))
                .append(victim.getDisplayName());
        return result;
    }

    static Component pveDeath(ServerPlayer victim, DamageSource source) {
        Entity actor = sourceAttacker(source);
        if (actor instanceof Projectile projectile && projectile.getOwner() != null) actor = projectile.getOwner();
        if (actor == null || !actor.getTags().contains("cs2_expedition_bot")) return null;
        var gun = lethalGunId(source, null);
        Component label;
        if (isGrenadeDamage(source) || gun != null) label = weaponLabel(source, null, gun);
        else if (source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) label = Component.literal("爆炸");
        else if (source.getDirectEntity() instanceof Projectile) label = Component.literal("投掷物");
        else label = Component.literal("近战");
        return victim.getDisplayName().copy().append(" 被 ").append(actor.getName())
                .append(" [").append(label).append("] 击杀");
    }

    static Entity sourceAttacker(DamageSource source) {
        Entity direct = source.getDirectEntity();
        if (source.getEntity() != null) return source.getEntity();
        if (isGrenadeDamage(source) && direct instanceof net.minecraft.world.entity.projectile.Projectile projectile
                && projectile.getOwner() != null) return projectile.getOwner();
        // CS2 HE stores the thrower as the direct entity, while fire stores its cause.
        return direct;
    }

    private static Component selfUtilityMessage(DamageSource source, LivingEntity victim) {
        boolean fire = source.is(FIRE_DAMAGE);
        return Component.empty().append(victim.getDisplayName())
                .append(Component.literal(" 被自己的").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(fire ? "燃烧瓶" : "手雷").withStyle(ChatFormatting.GOLD))
                .append(Component.literal(fire ? "烧死了" : "炸死了").withStyle(ChatFormatting.GRAY));
    }

    static Component deathmatchMessage(DamageSource source, LivingEntity victim, Entity killer,
                                       boolean friendly, TaczHitAttribution.Hit hit) {
        if (isGrenadeDamage(source) && sourceAttacker(source) == victim) return selfUtilityMessage(source, victim);
        if (killer == null) {
            if (victim instanceof ServerPlayer player) return player.getCombatTracker().getDeathMessage();
            return source.getLocalizedDeathMessage(victim);
        }
        ItemStack weapon = source.getWeaponItem();
        var gun = hit == null ? lethalGunId(source, weapon) : hit.gunId();
        var label = source.is(Taser.DAMAGE) ? Component.literal("电击枪") : weaponLabel(source, weapon, gun);
        var result = Component.empty();
        if (friendly) result.append(Component.literal("[友伤] ").withStyle(ChatFormatting.DARK_RED));
        result.append(killer.getDisplayName());
        if (label != null) result.append(Component.literal(" [").withStyle(ChatFormatting.GRAY))
                .append(label).append(Component.literal("]").withStyle(ChatFormatting.GRAY));
        if (hit != null && hit.headshot()) result.append(Component.literal(" [爆头]").withStyle(ChatFormatting.GOLD));
        return result.append(Component.literal(" 击杀了 ").withStyle(ChatFormatting.GRAY)).append(victim.getDisplayName());
    }

    private static ResourceLocation lethalGunId(DamageSource source, ItemStack weapon) {
        Entity direct = source.getDirectEntity();
        if (direct != null && TACZ_BULLET.equals(BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType()))) {
            // TACZ stores the firing gun on the projectile. Keep TACZ optional for standalone builds.
            try {
                if (direct.getClass().getMethod("getGunId").invoke(direct) instanceof ResourceLocation gunId) {
                    return gunId;
                }
            } catch (ReflectiveOperationException ignored) {
                // Unknown TACZ versions fall back to the default reward.
            }
            return null;
        }
        if (weapon != null && TACZ_GUN.equals(BuiltInRegistries.ITEM.getKey(weapon.getItem()))) {
            CustomData data = weapon.get(DataComponents.CUSTOM_DATA);
            if (data != null) {
                String gunId = data.copyTag().getString("GunId");
                return gunId.isEmpty() ? null : ResourceLocation.tryParse(gunId);
            }
        }
        return null;
    }

    static MutableComponent gunName(ResourceLocation gunId) {
        // The common index carries the translation key on a dedicated server.
        // Keep TaCZ optional and show the known ID when its index cannot supply a name.
        try {
            Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
            if (api.getMethod("getCommonGunIndex", ResourceLocation.class).invoke(null, gunId)
                    instanceof Optional<?> entry && entry.isPresent()) {
                Object index = entry.get();
                Object config = index.getClass().getMethod("getPojo").invoke(index);
                if (config != null && config.getClass().getMethod("getName").invoke(config)
                        instanceof String name && !name.isBlank()) {
                    return Component.translatableWithFallback(name, gunId.toString());
                }
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
            // A different TaCZ build can still have a usable projectile ID.
        }
        return Component.literal(gunId.toString());
    }

    static ResourceLocation resolveGunId(DamageSource source, ItemStack weapon) {
        return lethalGunId(source, weapon);
    }

    static boolean isHighExplosiveDamage(DamageSource source) {
        return isHighExplosive(source);
    }

    static boolean isFireDamage(DamageSource source) {
        return source.is(FIRE_DAMAGE);
    }

    private static boolean isGrenadeDamage(DamageSource source) {
        return isHighExplosive(source) || source.is(FIRE_DAMAGE);
    }

    private static boolean isHighExplosive(DamageSource source) {
        return ModList.get().isLoaded("cs2grenade") && GrenadeIntegration.isHighExplosive(source);
    }

    private static final class GrenadeIntegration {
        static boolean isHighExplosive(DamageSource source) {
            return source instanceof GrenadeExplosionDamageSource;
        }
    }

    private static Component weaponLabel(DamageSource source, ItemStack weapon, ResourceLocation gunId) {
        if (isHighExplosive(source)) {
            return Component.literal("高爆手雷").withStyle(ChatFormatting.GOLD);
        }
        if (source.is(FIRE_DAMAGE)) {
            return Component.literal("燃烧弹").withStyle(ChatFormatting.GOLD);
        }
        if (gunId != null) {
            return gunName(gunId).withStyle(ChatFormatting.YELLOW);
        }
        // 伤害源未记录武器时省略名称，避免把命中前换到手上的物品当成凶器。
        if (weapon == null || weapon.isEmpty()) {
            return null;
        }
        return weapon.getHoverName().copy().withStyle(ChatFormatting.YELLOW);
    }

    private static Component teamTag(net.minecraft.world.scores.Scoreboard board, int team) {
        return switch (team) {
            case 1 -> Component.literal("[T] ").withStyle(Deathmatch.Side.T.color(board));
            case 2 -> Component.literal("[CT] ").withStyle(Deathmatch.Side.CT.color(board));
            default -> Component.literal("[?] ").withStyle(ChatFormatting.GRAY);
        };
    }

    private static boolean isInMatch(MinecraftServer server, ServerPlayer player) {
        return score(server, "cs2_inmatch", player.getScoreboardName()) == 1;
    }

    private static int team(MinecraftServer server, ServerPlayer player) {
        return score(server, "cs2_team", player.getScoreboardName());
    }

    private static String teamName(ServerPlayer player) {
        return player.getTeam() == null ? "" : player.getTeam().getName();
    }

    private static int score(MinecraftServer server, String objectiveName, String holderName) {
        Scoreboard scoreboard = server.getScoreboard();
        Objective objective = scoreboard.getObjective(objectiveName);
        if (objective == null) {
            return 0;
        }
        return scoreboard.getOrCreatePlayerScore(ScoreHolder.forNameOnly(holderName), objective).get();
    }

    private static void command(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withPermission(4).withSuppressedOutput(),
                command
        );
    }
}
