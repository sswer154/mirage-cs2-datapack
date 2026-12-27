package com.sandrone.cs2pve.hunt;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** JSON schema for multi-part ground / twin Hunt bosses. */
public record HuntBossDef(
        String id,
        String name,
        String coopVariant,
        String baseEntity,
        float baseHp,
        float moveSpeed,
        float chargeSpeed,
        int stunTicks,
        float enragePct,
        int channelTicks,
        List<String> pillarIds,
        String twinId,
        int twinReviveTicks,
        List<PartDef> parts,
        List<SkillDef> skills) {

    public record PartDef(
            String id,
            String name,
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ,
            boolean rotateWithBody,
            float damageMultiplier,
            float breakHp,
            String disablesSkill) {}

    public enum SkillType {
        CHARGE_WALL, SHOCKWAVE_RING, CONE_SWEEP, PILLAR_ULTIMATE, SUMMON_MINIONS;

        public static SkillType parse(String raw) {
            if (raw == null) return SHOCKWAVE_RING;
            try {
                return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return SHOCKWAVE_RING;
            }
        }
    }

    public record SkillDef(
            String id,
            String name,
            SkillType type,
            int telegraphTicks,
            int cooldownTicks,
            float radius,
            float width,
            float length,
            float angleDeg,
            float damage,
            boolean lethal,
            boolean phase2Only,
            boolean hellOnly,
            int weight) {}

    public static HuntBossDef fromJson(JsonObject o) {
        List<PartDef> parts = new ArrayList<>();
        if (o.has("parts") && o.get("parts").isJsonArray()) {
            for (JsonElement el : o.getAsJsonArray("parts")) {
                JsonObject po = el.getAsJsonObject();
                JsonArray min = po.getAsJsonArray("min");
                JsonArray max = po.getAsJsonArray("max");
                parts.add(new PartDef(
                        HuntConfig.str(po, "id", "body"),
                        HuntConfig.str(po, "name", "躯干"),
                        min.get(0).getAsFloat(), min.get(1).getAsFloat(), min.get(2).getAsFloat(),
                        max.get(0).getAsFloat(), max.get(1).getAsFloat(), max.get(2).getAsFloat(),
                        HuntConfig.boolVal(po, "rotateWithBody", true),
                        Math.max(0.05f, HuntConfig.floatVal(po, "damageMultiplier", 1.0f)),
                        Math.max(0f, HuntConfig.floatVal(po, "breakHp", 0f)),
                        HuntConfig.str(po, "disablesSkill", "")));
            }
        }
        List<SkillDef> skills = new ArrayList<>();
        if (o.has("skills") && o.get("skills").isJsonArray()) {
            for (JsonElement el : o.getAsJsonArray("skills")) {
                JsonObject so = el.getAsJsonObject();
                skills.add(new SkillDef(
                        HuntConfig.str(so, "id", "skill"),
                        HuntConfig.str(so, "name", "技能"),
                        SkillType.parse(HuntConfig.str(so, "type", "SHOCKWAVE_RING")),
                        Math.max(10, HuntConfig.intVal(so, "telegraphTicks", 35)),
                        Math.max(20, HuntConfig.intVal(so, "cooldownTicks", 120)),
                        Math.max(1f, HuntConfig.floatVal(so, "radius", 6f)),
                        Math.max(1f, HuntConfig.floatVal(so, "width", 3f)),
                        Math.max(2f, HuntConfig.floatVal(so, "length", 12f)),
                        Math.clamp(HuntConfig.floatVal(so, "angleDeg", 90f), 15f, 360f),
                        Math.max(1f, HuntConfig.floatVal(so, "damage", 8f)),
                        HuntConfig.boolVal(so, "lethal", false),
                        HuntConfig.boolVal(so, "phase2Only", false),
                        HuntConfig.boolVal(so, "hellOnly", false),
                        Math.max(1, HuntConfig.intVal(so, "weight", 1))));
            }
        }
        return new HuntBossDef(
                HuntConfig.str(o, "id", ""),
                HuntConfig.str(o, "name", "Boss"),
                HuntConfig.str(o, "coopVariant", "boss"),
                HuntConfig.str(o, "baseEntity", "minecraft:husk"),
                Math.max(100f, HuntConfig.floatVal(o, "baseHp", 2000f)),
                Math.clamp(HuntConfig.floatVal(o, "moveSpeed", 0.28f), 0.10f, 0.55f),
                Math.clamp(HuntConfig.floatVal(o, "chargeSpeed", 0.85f), 0.30f, 1.50f),
                Math.max(20, HuntConfig.intVal(o, "stunTicks", 120)),
                Math.clamp(HuntConfig.floatVal(o, "enragePct", 0.40f), 0.10f, 0.90f),
                Math.max(40, HuntConfig.intVal(o, "channelTicks", 140)),
                HuntMapDef.readStrings(o, "pillarIds"),
                HuntConfig.str(o, "twinId", ""),
                Math.max(40, HuntConfig.intVal(o, "twinReviveTicks", 400)),
                List.copyOf(parts),
                List.copyOf(skills));
    }
}
