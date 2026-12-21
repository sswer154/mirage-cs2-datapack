package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Exercise both the old player journal and the commit boundary used by login / normal exit. */
final class RaidInventoryRegression {
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static void fails(Runnable action) {
        try {
            action.run();
            throw new AssertionError("missing restore failure");
        } catch (IllegalStateException expected) {}
    }

    static void verify() {
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var bag = new CompoundTag();
        var items = new ListTag();
        for (int i = 0; i < 41; ++i) {
            var slot = new CompoundTag();
            slot.putByte("Slot", (byte) (i < 36 ? i : i == 40 ? 150 : i - 36 + 100));
            items.add(new ItemStack(Items.IRON_INGOT, i + 1).save(registries, slot));
        }
        bag.putInt("mode", 2);
        bag.put("Items", items);
        bag.putInt("StackCount", items.size());
        bag.putInt("Selected", 7);
        var cursor = new ItemStack(Items.GOLD_INGOT, 19);
        cursor.set(DataComponents.CUSTOM_NAME, Component.literal("raid cursor"));
        bag.put("Carried", cursor.save(registries));
        var grid = new ListTag();
        for (int i = 0; i < 4; i++) grid.add(new ItemStack(Items.DIAMOND, i + 1).save(registries));
        bag.put("Craft", grid);
        var hidden = new ListTag();
        var slot = new CompoundTag();
        slot.putInt("Slot", 32);
        hidden.add(new ItemStack(Items.EMERALD, 47).save(registries, slot));
        bag.putInt("Unlocked", 22);
        bag.put("Locked", hidden);
        var menu = InventorySnapshot.decodeMenu(registries, RaidWorldPlayer.inventoryRecord(bag));
        check(ItemStack.matches(menu.carried(), cursor), "cursor components and count");
        for (int i = 0; i < 4; i++) check(menu.craft()[i].getCount() == i + 1, "crafting input " + i);
        // Harmless NBT normalization (implicit namespace / byte count) must succeed.
        var loose = bag.copy();
        var looseCarried = new CompoundTag();
        looseCarried.putString("id", "gold_ingot");
        looseCarried.putByte("count", (byte) 4);
        loose.put("Carried", looseCarried);
        var looseMenu = InventorySnapshot.decodeMenu(registries, loose);
        check(looseMenu.carried().is(Items.GOLD_INGOT) && looseMenu.carried().getCount() == 4, "normalized NBT accepted");
        var badCarried = bag.copy();
        badCarried.getCompound("Carried").putString("id", "cs2:unregistered_item");
        fails(() -> InventorySnapshot.decodeMenu(registries, badCarried));
        for (var key : List.of("Items", "Selected", "StackCount", "Craft", "Carried", "Unlocked", "Locked")) {
            var broken = bag.copy();
            broken.remove(key);
            fails(() -> RaidWorldPlayer.inventoryRecord(broken));
        }
        var vanilla = bag.copy();
        vanilla.putInt("Unlocked", -1);
        vanilla.remove("Locked");
        check(InventorySnapshot.complete(vanilla), "optional inventory mod");
        var legacy = new CompoundTag();
        legacy.put("inventory", items.copy());
        legacy.putInt("selected", 7);
        legacy.putInt("unlocked", -1);
        var converted = RaidWorldPlayer.inventoryRecord(legacy);
        check(converted.get("Items").equals(items) && converted.getInt("Selected") == 7, "legacy record");
        legacy.put("Craft", grid.copy());
        fails(() -> RaidWorldPlayer.inventoryRecord(legacy));

        var player = UUID.randomUUID();
        var root = new CompoundTag();
        var players = new CompoundTag();
        players.put(player.toString(), bag.copy());
        root.put("players", players);
        var raid = new RaidWorld(root);
        var count = new AtomicInteger();
        Runnable fail = () -> { throw new IllegalStateException("injected failure"); };
        Runnable skip = () -> {};
        for (int step = 0; step < 3; step++) {
            final int failure = step;
            fails(() -> raid.restoreRecord(player.toString(), record -> {
                record.remove("Items");
                if (failure == 0) fail.run();
            }, failure == 1 ? fail : skip, failure == 2 ? fail : skip));
            var journal = raid.save(new CompoundTag(), null).getCompound("players");
            check(raid.pending(player) && bag.equals(journal.getCompound(player.toString())), "keep original after " + step);
        }
        var reloaded = new RaidWorld(raid.save(new CompoundTag(), null));
        for (int i = 0; i < 2; ++i) reloaded.restoreRecord(player.toString(), record -> {
            check(record.equals(bag) && count.getAndIncrement() == 0, "one complete player restore");
        }, () -> check(count.getAndIncrement() == 1 && reloaded.pending(player), "persist before removal"),
                () -> check(count.getAndIncrement() == 2 && !reloaded.pending(player), "checkpoint after removal"));
        check(count.get() == 3 && !reloaded.pending(player), "repeat login does not restore twice");
        System.out.println("RaidInventoryRegression passed (legacy, cursor, crafting, hidden, failures, retry)");
    }
}
