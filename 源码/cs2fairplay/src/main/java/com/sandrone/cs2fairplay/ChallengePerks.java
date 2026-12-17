package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.common.EffectCure;

final class ChallengePerks {
    enum Perk {
        HEALTH("强健体魄", "最大生命 +%d HP", 4, 8, 12),
        SPEED("轻装上阵", "移速 +%d%%", 8, 12, 16),
        BONUS("后勤保障", "过波积分 +%d%%", 20, 30, 40),
        MEDIC("战地医生", "救援用时减少 %d%%", 50, 60, 70),
        SHIELD("能量护盾", "每波获得 %d 点护盾", 6, 10, 14),
        LAST("不屈意志", "每波前 %d 次致命伤保留 1 HP", 1, 2),
        LIFE("第二生命", "本局累计额外自救 %d 次，每升一级增加 1 次", 1, 2),
        AURA("团队核心", "每 3 秒为 6 格内队友恢复 %d HP", 1, 2, 3),
        FREEZE("时间冻结", "冻结普通与特殊敌人 %d 秒，全队冷却 15 秒，每波至多 2 次", 5, 6, 7),
        MEDKIT("随身急救", "每波可主动恢复 %d HP", 6, 9, 12),
        BARRIER("集体屏障", "每波可为 6 格内行动队员增加 %d 点护盾，总上限 24", 4, 6, 8),
        VITALITY("同心协力", "小队每击败 5 名敌人，自己恢复 %d HP", 2, 3, 4),
        DAMAGE("火力压制", "枪械伤害 +%d%%", 10, 18, 26),
        PIERCE("破甲弹头", "枪械穿甲 +%d 个百分点，上限 100%%", 12, 22, 32),
        RPM("高频扳机", "枪械射速 +%d%%，最高 1600 RPM", 8, 15, 22),
        RELOAD("战术快手", "装填速度 +%d%%", 18, 32, 45);

        final String name;
        private final String format;
        private final int[] values;

        Perk(String name, String format, int... values) {
            this.name = name;
            this.format = format;
            this.values = values;
        }

        int cap() { return values.length; }
        int value(int level) { return level == 0 ? 0 : values[level - 1]; }
        String effectText(int level) {
            return format.formatted(value(level));
        }
        ChallengeStyle style() {
            return switch (this) {
                case DAMAGE, PIERCE, RPM, RELOAD -> ChallengeStyle.FIRE;
                case HEALTH, SHIELD, LAST, LIFE -> ChallengeStyle.WALL;
                case SPEED, MEDKIT, VITALITY, FREEZE -> ChallengeStyle.MOBILE;
                case MEDIC, AURA, BARRIER, BONUS -> ChallengeStyle.SUPPORT;
            };
        }
        boolean gun() { return style() == ChallengeStyle.FIRE; }
        String label(int level) {
            return style().label + " · " + name + " " + level + "/" + cap() + " · " + effectText(level);
        }
    }

    private static final ResourceLocation BONUS = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_boost");
    private static final ResourceLocation DOWNED_SLOW = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_downed");
    private final EnumMap<Perk, Integer> levels = new EnumMap<>(Perk.class);
    private List<Perk> options = List.of();
    int revives, downs, until, protectedUntil, saves;
    int progress;
    UUID helper;
    float shield;
    int last;
    boolean freeze, medkit, barrier;
    static final int SHIELD_CAP = 24;
    private int medicalWave = -1;
    private boolean rerolled;
    private float logoutHealth;
    private int phaseRecoveryAt = -1;
    private int fortifyUntil;

    ChallengeStyle.Progress progress(ChallengeStyle style) {
        int pieces = 0, ranks = 0;
        for (var entry : levels.entrySet()) {
            if (entry.getKey().style() != style) continue;
            pieces++;
            ranks += entry.getValue();
        }
        return new ChallengeStyle.Progress(style, pieces, ranks);
    }

    int styleMask() {
        int mask = 0;
        for (var style : ChallengeStyle.values()) {
            if (progress(style).tier() > 0) mask |= style.bit;
        }
        return mask;
    }

    int movementBonus() {
        return amount(Perk.SPEED) + (progress(ChallengeStyle.MOBILE).tier() >= 1 ? 5 : 0);
    }

    int supportRange() {
        return progress(ChallengeStyle.SUPPORT).tier() == 2 ? 8 : 6;
    }

    int supportRangeSquared() {
        int radius = supportRange();
        return radius * radius;
    }

    int giftRefund(int price) {
        return price > 0 && progress(ChallengeStyle.SUPPORT).tier() >= 1 ? price / 5 : 0;
    }

    void rewardRescue(ChallengePerks teammate) {
        if (teammate == this || progress(ChallengeStyle.SUPPORT).tier() < 2) return;
        grantShield(4);
        teammate.grantShield(4);
    }

