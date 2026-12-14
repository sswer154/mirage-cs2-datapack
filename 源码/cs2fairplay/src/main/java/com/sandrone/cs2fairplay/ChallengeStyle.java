package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;

/** Synergies are derived from the existing card levels, never an extra pick or stored charge. */
enum ChallengeStyle {
    FIRE(1, "火力专精流", "2 件 · 装填速度 +8%，穿甲 +5 个百分点", "4 件或总等级 6 · 伤害 +8%"),
    WALL(2, "重装铁壁流", "2 件 · 每波开场护盾 +2", "3 件 · 不屈、自救或获救时护盾 +4，抗性 I 持续 3 秒"),
    MOBILE(4, "游击续航流", "2 件 · 移速 +5%", "3 件 · 同心协力改为每 4 次击败，另加 1 盾"),
    SUPPORT(8, "战地支援流", "2 件 · 成功代付返还 20% 积分", "3 件 · 核心和屏障半径 +2 格，救援双方各加 4 盾");

    final int bit;
    final String label;
    final String first;
    final String second;

    ChallengeStyle(int bit, String label, String first, String second) {
        this.bit = bit;
        this.label = label;
        this.first = first;
        this.second = second;
    }

    int tier(int pieces, int ranks) {
        if (pieces < 2) return 0;
        boolean advanced = this == FIRE ? pieces == 4 || ranks >= 6 : pieces >= 3;
        return advanced ? 2 : 1;
    }

    record Progress(ChallengeStyle style, int pieces, int ranks) {
        int tier() { return style.tier(pieces, ranks); }

        Progress withPick(boolean newCard) {
            return new Progress(style, pieces + (newCard ? 1 : 0), ranks + 1);
        }

        String summary() {
            return style.label + " · " + pieces + "/4 件" + (style == FIRE ? " · 总等级 " + ranks : "");
        }

        String line(int stage) {
            return (tier() >= stage ? "§a✓ " : "§7○ ") + (stage == 1 ? style.first : style.second);
        }
    }
}
