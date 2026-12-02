package com.sandrone.cs2fairplay;

import com.sandrone.cs2grenade.GrenadeExplosionDamageSource;
import com.sandrone.cs2grenade.GrenadeThrownEvent;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

public final class WeaponStats {
    private final Map<Weapon, Counts> weapons = new HashMap<>();

    static void register(IEventBus bus) {
        if (ModList.get().isLoaded("cs2grenade")) GrenadeIntegration.register(bus);
    }

    public static void fired(ServerPlayer player, ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return;
        String key = data.copyTag().getString("GunId");
        var id = key.isEmpty() ? null : ResourceLocation.tryParse(key);
        if (id == null || player.getServer() == null) return;
        var stats = forUse(player);
        if (stats != null) stats.counts(new Weapon("gun", id.toString())).shots++;
    }

    private static WeaponStats forUse(ServerPlayer player) {
        if (player.getServer() == null) return null;
        return switch (MatchFairPlay.state(player.getServer(), "#state", "cs2_state")) {
            case 3, 4 -> BombMatchTracker.weaponStatsForUse(player);
            case 8 -> Deathmatch.weaponStats(player);
            case 9 -> ChallengeMode.weaponStats(player);
            default -> null;
        };
    }

    void hit(DamageSource source, TaczHitAttribution.Hit gunHit) {
        if (gunHit != null && !gunHit.countForStats()) return;
        var weapon = resolve(source, gunHit);
        var count = counts(weapon);
        count.hits++;
        if (gunHit != null && gunHit.headshot()) count.headshots++;
    }

    void kill(DamageSource source, TaczHitAttribution.Hit gunHit) {
        counts(resolve(source, gunHit)).kills++;
    }

    private Counts counts(Weapon weapon) {
        return weapons.computeIfAbsent(weapon, ignored -> new Counts());
    }

    void add(WeaponStats other) {
        other.weapons.forEach((weapon, values) -> {
            var target = counts(weapon);
            target.throwsUsed += values.throwsUsed;
            target.shots += values.shots;
            target.hits += values.hits;
            target.headshots += values.headshots;
            target.kills += values.kills;
        });
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        weapons.forEach((weapon, count) -> {
            var row = new CompoundTag();
            row.putString("Kind", weapon.kind());
            row.putLong("Uses", weapon.kind().equals("grenade") ? count.throwsUsed : count.hits);
            row.putLong("Shots", count.shots);
            row.putLong("Hits", count.hits);
            row.putLong("Headshots", count.headshots);
            row.putLong("Kills", count.kills);
            tag.put(weapon.id(), row);
        });
        return tag;
    }

    private static Weapon resolve(DamageSource source, TaczHitAttribution.Hit hit) {
        if (KillFeedHandler.isHighExplosiveDamage(source)) {
            return new Weapon("grenade", GrenadeIntegration.id(source).toString());
        }
        if (KillFeedHandler.isFireDamage(source)) return new Weapon("grenade", "cs2:fire");
        ItemStack stack = source.getWeaponItem();
        var gunId = hit != null ? hit.gunId() : KillFeedHandler.resolveGunId(source, stack);
        if (gunId != null) return new Weapon("gun", gunId.toString());
        return new Weapon("melee", stack != null && !stack.isEmpty()
                ? BuiltInRegistries.ITEM.getKey(stack.getItem()).toString() : "minecraft:hand");
    }

    private record Weapon(String kind, String id) {}

    private static final class Counts {
        long throwsUsed;
        long shots;
        long hits;
        long headshots;
        long kills;
    }

    private static final class GrenadeIntegration {
        static void register(IEventBus bus) {
            bus.addListener(GrenadeIntegration::thrown);
        }

        private static void thrown(GrenadeThrownEvent event) {
            var stats = forUse(event.player());
            if (stats != null) stats.counts(new Weapon("grenade", event.grenadeId().toString())).throwsUsed++;
        }

        static ResourceLocation id(DamageSource source) {
            return ((GrenadeExplosionDamageSource) source).grenadeId();
        }
    }
}