    int vitalityHealing(int teamKills) {
        if (teamKills <= 0 || !has(Perk.VITALITY)) return 0;
        boolean advanced = progress(ChallengeStyle.MOBILE).tier() == 2;
        if (teamKills % (advanced ? 4 : 5) != 0) return 0;
        if (advanced) grantShield(1);
        return amount(Perk.VITALITY);
    }

    void onTeamKill(ServerPlayer player, int teamKills) {
        int healing = vitalityHealing(teamKills);
        if (healing > 0) player.heal(healing);
    }

    void triggerFortify(int now) {
        if (progress(ChallengeStyle.WALL).tier() < 2) return;
        grantShield(4);
        fortifyUntil = now + 60;
    }

    void fortify(ServerPlayer player, int now) {
        triggerFortify(now);
        tickResistance(player, now);
    }

    int resistanceTicks(int now) {
        return Math.max(0, fortifyUntil - now);
    }

    // A dedicated NeoForge cure marks only our own instance, including after a playerdata reload.
    // Do not extend, replace or remove resistance supplied by a different source.
    private static EffectCure fortificationCure() {
        return EffectCure.get("cs2fairplay:fortification");
    }

    void tickResistance(ServerPlayer player, int now) {
        if (fortifyUntil == 0 || !player.isAlive() || player.isSpectator()) return;
        int left = resistanceTicks(now);
        if (left == 0) {
            fortifyUntil = 0;
            suspendResistance(player);
            return;
        }
        if (player.hasEffect(MobEffects.DAMAGE_RESISTANCE)) return;
        var buff = new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, left, 0, true, false, true);
        buff.getCures().add(fortificationCure());
        player.addEffect(buff);
    }

    static void suspendResistance(ServerPlayer player) {
        var active = player.getEffect(MobEffects.DAMAGE_RESISTANCE);
        if (active == null || !active.getCures().remove(fortificationCure())) return;
        if (active.getAmplifier() == 0 && active.endsWithin(60) && active.isAmbient() && !active.isVisible())
            player.removeEffect(MobEffects.DAMAGE_RESISTANCE);
    }

    boolean down() { return until != 0; }
    boolean awaitingRecovery() { return phaseRecoveryAt >= 0; }
    int level(Perk p) { return levels.getOrDefault(p, 0); }
    int amount(Perk p) { return p.value(level(p)); }
    boolean has(Perk p) { return level(p) > 0; }
    boolean hasPendingOptions() { return !options.isEmpty(); }
    List<Perk> pendingOptions() { return options; }
    EnumMap<Perk, Integer> ownedLevels() { return levels; }

    boolean upgrade(Perk p) {
        int old = level(p);
        if (old >= p.cap()) return false;
        levels.put(p, old + 1);
        if (p == Perk.LIFE) revives++;
        return true;
    }

    void describe(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("§6本局强化 · 已有 " + levels.size() + " 种 · 剩余自救 " + revives + " 次"));
        levels.forEach((perk, rank) -> player.sendSystemMessage(Component.literal(
                (rank == perk.cap() ? "§a满级 " : "§b") + perk.label(rank))));
        for (var style : ChallengeStyle.values()) {
            var owned = progress(style);
            player.sendSystemMessage(Component.literal("§6" + owned.summary()));
            player.sendSystemMessage(Component.literal(owned.line(1) + "  " + owned.line(2)));
        }
    }

    String activeSkillsSummary() {
        var ready = new ArrayList<String>(3);
        if (medkit) ready.add("急救");
        if (barrier) ready.add("屏障");
        if (freeze) ready.add("冻结");
        return ready.isEmpty() ? "" : String.join("/", ready);
    }

    private ArrayList<Perk> available(boolean solo) {
        var available = new ArrayList<>(List.of(Perk.values()));
        available.removeIf(p -> level(p) >= p.cap());
        if (solo) available.removeAll(List.of(Perk.MEDIC, Perk.AURA, Perk.BARRIER));
        return available;
    }

    boolean canUpgrade(boolean solo) { return !available(solo).isEmpty(); }
    boolean rerolled() { return hasPendingOptions() && rerolled; }

    // A reroll orders new candidates first. Preserve the first new option even when
    // the only unfinished gun perk has to be carried over from the previous offer.
    private static List<Perk> select(ArrayList<Perk> candidates, Random rng, boolean replacing) {
        if (candidates.size() > 3 && candidates.subList(0, 3).stream().noneMatch(Perk::gun)) {
            for (int i = 3; i < candidates.size(); i++) {
                if (!candidates.get(i).gun()) continue;
                Collections.swap(candidates, i, replacing ? 1 + rng.nextInt(2) : rng.nextInt(3));
                break;
            }
        }
        return List.copyOf(candidates.subList(0, Math.min(3, candidates.size())));
    }

    List<Perk> draw(Random random, boolean solo) {
        var pool = available(solo);
        Collections.shuffle(pool, random);
        return select(pool, random, false);
    }

    boolean hasAlternative(boolean solo) {
        return hasPendingOptions() && available(solo).stream().anyMatch(p -> !options.contains(p));
    }

    boolean reroll(long seed, boolean solo) {
        if (rerolled || !hasPendingOptions()) return false;
        var pool = available(solo);
        var old = new ArrayList<>(pool);
        old.retainAll(options);
        pool.removeAll(options);
        if (pool.isEmpty()) return false;
        var rng = new Random(seed);
        Collections.shuffle(pool, rng);
        Collections.shuffle(old, rng);
        pool.addAll(old);
        options = select(pool, rng, true);
        rerolled = true;
        return true;
    }

    void prepareOffer(Random random, boolean solo) {
        if (hasPendingOptions()) return;
        options = draw(random, solo);
        rerolled = false;
    }

    void offer(ServerPlayer player, Random random, boolean solo) {
        prepareOffer(random, solo);
        reopenOffer(player);
    }

    boolean reopenOffer(ServerPlayer player) {
        if (options.isEmpty()) return false;
        sendOfferChat(player);
        ChallengeMenu.openPerks(player, this);
        return true;
    }

    private void sendOfferChat(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("§6本局强化 · 点击面板或下方选项领取，超时自动选第一项 ")
                .append(button("打开强化面板", "pick")));
        for (int i = 0; i < options.size(); i++) {
            Perk perk = options.get(i);
            String prefix = has(perk) ? "升级 " : "新选 ";
            player.sendSystemMessage(button(prefix + perk.label(level(perk) + 1), "pick " + (i + 1)));
        }
    }

    private static Component skillButton(String text, String action) {
        return Component.empty().append(button(text, action)).append(" §7(")
                .append(Component.keybind("key.cs2fairplay.skill." + action)).append("§7)");
    }

    static Component button(String text, String action) {
        return Component.literal("§b[" + text + "]").withStyle(style ->
                style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2challenge " + action)));
    }

    Perk claim(int index) {
        if (index < 1 || index > options.size()) return null;
        Perk selected = options.get(index - 1);
        if (!upgrade(selected)) return null;
        options = List.of();
        return selected;
    }

    boolean choose(ServerPlayer p, int index) {
        if (index < 1 || index > options.size()) return false;
        var style = options.get(index - 1).style();
        int previous = progress(style).tier();
        Perk selected = claim(index);
        if (selected == null) return false;
        int rank = level(selected);
        apply(p);
        if (selected == Perk.HEALTH) p.heal(selected.value(rank) - selected.value(rank - 1));
        if (p.containerMenu instanceof ChallengeMenu) p.closeContainer();
        p.sendSystemMessage(Component.literal((rank == selected.cap() ? "§a已满级 · " : "§a已强化 · ") + selected.label(rank)));
        var owned = progress(style);
        if (owned.tier() > previous) {
            p.sendSystemMessage(Component.literal("§6羁绊激活 · " + owned.summary() + "  " + owned.line(owned.tier())));
        }
        return true;
    }

    void begin(ServerPlayer p, boolean fullWaveStart, int wave) {
        choose(p, 1);
        resetWave(ChallengeMode.ticks(p), fullWaveStart);
        consumeMedicalShield(wave);
        if (medkit || barrier || freeze) {
            var row = Component.literal("§b本波主动技能 · ");
            if (medkit) row.append(skillButton("急救 +" + amount(Perk.MEDKIT) + " HP", "heal")).append(" ");
            if (barrier) row.append(skillButton(supportRange() + " 格内护盾 +" + amount(Perk.BARRIER), "barrier")).append(" ");
            if (freeze) row.append(skillButton("冻结 " + amount(Perk.FREEZE) + " 秒", "freeze")).append(" ");
            row.append(button("技能面板", "skills"));
            p.sendSystemMessage(row);
        }
    }

    void resetWave(int now, boolean fullWaveStart) {
        logoutHealth = 0;
        clearDownState();
        downs = 0;
        // A late arrival gets brief protection, never a previous wave's unused charges.
        shield = fullWaveStart ? amount(Perk.SHIELD) : 0;
        if (fullWaveStart && progress(ChallengeStyle.WALL).tier() >= 1) grantShield(2);
        last = fullWaveStart ? amount(Perk.LAST) : 0;
        medkit = fullWaveStart && has(Perk.MEDKIT);
        barrier = fullWaveStart && has(Perk.BARRIER);
        freeze = fullWaveStart && has(Perk.FREEZE);
        protectedUntil = fullWaveStart ? 0 : now + 60;
    }

    void disconnect(float standingHealth) {
        resetHelp();
        logoutHealth = !down() && has(Perk.HEALTH) ? standingHealth : 0;
    }

    float rejoinHealth(float loaded, float loadedMax, float restoredMax) {
        float saved = logoutHealth;
        logoutHealth = 0;
        // Vanilla loads health before transient modifiers. Restore only HP clipped by that cap.
        if (down() || loaded <= 0 || loaded != loadedMax || saved <= loaded) return loaded;
        return Math.min(saved, restoredMax);
    }

    int reward(int base) {
        return Math.clamp(base + (long) base * amount(Perk.BONUS) / 100, 0, Integer.MAX_VALUE);
    }

    float grantShield(int points) {
        float added = Math.min(Math.max(0, SHIELD_CAP - shield), Math.max(0, points));
        shield += added;
        return added;
    }

    // Book against the upcoming wave, never against a leftover shield from the last wave.
    boolean reserveMedicalShield(int wave) {
        if (wave <= 0 || wave <= medicalWave) return false;
        medicalWave = wave;
        return true;
    }

    void consumeMedicalShield(int wave) {
        if (medicalWave == wave) grantShield(4);
        if (medicalWave <= wave) medicalWave = -1;
    }

    void apply(ServerPlayer p) {
        ChallengeGuns.sync(p, level(Perk.DAMAGE), level(Perk.PIERCE), level(Perk.RPM), level(Perk.RELOAD));
        if (has(Perk.HEALTH)) p.getAttribute(Attributes.MAX_HEALTH).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, amount(Perk.HEALTH), AttributeModifier.Operation.ADD_VALUE));
        int speed = movementBonus();
        if (speed != 0) p.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, speed / 100.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        tickResistance(p, ChallengeMode.ticks(p));
    }

    // Persist ownership alongside the return state so crash recovery leaves pre-existing glow alone.
    static boolean updateGlow(CompoundTag saved, boolean glowing, boolean downed) {
        if (downed && !glowing) {
            saved.putBoolean("downedGlow", true);
            return true;
        }
        if (!downed && saved.getBoolean("downedGlow")) {
            saved.remove("downedGlow");
            return false;
        }
        return glowing;
    }

    void applyDowned(ServerPlayer p) {
        ProneServer.reset(p);
        p.stopUsingItem();
        maintainDownedPose(p);
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(
                    DOWNED_SLOW, -0.80, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        ChallengeMode.setDownedGlow(p, true);
    }

    static void maintainDownedPose(ServerPlayer p) {
        p.setSprinting(false);
        if (p.getForcedPose() != Pose.SWIMMING) p.setForcedPose(Pose.SWIMMING);
        if (p.getPose() != Pose.SWIMMING) p.setPose(Pose.SWIMMING);
    }

    static void clearDowned(ServerPlayer p) {
        p.setForcedPose(null);
        ProneServer.reset(p);
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(DOWNED_SLOW);
        ChallengeMode.setDownedGlow(p, false);
    }

    void resetHelp() { helper = null; progress = 0; }

    int rescuePercent(ChallengePerks rescuer) {
        return Math.min(100, progress * 100 / (100 - rescuer.amount(Perk.MEDIC)));
    }

    void clearDownState() {
        until = 0;
        phaseRecoveryAt = -1;
        resetHelp();
    }

    void startDown(int now) {
        startDown(now, 600);
    }

    void startDown(int now, int durationTicks) {
        clearDownState();
        downs++;
        until = now + Math.max(100, durationTicks);
    }

    // Crossing a phase boundary is a one-time recovery, including for absent players.
    boolean queuePhaseRecovery(int now) {
        if (!down() || now >= until) return false;
        clearDownState();
        phaseRecoveryAt = now;
        return true;
    }

    void finishRecovery(int now) {
        int at = awaitingRecovery() ? phaseRecoveryAt : now;
        clearDownState();
        protectedUntil = at + 60;
    }

    int recoveryHealth() {
        return 8;
    }

    void recover(ServerPlayer p, int now) {
        boolean rescued = down() && !awaitingRecovery();
        finishRecovery(now);
        if (rescued) fortify(p, now);
        clearDowned(p);
        p.setHealth(Math.min(recoveryHealth(), p.getMaxHealth()));
        int seconds = (protectedUntil - now + 19) / 20;
        var message = Component.literal("§a已恢复行动" + (seconds > 0 ? " · " + seconds + " 秒保护" : ""));
        p.sendSystemMessage(message);
        p.displayClientMessage(message, true);
    }

    static void clear(ServerPlayer p) {
        clearDowned(p);
        ChallengeGuns.clear(p);
        suspendResistance(p);
        // Legacy transient modifiers may still exist on an entity restored across an upgrade.
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).removeModifier(BONUS);
        p.getAttribute(Attributes.STEP_HEIGHT).removeModifier(BONUS);
        p.getAttribute(Attributes.JUMP_STRENGTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MAX_HEALTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(BONUS);
    }
}
