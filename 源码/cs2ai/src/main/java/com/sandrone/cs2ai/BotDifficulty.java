package com.sandrone.cs2ai;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

enum BotDifficulty {
    SIGHT("视野距离", 6, 112, 48),
    FOV("视野角度", 30, 220, 120),
    REACTION("反应 tick", 1, 80, 8),
    CONFIRM("确认 tick", 0, 40, 3),
    INTERVAL("射击间隔", 3, 60, 11),
    BURST("连发倍率", .5, 3, 1),
    ERROR("射击误差", .25, 25, 2.2),
    SPEED("移动倍率", .25, 1.5, .95),
    HEALTH("生命值", 1, 1024, 20),
    ARMOR("护甲点", 0, 30, 0),
    GRENADE("投掷倾向", 0, 1, 1),
    COVER("找掩体倾向", 0, 1, .35);

    final String label;
    final double min;
    final double max;
    final double defaultValue;

    BotDifficulty(String label, double min, double max, double defaultValue) {
        this.label = label;
        this.min = min;
        this.max = max;
        this.defaultValue = defaultValue;
    }

    double get(CompoundTag values, double fallback) {
        if (!values.contains(name(), Tag.TAG_ANY_NUMERIC)) return fallback;
        double value = values.getDouble(name());
        return Double.isFinite(value) ? Math.clamp(value, min, max) : fallback;
    }

    static CompoundTag validated(CompoundTag data) {
        var result = new CompoundTag();
        for (var field : values()) result.putDouble(field.name(), field.get(data, field.defaultValue));
        return result;
    }
}
