package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

final class RaidGuide {
    record Step(int slot, Item icon, String title, String first, String second) {}

    static List<Step> steps() {
        return List.of(
                new Step(10, Items.GOLD_INGOT, "① 分配预算", "人数改变会重算每人预算。", "剩余分数汇入小队撤离资金。"),
                new Step(12, Items.LIME_CONCRETE, "② 全员准备", "左键选择，右键撤回。", "检查容量，点击右下角准备。"),
                new Step(14, Items.GOLDEN_APPLE, "③ 救起队友", "靠近倒地队友，右键救援 20 秒。", "保持在 3 格内，别切槽。救援时暂停流血。"),
                new Step(16, Items.COMPASS, "④ 前往 H 区", "先取绿色信号棒和门卡，抵达停机坪。", "第 3 阶段起可发信号并留在 H 区。"));
    }

    static void show(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("§b破冰船 · 1–4 人 · 高难 · 限时 50 分钟"));
        for (var step : steps()) player.sendSystemMessage(Component.literal("§e" + step.title()
                + " §f" + step.first() + step.second()));
        player.sendSystemMessage(Component.literal("§7随时输入 /cs2raid guide 回看 · /cs2raid leave 退出小队"));
    }
}
