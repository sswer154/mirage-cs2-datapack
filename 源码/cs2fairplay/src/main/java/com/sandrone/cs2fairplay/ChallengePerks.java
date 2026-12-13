package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

final class ChallengePerks {
    enum Perk {
        HEALTH("强健体魄 · 最大生命 +4"), SPEED("轻装上阵 · 移速 +8%"),
        BONUS("后勤保障 · 过波积分 +20%"), REGEN("快速恢复 · 脱战 6 秒后每秒恢复 1 HP"),
        MEDIC("战地医生 · 救援时间减半"), SHIELD("能量护盾 · 每波抵挡 6 点伤害"),
        LAST("不屈意志 · 每波一次致命伤害保留 1 HP"), LIFE("第二生命 · 自救次数 +1"),
        AURA("团队核心 · 身边 6 格队友每 3 秒恢复 1 HP"), FREEZE("时间冻结 · 每波一次冻结普通敌人 5 秒"),
        BRACE("稳如磐石 · 击退抗性 +40%"),
        STEP("健步如飞 · 自动跨步高度 +0.5 格"),
        JUMP("弹力靴 · 跳跃力度 +15%"),
        LANDING("缓冲着陆 · 跌落伤害减半"),
        OPENING("先遣护盾 · 每波开场保护 5 秒"),
        RECHARGE("护盾再生 · 每 5 秒回复 1 点护盾，最多补至 4 点"),
        RECOVERY("强力复苏 · 被救或自救后恢复至 14 HP"),
        GRIT("坚韧不拔 · 每波可倒地 3 次"),
        MEDKIT("随身急救 · 每波可主动恢复 6 HP"),
        BARRIER("集体屏障 · 每波可为全体行动中队员增加 4 点护盾"),
        STIPEND("固定津贴 · 每次过波额外获得 200 积分"),
        INTEREST("精打细算 · 过波时获得余额的 10%，最多 200 积分"),
        VITALITY("同心协力 · 小队每击败 5 名敌人，自己恢复 2 HP"),
        RESCUE("救援回馈 · 每次救起队友后，自己获得 6 点护盾");
        final String label;
        Perk(String label) { this.label = label; }
    }
    private static final ResourceLocation BONUS = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_boost");
    final EnumSet<Perk> perks = EnumSet.noneOf(Perk.class);
    private List<Perk> options = List.of();
    int revives, downs, until, protectedUntil, hurtAt, saves;
    int progress;
    UUID helper;
    float shield;
    boolean last, freeze, medkit, barrier;
    int rechargeAt;
    boolean down() { return until != 0; }
    boolean has(Perk p) { return perks.contains(p); }

    List<Perk> draw(Random random, boolean solo) {
        var available = new ArrayList<>(List.of(Perk.values()));
        available.removeAll(perks);
        if (solo) available.removeAll(List.of(Perk.MEDIC, Perk.AURA, Perk.GRIT, Perk.RESCUE));
        if (available.size() < 3) return List.of();
        Collections.shuffle(available, random);
        return List.copyOf(available.subList(0, 3));
    }

    void offer(ServerPlayer player, Random random, boolean solo) {
        options = draw(random, solo);
        if (options.isEmpty()) return;
        player.sendSystemMessage(Component.literal("§6本局强化 · 点击选择一项，超时自动选择第一项"));
        for (int i = 0; i < 3; i++) player.sendSystemMessage(button(options.get(i).label, "pick " + (i+1)));
    }

    static Component button(String text, String action) {
        return Component.literal("§b[" + text + "]").withStyle(style ->
                style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2challenge " + action)));
    }

    boolean choose(ServerPlayer p, int index) {
        if (index < 1 || index > options.size()) return false;
        Perk selected = options.get(index - 1);
        options = List.of();
        perks.add(selected);
        if (selected == Perk.LIFE) revives++;
        apply(p);
        if (selected == Perk.HEALTH) p.heal(4);
        p.sendSystemMessage(Component.literal("§a已强化 · " + selected.label));
        return true;
    }

    void begin(ServerPlayer p) {
        choose(p, 1);
        downs = 0;
        shield = has(Perk.SHIELD) ? 6 : 0;
        last = has(Perk.LAST);
        int now = p.server.getTickCount();
        if (has(Perk.OPENING)) protectedUntil = now + 100;
        rechargeAt = now + 100;
        medkit = has(Perk.MEDKIT);
        barrier = has(Perk.BARRIER);
        freeze = has(Perk.FREEZE);
        if (medkit) p.sendSystemMessage(button("急救 +6 HP", "heal"));
        if (barrier) p.sendSystemMessage(button("全队护盾 +4", "barrier"));
        if (freeze) p.sendSystemMessage(button("冻结普通敌人 5 秒", "freeze"));
    }

    int reward(int base, int balance) {
        int bonus = has(Perk.BONUS) ? base / 5 : 0;
        if (has(Perk.STIPEND)) bonus += 200;
        if (has(Perk.INTEREST)) bonus += Math.clamp(balance / 10, 0, 200);
        return base + bonus;
    }

    void recharge(int now) {
        if (has(Perk.RECHARGE) && now >= rechargeAt) {
            if (shield < 4) shield = Math.min(4, shield + 1);
            rechargeAt = now + 100;
        }
    }

    void apply(ServerPlayer p) {
        if (has(Perk.BRACE)) p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, 0.4, AttributeModifier.Operation.ADD_VALUE));
        if (has(Perk.STEP)) p.getAttribute(Attributes.STEP_HEIGHT).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, 0.5, AttributeModifier.Operation.ADD_VALUE));
        if (has(Perk.JUMP)) p.getAttribute(Attributes.JUMP_STRENGTH).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, 0.15, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        if (has(Perk.HEALTH)) p.getAttribute(Attributes.MAX_HEALTH).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, 4, AttributeModifier.Operation.ADD_VALUE));
        if (has(Perk.SPEED)) p.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(
                new AttributeModifier(BONUS, 0.08, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    void resetHelp() { helper = null; progress = 0; }
    void recover(ServerPlayer p, int now) {
        until = 0;
        resetHelp();
        if (p.getForcedPose() == Pose.SWIMMING) p.setForcedPose(null);
        protectedUntil = now + 60;
        hurtAt = now;
        p.setHealth(Math.min(has(Perk.RECOVERY) ? 14 : 8, p.getMaxHealth()));
        p.sendSystemMessage(Component.literal("§a已恢复行动 · 3 秒保护"));
    }

    static void clear(ServerPlayer p) {
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).removeModifier(BONUS);
        p.getAttribute(Attributes.STEP_HEIGHT).removeModifier(BONUS);
        p.getAttribute(Attributes.JUMP_STRENGTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MAX_HEALTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(BONUS);
        if (p.getForcedPose() == Pose.SWIMMING) p.setForcedPose(null);
    }
}
