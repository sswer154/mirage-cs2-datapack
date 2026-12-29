package com.sandrone.cs2ai;

import com.sandrone.cs2ai.mixin.RaidBulletAccess;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.event.common.GunDamageSourcePart;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.fml.LogicalSide;
import org.apache.commons.lang3.tuple.Pair;
import static net.minecraft.world.entity.EquipmentSlot.*;

public final class RaidArmorRegression {
    private static int checks;

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    private static void close(double got, double expected, String label) {
        check(Math.abs(got - expected) < 1e-6, label + ": " + got + " != " + expected);
    }

    private static void ballistics() {
        close(RaidArmor.loss(6, 6, RaidDamage.baseAp(.2f, BotRole.WEDGE.apBonus)), 32.0 / 3, "40 vs 6");
        close(RaidArmor.loss(5, 5, .4), 16, "diamond");
        close(RaidArmor.loss(4, 4, .4), 24, "iron");
        double half = RaidArmor.effectiveLevel(4, 130, 260);
        close(half, 2, "half");
        close(RaidArmor.loss(4, half, .4), 48, "half doubles wear");
        close(RaidArmor.effectiveLevel(6, 419, 420), .5, "one HP");
        close(RaidArmor.effectiveLevel(4, 300, 260), .5, "overkill");
        close(RaidArmor.loss(6, .5, .4), 128, "minimum denominator");
        close(RaidArmor.penetration(.4, 6), .4, "strong");
        close(RaidArmor.penetration(.4, 4), .4, "equal");
        close(RaidArmor.penetration(.4, half), .7, "half");
        close(RaidArmor.penetration(.4, .5), .925, "almost broken");
        close(RaidArmor.penetration(0, .5), 0, "zero AP");
        close(RaidArmor.penetration(1, .5), 1, "full AP");
    }

