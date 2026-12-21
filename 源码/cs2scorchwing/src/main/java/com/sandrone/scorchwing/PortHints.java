package com.sandrone.scorchwing;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/** Difficulty-scaled boss and hunter hints with optional hot-reloaded serverconfig/rainport-hints.json. */
final class PortHints {
    record Rules(boolean phaseText, boolean attackText, boolean chargeGuides,
                 boolean otherAttackRings, boolean missileRings, boolean hunterPounceRing) {}

    static final Rules NORMAL = new Rules(true, true, true, true, true, true);
    static final Rules HARD = new Rules(false, true, true, true, true, true);
    static final Rules HELL = new Rules(false, false, false, false, true, false);
    private static final String[] KEYS = {"normal", "hard", "hell"};

    private static Path cachedPath;
    private static FileTime cachedModified;
    private static Rules[] cached = {NORMAL, HARD, HELL};

    private PortHints() {}

    static Rules defaults(int difficulty) {
        return switch (Math.clamp(difficulty, 0, 2)) {
            case 1 -> HARD;
            case 2 -> HELL;
            default -> NORMAL;
        };
    }

    static Rules parse(String raw, int difficulty) {
        Rules base = defaults(difficulty);
        if (raw == null || raw.isBlank()) return base;
        try {
            var root = JsonParser.parseString(raw).getAsJsonObject();
            String key = KEYS[Math.clamp(difficulty, 0, 2)];
            if (!root.has(key) || !root.get(key).isJsonObject()) return base;
            return readRules(root.getAsJsonObject(key), base);
        } catch (RuntimeException bad) {
            LogUtils.getLogger().warn("Invalid rainport-hints.json, using defaults", bad);
            return base;
        }
    }

    private static Rules readRules(JsonObject obj, Rules base) {
        return new Rules(
                flag(obj, "phaseText", base.phaseText()),
                flag(obj, "attackText", base.attackText()),
                flag(obj, "chargeGuides", base.chargeGuides()),
                flag(obj, "otherAttackRings", base.otherAttackRings()),
                flag(obj, "missileRings", base.missileRings()),
                flag(obj, "hunterPounceRing", base.hunterPounceRing()));
    }

    private static boolean flag(JsonObject obj, String key, boolean fallback) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return fallback;
        var p = obj.getAsJsonPrimitive(key);
        return p.isBoolean() ? p.getAsBoolean() : fallback;
    }

    static Rules forLevel(ServerLevel level) {
        var c = Rainport.current(level);
        if (c == null) return NORMAL;
        int diff = Math.clamp(c.difficulty, 0, 2);
        return load(level)[diff];
    }

    private static Rules[] load(ServerLevel level) {
        Path path = level.getServer().getWorldPath(LevelResource.ROOT).resolve("serverconfig/rainport-hints.json");
        try {
            if (Files.notExists(path)) {
                cachedPath = path;
                cachedModified = null;
                cached = new Rules[]{NORMAL, HARD, HELL};
                return cached;
            }
            FileTime modified = Files.getLastModifiedTime(path);
            if (path.equals(cachedPath) && modified.equals(cachedModified)) return cached;
            if (Files.size(path) > 16384) throw new IOException("rainport-hints.json exceeds 16 KiB");
            String text = Files.readString(path);
            cached = new Rules[]{parse(text, 0), parse(text, 1), parse(text, 2)};
            cachedPath = path;
            cachedModified = modified;
            return cached;
        } catch (IOException | RuntimeException bad) {
            LogUtils.getLogger().warn("Could not read serverconfig/rainport-hints.json, falling back to defaults", bad);
            return new Rules[]{NORMAL, HARD, HELL};
        }
    }
}
