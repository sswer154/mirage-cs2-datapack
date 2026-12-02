package com.sandrone.cs2shop;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

record WeaponHistory(Map<String, Weapon> entries) {
    static final WeaponHistory EMPTY = new WeaponHistory(Map.of());

    enum Kind {
        GUN, GRENADE, MELEE, LEGACY;

        static Kind read(String value) {
            return switch (value) {
                case "gun" -> GUN;
                case "grenade" -> GRENADE;
                case "melee" -> MELEE;
                default -> LEGACY;
            };
        }
    }

    record Weapon(Kind kind, long uses, long shots, long hits, long headshots, long kills,
                  long carriedRounds, double damage, boolean flash, long flashHits, long flashTicks) {
        long displayUses() {
            return kind == Kind.GUN ? Math.max(0, carriedRounds) : uses;
        }
        Weapon plus(Weapon other) {
            Kind merged = kind != Kind.LEGACY ? kind : other.kind;
            // Old grenade "uses" counted damage events, whereas new uses count actual throws.
            long mergedUses = merged == Kind.GRENADE
                    ? (kind == Kind.LEGACY ? 0 : uses) + (other.kind == Kind.LEGACY ? 0 : other.uses)
                    : uses + other.uses;
            return new Weapon(merged, mergedUses, shots + other.shots, hits + other.hits,
                    headshots + other.headshots, kills + other.kills,
                    carriedRounds < 0 && other.carriedRounds < 0 ? -1
                            : Math.max(carriedRounds, 0) + Math.max(other.carriedRounds, 0),
                    damage < 0 && other.damage < 0 ? -1 : Math.max(damage, 0) + Math.max(other.damage, 0),
                    flash || other.flash, flashHits + other.flashHits, flashTicks + other.flashTicks);
        }

        static Weapon load(CompoundTag row) {
            return new Weapon(Kind.read(row.getString("Kind")), row.getLong("Uses"), row.getLong("Shots"),
                    row.getLong("Hits"), row.getLong("Headshots"), row.getLong("Kills"),
                    row.contains("CarriedRounds") ? row.getLong("CarriedRounds") : -1,
                    row.contains("Damage") ? row.getDouble("Damage") : -1, row.getBoolean("Flash"), row.getLong("FlashHits"), row.getLong("FlashTicks"));
        }

        CompoundTag save() {
            var row = new CompoundTag();
            row.putString("Kind", kind.name().toLowerCase(java.util.Locale.ROOT));
            row.putLong("Uses", uses);
            row.putLong("Shots", shots);
            row.putLong("Hits", hits);
            row.putLong("Headshots", headshots);
            row.putLong("Kills", kills);
            if (carriedRounds >= 0) row.putLong("CarriedRounds", carriedRounds);
            if (damage >= 0) row.putDouble("Damage", damage);
            row.putBoolean("Flash", flash);
            row.putLong("FlashHits", flashHits);
            row.putLong("FlashTicks", flashTicks);
            return row;
        }
    }

    static WeaponHistory load(CompoundTag row) {
        var entries = new HashMap<String, Weapon>();
        var oldUses = row.getCompound("WeaponUses");
        for (String key : oldUses.getAllKeys()) {
            long uses = oldUses.getLong(key);
            if (uses > 0) entries.put(key, new Weapon(Kind.LEGACY, uses, 0, 0, 0, 0, -1, -1, false, 0, 0));
        }
        var data = row.getCompound("WeaponStats");
        for (String key : data.getAllKeys()) {
            if (data.contains(key, Tag.TAG_COMPOUND)) entries.put(key, Weapon.load(data.getCompound(key)));
        }
        return entries.isEmpty() ? EMPTY : new WeaponHistory(Map.copyOf(entries));
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        entries.forEach((key, value) -> tag.put(key, value.save()));
        return tag;
    }

    WeaponHistory plus(WeaponHistory other) {
        if (entries.isEmpty()) return other;
        if (other.entries.isEmpty()) return this;
        var merged = new HashMap<>(entries);
        other.entries.forEach((key, value) -> merged.merge(key, value, Weapon::plus));
        return new WeaponHistory(Map.copyOf(merged));
    }

    long shots() {
        return entries.values().stream().mapToLong(Weapon::shots).sum();
    }

    long gunHits() {
        return entries.values().stream().filter(weapon -> weapon.kind() == Kind.GUN).mapToLong(Weapon::hits).sum();
    }
}
