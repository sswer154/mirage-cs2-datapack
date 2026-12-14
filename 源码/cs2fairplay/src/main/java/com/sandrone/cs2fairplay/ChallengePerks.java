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
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

final class ChallengePerks {
    enum Perk {
        HEALTH("强健体魄", "最大生命 +%d HP", 4, 8, 12),
        SPEED("轻装上阵", "移速 +%d%%", 8, 12, 16),
        BONUS("后勤保障", "过波积分 +%d%%", 20, 30, 40),
        REGEN("快速恢复", "脱战 6 秒后每秒恢复 %d HP", 1, 2, 3),
        MEDIC("战地医生", "救援用时减少 %d%%", 50, 60, 70),
        SHIELD("能量护盾", "每波获得 %d 点护盾", 6, 10, 14),
        LAST("不屈意志", "每波前 %d 次致命伤保留 1 HP", 1, 2),
        LIFE("第二生命", "本局累计额外自救 %d 次，每升一级增加 1 次", 1, 2),
        AURA("团队核心", "每 3 秒为 6 格内队友恢复 %d HP", 1, 2, 3),
        FREEZE("时间冻结", "每波一次冻结普通敌人 %d 秒", 5, 6, 7),
        BRACE("稳如磐石", "击退抗性 +%d%%", 40, 65),
        STEP("健步如飞", "自动跨步高度 +%.1f 格", 5, 10),
        JUMP("弹力靴", "跳跃力度 +%d%%", 15, 25),
        LANDING("缓冲着陆", "跌落伤害减少 %d%%", 50, 70, 90),
        OPENING("先遣护盾", "每波开场保护 %d 秒", 5, 7, 9),
        RECHARGE("护盾再生", "每 5 秒回复 1 点护盾，最多补至 %d 点", 4, 6, 8),
        RECOVERY("强力复苏", "被救或自救后恢复至 %d HP", 14, 17, 20),
        GRIT("坚韧不拔", "每波可倒地 %d 次", 3, 4),
        MEDKIT("随身急救", "每波可主动恢复 %d HP", 6, 9, 12),
        BARRIER("集体屏障", "每波可为行动中队员增加 %d 点护盾", 4, 6, 8),
        STIPEND("固定津贴", "每次过波额外获得 %d 积分", 200, 300, 400),
        INTEREST("精打细算", "过波时获得余额的 %d%%，最多 %d 积分", 10, 15, 20),
        VITALITY("同心协力", "小队每击败 5 名敌人，自己恢复 %d HP", 2, 3, 4),
        RESCUE("救援回馈", "每次救起队友后，自己获得 %d 点护盾", 6, 9, 12);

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
            int amount = value(level);
            return switch (this) {
                case STEP -> format.formatted(amount / 10.0);
                case INTEREST -> format.formatted(amount, amount * 20);
                default -> format.formatted(amount);
            };
        }
        String label(int level) {
            return name + " " + level + "/" + cap() + " · " + effectText(level);
        }
    }

    private static final ResourceLocation BONUS = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_boost");
    private static final ResourceLocation DOWNED_SLOW = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_downed");
    private final EnumMap<Perk, Integer> levels = new EnumMap<>(Perk.class);
    private List<Perk> options = List.of();
    int revives, downs, until, protectedUntil, hurtAt, saves;
    int progress;
    UUID helper;
    float shield;
    int last;
    boolean freeze, medkit, barrier;
    int rechargeAt;
    private float logoutHealth;
    private int phaseRecoveryAt = -1;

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
        if (solo) available.removeAll(List.of(Perk.MEDIC, Perk.AURA, Perk.GRIT, Perk.RESCUE));
        return available;
    }

    List<Perk> draw(Random random, boolean solo) {
        var available = available(solo);
        Collections.shuffle(available, random);
        return List.copyOf(available.subList(0, Math.min(3, available.size())));
    }

    boolean hasAlternative(boolean solo) {
        return hasPendingOptions() && available(solo).stream().anyMatch(p -> !options.contains(p));
    }

    boolean reroll(long seed, boolean solo) {
        if (!hasPendingOptions()) return false;
        var choices = available(solo);
        choices.removeAll(options);
        if (choices.isEmpty()) return false;
        // Do not consume the shared event/offer stream. Prefer new choices, filling any
        // remaining seats from still-eligible old choices when nearing the level cap.
        var random = new Random(seed);
        Collections.shuffle(choices, random);
        if (choices.size() < 3) {
            var old = available(solo);
            old.retainAll(options);
            Collections.shuffle(old, random);
            choices.addAll(old);
        }
        options = List.copyOf(choices.subList(0, Math.min(3, choices.size())));
        return true;
    }

    void prepareOffer(Random random, boolean solo) {
        options = draw(random, solo);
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
        Perk selected = claim(index);
        if (selected == null) return false;
        int rank = level(selected);
        apply(p);
        if (selected == Perk.HEALTH) p.heal(selected.value(rank) - selected.value(rank - 1));
        if (p.containerMenu instanceof ChallengeMenu) p.closeContainer();
        p.sendSystemMessage(Component.literal((rank == selected.cap() ? "§a已满级 · " : "§a已强化 · ") + selected.label(rank)));
        return true;
    }

    void begin(ServerPlayer p) {
        begin(p, true);
    }

    void begin(ServerPlayer p, boolean fullWaveStart) {
        choose(p, 1);
        resetWave(p.server.getTickCount(), fullWaveStart);
        if (medkit || barrier || freeze) {
            var row = Component.literal("§b本波主动技能 · ");
            if (medkit) row.append(button("急救 +" + amount(Perk.MEDKIT) + " HP", "heal")).append(" ");
            if (barrier) row.append(button("全队护盾 +" + amount(Perk.BARRIER), "barrier")).append(" ");
            if (freeze) row.append(button("冻结 " + amount(Perk.FREEZE) + " 秒", "freeze")).append(" ");
            row.append(button("技能面板", "skills"));
            p.sendSystemMessage(row);
        }
    }

    void resetWave(int now, boolean fullWaveStart) {
        logoutHealth = 0;
        clearDownState();
        downs = 0;
        rechargeAt = now + 100;
        // A late arrival gets brief protection, never a previous wave's unused charges.
        shield = fullWaveStart ? amount(Perk.SHIELD) : 0;
        last = fullWaveStart ? amount(Perk.LAST) : 0;
        medkit = fullWaveStart && has(Perk.MEDKIT);
        barrier = fullWaveStart && has(Perk.BARRIER);
        freeze = fullWaveStart && has(Perk.FREEZE);
        protectedUntil = now + (fullWaveStart ? 20 * amount(Perk.OPENING) : 60);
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

    int reward(int base, int balance) {
        int interest = amount(Perk.INTEREST);
        int bonus = base * amount(Perk.BONUS) / 100 + amount(Perk.STIPEND);
        bonus += Math.clamp((long) balance * interest / 100, 0, interest * 20);
        return base + bonus;
    }

    void recharge(int now) {
        if (has(Perk.RECHARGE) && now >= rechargeAt) {
            int cap = amount(Perk.RECHARGE);
            if (shield < cap) shield = Math.min(cap, shield + 1);
            rechargeAt = now + 100;
        }
    }

    void apply(ServerPlayer p) {
        if (has(Perk.BRACE)) p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, amount(Perk.BRACE) / 100.0, AttributeModifier.Operation.ADD_VALUE));
        if (has(Perk.STEP)) p.getAttribute(Attributes.STEP_HEIGHT).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, amount(Perk.STEP) / 10.0, AttributeModifier.Operation.ADD_VALUE));
        if (has(Perk.JUMP)) p.getAttribute(Attributes.JUMP_STRENGTH).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, amount(Perk.JUMP) / 100.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        if (has(Perk.HEALTH)) p.getAttribute(Attributes.MAX_HEALTH).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, amount(Perk.HEALTH), AttributeModifier.Operation.ADD_VALUE));
        if (has(Perk.SPEED)) p.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, amount(Perk.SPEED) / 100.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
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
        p.setSprinting(false);
        p.stopUsingItem();
        p.setForcedPose(Pose.SWIMMING);
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(
                    DOWNED_SLOW, -0.80, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        ChallengeMode.setDownedGlow(p, true);
    }

    void clearDowned(ServerPlayer p) {
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(DOWNED_SLOW);
        ChallengeMode.setDownedGlow(p, false);
        if (p.getForcedPose() == Pose.SWIMMING) p.setForcedPose(null);
        ProneServer.reset(p);
    }

    void resetHelp() { helper = null; progress = 0; }

    void clearDownState() {
        until = 0;
        phaseRecoveryAt = -1;
        resetHelp();
    }

    void startDown(int now) {
        clearDownState();
        downs++;
        until = now + 600;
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
        hurtAt = at;
    }

    int recoveryHealth() {
        return has(Perk.RECOVERY) ? amount(Perk.RECOVERY) : 8;
    }

    void recover(ServerPlayer p, int now) {
        finishRecovery(now);
        clearDowned(p);
        p.setHealth(Math.min(recoveryHealth(), p.getMaxHealth()));
        int seconds = (protectedUntil - now + 19) / 20;
        p.sendSystemMessage(Component.literal("§a已恢复行动" + (seconds > 0 ? " · " + seconds + " 秒保护" : "")));
    }

    static void clear(ServerPlayer p) {
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).removeModifier(BONUS);
        p.getAttribute(Attributes.STEP_HEIGHT).removeModifier(BONUS);
        p.getAttribute(Attributes.JUMP_STRENGTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MAX_HEALTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(BONUS);
        p.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(DOWNED_SLOW);
        if (p.getForcedPose() == Pose.SWIMMING) p.setForcedPose(null);
        ProneServer.reset(p);
    }
}
