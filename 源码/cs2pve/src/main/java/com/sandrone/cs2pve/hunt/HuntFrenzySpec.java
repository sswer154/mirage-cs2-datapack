package com.sandrone.cs2pve.hunt;

import java.util.Locale;

/** Pre-match 3-choice Frenzy ultimate specializations (8s / 160 ticks active duration). */
public enum HuntFrenzySpec {
    FIREPOWER("firepower", "狂暴倾泻", 0xFF5533, 160, 25, 25, 40, 25, true, 2.0f),
    MEDIC("medic", "战地医疗", 0x44EE88, 160, 20, 0, 20, 0, false, 0.0f),
    CRYO("cryo", "低温力场", 0x55CCFF, 160, 20, 0, 20, 0, true, 0.0f);

    public static final int CHARGE_MAX = 100;
    public static final int KILL_CHARGE = 3;
    public static final int HEADSHOT_CHARGE = 5;
    public static final int NEST_BREAK_CHARGE = 15;
    public static final float MEDIC_RADIUS = 8.0f;
    public static final float MEDIC_INSTANT_HEAL = 12.0f;
    public static final float MEDIC_SHIELD = 8.0f;
    public static final float CRYO_RADIUS = 6.5f;
    public static final int CRYO_PULSE_INTERVAL = 10;

    public final String id;
    public final String label;
    public final int colorRgb;
    public final int durationTicks;
    public final int moveSpeedPct;
    public final int extraDamagePct;
    public final int extraReloadPct;
    public final int extraRatePct;
    public final boolean noAmmoConsume;
    public final float healOnKill;

    HuntFrenzySpec(String id, String label, int colorRgb, int durationTicks, int moveSpeedPct,
                   int extraDamagePct, int extraReloadPct, int extraRatePct,
                   boolean noAmmoConsume, float healOnKill) {
        this.id = id;
        this.label = label;
        this.colorRgb = colorRgb;
        this.durationTicks = durationTicks;
        this.moveSpeedPct = moveSpeedPct;
        this.extraDamagePct = extraDamagePct;
        this.extraReloadPct = extraReloadPct;
        this.extraRatePct = extraRatePct;
        this.noAmmoConsume = noAmmoConsume;
        this.healOnKill = healOnKill;
    }

    public static HuntFrenzySpec parse(String raw) {
        if (raw == null) return FIREPOWER;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "medic", "医疗", "战地医疗" -> MEDIC;
            case "cryo", "ice", "冰", "低温", "低温力场" -> CRYO;
            default -> FIREPOWER;
        };
    }

    public String summary() {
        return switch (this) {
            case FIREPOWER -> "8s 移速+25% 射速+25% 换弹+40% 伤害+25% 不耗弹匣 击杀回血2";
            case MEDIC -> "瞬发8格回血12+护盾8+瞬拉倒地，8s 移速/换弹+20% 持续回血";
            case CRYO -> "每0.5s释放6.5格霜冻脉冲（减速/Boss易伤），8s 移速+20% 不耗弹匣";
        };
    }
}
