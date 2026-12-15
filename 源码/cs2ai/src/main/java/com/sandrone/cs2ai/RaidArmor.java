package com.sandrone.cs2ai;

import java.util.List;
import java.util.function.Function;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;

/** All calculations use the durability before this hit. Only explicitly marked raid pieces participate. */
final class RaidArmor {
    static final List<EquipmentSlot> SLOTS = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET);
    private static final String TIER = "cs2_raid_armor_tier";

    private RaidArmor() {}

    static ItemStack create(int tier, EquipmentSlot slot, HolderLookup.Provider registries) {
        int index = SLOTS.indexOf(slot);
        if (index < 0) throw new IllegalArgumentException("Not an armor slot: " + slot);
        var item = switch (tier) {
            case 4 -> List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
            case 5 -> List.of(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS);
            case 6 -> List.of(Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS);
            default -> throw new IllegalArgumentException("Unknown armor tier: " + tier);
        };
        var stack = new ItemStack(item.get(index));
        stack.set(DataComponents.MAX_DAMAGE, index == 0 ? 160 + 50 * (tier - 4) : 260 + 80 * (tier - 4));
        var tag = new CompoundTag();
        tag.putBoolean("cs2_raid", true);
        tag.putInt(TIER, tier);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        if (tier == 6) {
            stack.enchant(registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION), 1);
        }
        return stack;
    }

    static int tier(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof ArmorItem) || stack.getMaxDamage() <= 0) return 0;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return 0;
        var tag = data.copyTag();
        int tier = tag.getInt(TIER);
        return tag.getBoolean("cs2_raid") && tier >= 4 && tier <= 6 ? tier : 0;
    }

    static double effectiveLevel(int tier, int damage, int max) {
        return Math.max(.5, tier * (double) Math.max(0, max - damage) / max);
    }

    static double loss(int tier, double level, double baseAp) {
        double material = switch (tier) {
            case 4 -> .6;
            case 5 -> .5;
            case 6 -> .4;
            default -> throw new IllegalArgumentException("Unknown armor tier: " + tier);
        };
        double p = baseAp * 100;
        return p * material * p / Math.max(5, level * 10);
    }

    static double penetration(double baseAp, double level) {
        double p = baseAp * 100;
        if (p <= 0 || level * 10 >= p) return baseAp;
        return Math.clamp(baseAp + (1 - baseAp) * (1 - level * 10 / p), baseAp, 1);
    }

    static ItemStack covering(boolean head, Function<EquipmentSlot, ItemStack> equipped) {
        for (var slot : SLOTS) {
            if (head != (slot == EquipmentSlot.HEAD)) continue;
            var piece = equipped.apply(slot);
            if (!piece.isEmpty()) return piece;
        }
        return ItemStack.EMPTY;
    }

    static double penetration(double baseAp, ItemStack piece) {
        int tier = tier(piece);
        return tier == 0 ? baseAp
                : penetration(baseAp, effectiveLevel(tier, piece.getDamageValue(), piece.getMaxDamage()));
    }

    static int wear(ItemStack piece, EquipmentSlot slot, boolean head, double baseAp, double weight) {
        if (head != (slot == EquipmentSlot.HEAD)) return 0;
        int tier = tier(piece);
        if (tier == 0) return 0;
        double level = effectiveLevel(tier, piece.getDamageValue(), piece.getMaxDamage());
        double share = switch (slot) {
            case HEAD, CHEST -> 1;
            case LEGS -> .7;
            case FEET -> .4;
            default -> throw new IllegalArgumentException("Not an armor slot: " + slot);
        };
        return Math.max(1, (int) Math.round(loss(tier, level, baseAp) * share * weight));
    }

    static boolean crossedLow(int before, int after, int max) {
        return (max - before) * 4 >= max && (max - after) * 4 < max;
    }

    static void apply(LivingEntity victim, boolean head, double baseAp, double weight) {
        boolean warn = false;
        for (var slot : SLOTS) {
            var piece = victim.getItemBySlot(slot);
            int amount = wear(piece, slot, head, baseAp, weight);
            if (amount == 0) continue;
            int before = piece.getDamageValue(), after = before + amount, max = piece.getMaxDamage();
            warn |= crossedLow(before, after, max);
            if (after >= max) {
                victim.setItemSlot(slot, ItemStack.EMPTY);
                victim.level().playSound(null, victim.blockPosition(), SoundEvents.ITEM_BREAK, victim.getSoundSource(), 1, 1);
            } else piece.setDamageValue(after);
        }
        if (warn && victim instanceof ServerPlayer player) RaidLoop.lowArmor(player);
    }

    static boolean damaged(Function<EquipmentSlot, ItemStack> equipped) {
        for (var slot : SLOTS) {
            var piece = equipped.apply(slot);
            if (tier(piece) > 0 && piece.getDamageValue() > 0 && piece.getDamageValue() < piece.getMaxDamage()) return true;
        }
        return false;
    }

    static void repair(Function<EquipmentSlot, ItemStack> equipped) {
        for (var slot : SLOTS) {
            var piece = equipped.apply(slot);
            if (tier(piece) > 0 && piece.getDamageValue() < piece.getMaxDamage()) piece.setDamageValue(0);
        }
    }
}