    private static void impact(net.minecraft.core.HolderLookup.Provider registries) {
        var bullet = new RaidBulletAccess() {
            private float ap = .2f;
            public float cs2ai$penetration() { return ap; }
            public void cs2ai$setPenetration(float value) { ap = value; }
            public float cs2ai$pelletWeight() { return 1; }
        };
        var types = registries.lookupOrThrow(Registries.DAMAGE_TYPE);
        var normal = new DamageSource(types.getOrThrow(DamageTypes.GENERIC));
        var piercing = new DamageSource(types.getOrThrow(DamageTypes.MAGIC));
        var hit = new EntityHurtByGunEvent.Pre(null, null, null, ResourceLocation.parse("tacz:m4a1"),
                null, 6, Pair.of(normal, piercing), true, 1.5f, LogicalSide.SERVER) {
            @Override public void postEventToKubeJS(EntityHurtByGunEvent ignored) {}
        };
        var helmet = RaidArmor.create(4, HEAD, registries);
        helmet.setDamageValue(80);
        var first = new RaidDamage.Impact(hit, bullet, BotRole.WEDGE.apBonus, helmet);
        close(first.base, .4, "before durability scaling");
        close(bullet.cs2ai$penetration(), .7, "AP written before hit");
        check(helmet.getDamageValue() == 80 && hit.getDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING) == normal,
                "pre leaves durability and armored source intact");
        first.restore();
        close(bullet.cs2ai$penetration(), .2, "restore for next target");
        var second = new RaidDamage.Impact(hit, bullet, BotRole.BLACK_DIV.apBonus, ItemStack.EMPTY);
        close(bullet.cs2ai$penetration(), .3, "no compounded bonus");
        check(hit.getDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING) == piercing,
                "chest cannot protect exposed head");
        second.restore();
        close(bullet.cs2ai$penetration(), .2, "restore after bare hit");
        var zeroBullet = new RaidBulletAccess() {
            private float ap = 0f;
            public float cs2ai$penetration() { return ap; }
            public void cs2ai$setPenetration(float value) { ap = value; }
            public float cs2ai$pelletWeight() { return 1; }
        };
        var tagillaHit = new RaidDamage.Impact(hit, zeroBullet, BotRole.BOSS_TAGILLA, helmet);
        close(tagillaHit.base, .4, "Tagilla fixed 40% AP");
        close(zeroBullet.cs2ai$penetration(), .7, "Tagilla AP after half helmet");
        tagillaHit.restore();
        close(zeroBullet.cs2ai$penetration(), 0, "restore Tagilla raw AP");
    }

    public static void main(String[] args) {
        RaidDoorRegression.bootstrap();
        ballistics();
        var registries = VanillaRegistries.createLookup();
        impact(registries);
        var protection = registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION);
        var gear = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
        var materials = List.of(
                List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS),
                List.of(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS),
                List.of(Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS));
        for (int tier = 4; tier <= 6; tier++) {
            int i = 0;
            for (var slot : List.of(HEAD, CHEST, LEGS, FEET)) {
                var piece = RaidArmor.create(tier, slot, registries);
                check(piece.is(materials.get(tier - 4).get(i++)), "material " + tier + "/" + slot);
                int max = (slot == HEAD ? List.of(160, 210, 260) : List.of(260, 340, 420)).get(tier - 4);
                check(piece.getMaxDamage() == max && piece.getDamageValue() == 0, "pool " + piece);
                var tags = piece.get(DataComponents.CUSTOM_DATA).copyTag();
                check(tags.getBoolean("cs2_raid") && tags.getInt("cs2_raid_armor_tier") == tier, "markers");
                check(piece.getTagEnchantments().getLevel(protection) == (tier == 6 ? 1 : 0), "protection " + slot);
                if (tier == 4) gear.put(slot, piece);
            }
        }
        for (var slot : RaidArmor.SLOTS) {
            int body = switch (slot) { case CHEST -> 24; case LEGS -> 17; case FEET -> 10; default -> 0; };
            check(RaidArmor.wear(gear.get(slot), slot, true, .4, 1) == (slot == HEAD ? 24 : 0), "head " + slot);
            check(RaidArmor.wear(gear.get(slot), slot, false, .4, 1) == body, "body " + slot);
        }
        check(RaidArmor.wear(gear.get(HEAD), HEAD, true, .01, 1) == 1, "min 1");
        var shotgun = ResourceLocation.parse("tacz:m1014");
        for (float spread : new float[]{1, .125f}) {
            double weight = RaidDamage.pelletWeight(spread, shotgun, 3);
            close(weight, .125, "pellet");
            check(8 * RaidArmor.wear(gear.get(CHEST), CHEST, false, .4, weight) == 24, "eight pellets");
        }
        close(RaidDamage.pelletWeight(.1f, null, 5), .1, "actual TaCZ spread");
        close(RaidDamage.pelletWeight(1, null, 3), 1, "single bullet");
        close(RaidDamage.pelletWeight(0f, ResourceLocation.parse("tacz:aa12"), 3f), .1, "aa12 pellet fallback");
        gear.get(CHEST).setDamageValue(130);
        gear.get(LEGS).setDamageValue(195);
        gear.get(FEET).setDamageValue(259);
        close(RaidArmor.penetration(.4, RaidArmor.covering(true, gear::get)), .4, "intact helmet");
        close(RaidArmor.penetration(.4, RaidArmor.covering(false, gear::get)), .7, "chest first");
        check(RaidArmor.wear(gear.get(CHEST), CHEST, false, .4, 1) == 48, "base AP remains 40");
        gear.put(HEAD, ItemStack.EMPTY);
        close(RaidArmor.penetration(.4, RaidArmor.covering(true, gear::get)), .4, "no helmet");
        gear.put(CHEST, ItemStack.EMPTY);
        close(RaidArmor.penetration(.4, RaidArmor.covering(false, gear::get)), .85, "legs fallback");
        gear.put(LEGS, ItemStack.EMPTY);
        close(RaidArmor.penetration(.4, RaidArmor.covering(false, gear::get)), .925, "boots fallback");
        gear.put(FEET, ItemStack.EMPTY);
        close(RaidArmor.penetration(.4, RaidArmor.covering(false, gear::get)), .4, "no armor");
        check(!RaidArmor.crossedLow(119, 120, 160) && RaidArmor.crossedLow(120, 121, 160)
                && !RaidArmor.crossedLow(121, 150, 160), "warn once below 25%");
        var vanilla = new ItemStack(Items.IRON_HELMET);
        vanilla.setDamageValue(12);
        gear.put(HEAD, vanilla);
        check(!RaidArmor.damaged(gear::get) && RaidArmor.wear(vanilla, HEAD, true, .5, 1) == 0, "non-raid");
        RaidArmor.repair(gear::get);
        check(vanilla.getDamageValue() == 12 && gear.get(CHEST).isEmpty(), "no vanilla or empty slot repair");
        System.out.println("RaidArmorRegression: " + checks + " checks passed");
    }
}
