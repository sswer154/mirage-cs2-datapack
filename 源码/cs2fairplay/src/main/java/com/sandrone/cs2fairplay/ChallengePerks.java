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
        AURA("团队核心 · 身边 6 格队友每 3 秒恢复 1 HP"), FREEZE("时间冻结 · 每波一次冻结普通敌人 5 秒");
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
    boolean last, freeze;
    boolean down() { return until != 0; }
    boolean has(Perk p) { return perks.contains(p); }

    void offer(ServerPlayer player, Random random) {
        var available = new ArrayList<>(List.of(Perk.values()));
        available.removeAll(perks);
        if (available.size() < 3) return;
        Collections.shuffle(available, random);
        options = List.copyOf(available.subList(0, 3));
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
        freeze = has(Perk.FREEZE);
        if (freeze) p.sendSystemMessage(button("冻结普通敌人 5 秒", "freeze"));
    }

    void apply(ServerPlayer p) {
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
        p.setHealth(Math.min(8, p.getMaxHealth()));
        p.sendSystemMessage(Component.literal("§a已恢复行动 · 3 秒保护"));
    }

    static void clear(ServerPlayer p) {
        p.getAttribute(Attributes.MAX_HEALTH).removeModifier(BONUS);
        p.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(BONUS);
        if (p.getForcedPose() == Pose.SWIMMING) p.setForcedPose(null);
    }
}
