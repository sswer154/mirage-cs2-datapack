package com.sandrone.cs2fairplay;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

final class ChallengeInventoryRegression {
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    // ServerPlayer needs a running world. Inspect the actual compiled event handlers as well as
    // exercising the NBT, ItemStack and inventory operations below in a bootstrapped registry.
    private static void order(Class<?> owner, String method, String... expected) throws Exception {
        var node = new ClassNode();
        try (var stream = owner.getResourceAsStream(owner.getSimpleName() + ".class")) {
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
        }
        var body = node.methods.stream().filter(m -> m.name.equals(method)).findFirst().orElseThrow();
        var calls = new ArrayList<String>();
        for (var op : body.instructions) if (op instanceof MethodInsnNode call) calls.add(call.name);
        int at = 0;
        for (String name : expected) {
            int index = calls.indexOf(name);
            check(index >= at, owner.getSimpleName() + "." + method + " " + name + " out of order " + calls);
            at = index + 1;
        }
    }

    private static void reject(Runnable attempt, String label) {
        try {
            attempt.run();
            throw new AssertionError(label);
        } catch (IllegalStateException expected) {
            // Reject before a live inventory is touched.
        }
    }

    private static void locked(net.minecraft.core.HolderLookup.Provider registries) {
        var records = new ListTag();
        var gun = new ItemStack(Items.CROSSBOW);
        var data = new CompoundTag();
        data.putString("GunId", "tacz:m4a1");
        data.putInt("GunCurrentAmmoCount", 11);
        gun.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, CustomData.of(data));
        var tag = new CompoundTag();
        tag.putInt("Slot", 33);
        records.add(gun.save(registries, tag));
        var ammo = new CompoundTag();
        ammo.putInt("Slot", 34);
        records.add(new ItemStack(Items.ARROW, 6).save(registries, ammo));
        var loose = records.copy();
        loose.getCompound(0).putString("id", "crossbow");
        loose.getCompound(0).remove("count");
        loose.getCompound(1).putByte("count", (byte) 6);
        var expected = ChallengeSlots.decodeLocked(registries, loose);
        var reversed = new ListTag();
        reversed.add(records.get(1).copy());
        reversed.add(records.get(0).copy());
        ChallengeSlots.verifyLocked(registries, expected, reversed);
        for (int fault = 0; fault < 8; fault++) {
            var broken = records.copy();
            switch (fault) {
                case 0 -> broken.getCompound(1).putInt("Slot", 33);
                case 1 -> broken.getCompound(0).putInt("Slot", 36);
                case 2 -> broken.getCompound(0).remove("components");
                case 3 -> broken.getCompound(1).putInt("count", 7);
                case 4 -> broken.getCompound(1).putString("id", "minecraft:apple");
                case 5 -> broken.remove(1);
                case 6 -> broken.getCompound(1).remove("Slot");
                case 7 -> broken.getCompound(1).putInt("Slot", 35);
            }
            reject(() -> ChallengeSlots.verifyLocked(registries, expected, broken), "lost locked data " + fault);
        }
        var visible = new ListTag();
        for (int index : new int[]{0, 8, 100, 103, 150}) {
            var item = new CompoundTag();
            item.putByte("Slot", (byte) index);
            visible.add(item);
        }
        ChallengeSlots.preflight(visible, 9);
        var original = loose.copy();
        var plan = ChallengeSlots.plan(visible, loose, expected, 34);
        var bag = new Inventory(null);
        bag.setItem(0, new ItemStack(Items.GOLD_INGOT, 5));
        bag.setItem(Inventory.SLOT_OFFHAND, new ItemStack(Items.EMERALD));
        plan.stage(bag);
        check(ItemStack.matches(gun, bag.getItem(33)) && bag.getItem(34).isEmpty(),
                "capacity increase restores the gun with components at its original index");
        check(bag.getItem(0).getCount() == 5 && bag.getItem(Inventory.SLOT_OFFHAND).is(Items.EMERALD),
                "existing visible items unchanged");
        check(plan.locked().size() == 1 && plan.locked().getCompound(0).getInt("Slot") == 34
                        && plan.hidden().size() == 1 && plan.hidden().get(34).getCount() == 6,
                "still-locked ammunition retained exactly once");
        ChallengeSlots.verifyLocked(registries, plan.hidden(), plan.locked());
        var serialized = new ListTag();
        var slot = new CompoundTag();
        slot.putByte("Slot", (byte) 33);
        serialized.add(bag.getItem(33).save(registries, slot));
        var roundTrip = InventorySnapshot.decodeInventory(registries, null, serialized);
        plan.verifyVisible(roundTrip);
        roundTrip.getItem(33).remove(DataComponents.CUSTOM_DATA);
        reject(() -> plan.verifyVisible(roundTrip), "missing gun components after promotion");

        var all = ChallengeSlots.plan(visible, loose, expected, Inventory.INVENTORY_SIZE);
        check(all.locked().isEmpty() && all.hidden().isEmpty(), "spectator capacity releases all locked items");
        var conflict = new Inventory(null);
        conflict.setItem(34, new ItemStack(Items.APPLE));
        reject(() -> all.stage(conflict), "stage cannot replace an existing item");
        check(conflict.getItem(33).isEmpty() && conflict.getItem(34).is(Items.APPLE), "stage is atomic on collision");
        conflict.setItem(34, ItemStack.EMPTY);
        all.stage(conflict);
        check(ItemStack.matches(conflict.getItem(33), gun) && conflict.getItem(34).getCount() == 6,
                "retry restores both records once");
        var occupied = visible.copy();
        var duplicate = loose.getCompound(0).copy();
        duplicate.putByte("Slot", (byte) 33);
        occupied.add(duplicate);
        reject(() -> ChallengeSlots.plan(occupied, loose, expected, 36), "even equal items cannot share a slot");
        var unchanged = ChallengeSlots.plan(visible, loose, expected, 9);
        check(unchanged.exposed().isEmpty() && unchanged.locked().equals(loose), "no expansion keeps both locked");
        check(original.equals(loose) && expected.size() == 2, "all plans preserve the source snapshot for retry");
        reject(() -> ChallengeSlots.preflight(visible, 8), "visible item in inaccessible slot");
        reject(() -> ChallengeSlots.preflight(visible, 37), "invalid capacity");
    }

    static void verify() throws Exception {
        order(ChallengeMode.class, "start", "capture", "prepare", "enter");
        order(ChallengeMode.class, "enter", "eligible", "setData", "hasReturn", "getData", "clear", "activate");
        order(InventorySnapshot.class, "isolateMenuAndSlots", "detachMenu", "closeContainer", "clear");
        order(ChallengeSlots.class, "<init>", "preflight", "decodeLocked", "plan", "deserializeNBT", "verifyLocked");
        order(InventorySnapshot.class, "prepare", "decodeInventory", "decodeMenu", "stage");
        order(InventorySnapshot.class, "clear", "isolateMenuAndSlots", "clearContent");
        order(InventorySnapshot.class, "write", "restore", "replaceWith", "apply", "sync", "save", "verify", "verifyVisible");
        order(ChallengeInventory.class, "restore", "prepare", "clear", "setMode", "teleport", "write");
        order(ChallengeMode.class, "restore", "isAlive", "restore", "removeData");
        order(ChallengeMode.class, "death", "hasReturn", "setCanceled", "setHealth", "markDead", "clearDowned", "respawn");
        order(ChallengeMode.class, "rescue", "maintainDownedPose", "tick", "expireDowned", "clearDowned", "setGameMode", "recover");
        order(ChallengePerks.class, "applyDowned", "maintainDownedPose");
        order(ChallengePerks.class, "maintainDownedPose", "setForcedPose", "setPose");
        order(ChallengePerks.class, "recover", "finishRecovery", "clearDowned");
        order(ChallengePerks.class, "clear", "clearDowned");
        order(ChallengePerks.class, "clearDowned", "setForcedPose", "reset");
        order(ChallengeMode.class, "playerDrops", "hasReturn", "getDrops", "clear", "setCanceled");
        order(MatchInventory.class, "save", "hasReturn", "occupied", "captureItems", "prepare", "setData", "isolateMenuAndSlots");
        order(MatchInventory.class, "hasSharedSnapshot", "hasData", "hasReturn", "occupied", "hasPendingReturn");
        order(MatchInventory.class, "restore", "hasSharedSnapshot", "restoreResult");
        order(MatchInventory.class, "restoreResult", "hasReturn", "occupied", "restoreInternal");
        order(MatchInventory.class, "restoreExternal", "hunt", "hasReturn", "raid", "rainport", "hasPendingReturn", "restoreInternal");
        order(MatchInventory.class, "restoreInternal", "prepare", "clear", "setMode", "write", "removeData");
        order(Deathmatch.class, "prepareJoin", "occupied", "hasReturn");
        order(Deathmatch.class, "entryProblem", "occupied", "hasReturn", "compatible");
        order(Deathmatch.class, "start", "roster", "entryProblem", "preflight", "saveBeforeSwitch", "consume", "enter");
        order(Deathmatch.class, "saveBeforeSwitch", "capture", "save", "rollbackEntry");
        order(Deathmatch.class, "lobbyJoin", "prepareJoin", "saveBeforeSwitch", "addPlayerToTeam", "clearContent");
        order(Deathmatch.class, "restoreWaiting", "restoreResult", "leaveAnyDeathmatchTeam", "restoreLobbyReturn");
        order(ChallengeMode.class, "start", "roster", "checkJoin", "capture", "prepare", "firstRestTicks", "publishShop", "enter", "consume", "firstRestSeconds");
        order(ChallengeMode.class, "tickSession", "saturate", "limit", "spawnInterval");
        order(ChallengeMode.class, "rejoin", "restore");
        order(ChallengeMode.class, "respawn", "restore");

        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), new ArrayList<>(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        locked(registries);
        var snapshot = new CompoundTag();
        snapshot.putString("dimension", "minecraft:overworld");
        for (var key : List.of("x", "y", "z")) snapshot.putDouble(key, 10);
        snapshot.putInt("mode", 1);
        snapshot.putFloat("health", 20);
        snapshot.putInt("foodLevel", 19);
        snapshot.putInt("Selected", 8);
        snapshot.putInt("Unlocked", 12);
        var hidden = new ListTag();
        var hiddenStack = new CompoundTag();
        hiddenStack.putInt("Slot", 34);
        hidden.add(new ItemStack(Items.LAPIS_LAZULI, 7).save(registries, hiddenStack));
        snapshot.put("Locked", hidden);
        var items = new ListTag();
        for (int i = 0; i < 41; i++) {
            var tag = new CompoundTag();
            tag.putByte("Slot", (byte) (i < 36 ? i : i == 40 ? 150 : i - 36 + 100));
            items.add(new ItemStack(Items.GOLD_INGOT, i + 1).save(registries, tag));
        }
        snapshot.put("Items", items);
        snapshot.putInt("StackCount", 41);
        snapshot.put("Carried", new ItemStack(Items.EMERALD, 23).save(registries));
        var craft = new ListTag();
        for (int i = 0; i < 4; i++) craft.add(new ItemStack(Items.REDSTONE, i + 1).save(registries));
        snapshot.put("Craft", craft);

        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(snapshot, bytes);
        var reloaded = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap());
        check(ChallengeInventory.complete(reloaded) && snapshot.equals(reloaded), "restart and signed offhand slot");
        var menu = ChallengeInventory.decodeMenu(registries, reloaded);
        var old = new CompoundTag();
        old.put("Items", items.copy());
        old.putInt("Selected", 8);
        check(MatchInventory.legacy(old) && !MatchInventory.legacy(snapshot), "legacy bomb/deathmatch data");
        old.putInt("mode", 1);
        check(!MatchInventory.legacy(old) && !InventorySnapshot.complete(old), "no partial downgrade to legacy");
        var match = reloaded.copy();
        for (String key : List.of("dimension", "x", "y", "z", "health", "foodLevel")) match.remove(key);
        check(InventorySnapshot.complete(match) && !ChallengeInventory.complete(match), "match snapshot independent of health");
        for (String key : List.of("mode", "Items", "Selected", "StackCount", "Carried", "Craft", "Locked", "Unlocked")) {
            var damaged = match.copy();
            damaged.remove(key);
            check(!InventorySnapshot.complete(damaged) && !MatchInventory.legacy(damaged), "reject incomplete match " + key);
        }
        match.putInt("Selected", 9);
        check(!InventorySnapshot.complete(match), "outside hotbar");
        match.putInt("Selected", 8);
        match.getCompound("Carried").putString("id", "cs2:unregistered_item");
        try {
            InventorySnapshot.decodeMenu(registries, match);
            throw new AssertionError("missing carried item accepted");
        } catch (RuntimeException expected) {
            check(match.getCompound("Carried").getString("id").equals("cs2:unregistered_item"), "preserve undecodable data");
        }
        // Harmless NBT normalization differences (default namespace, byte count) must decode cleanly.
        var normalized = reloaded.copy();
        var looseCarried = new CompoundTag();
        looseCarried.putString("id", "emerald");
        looseCarried.putByte("count", (byte) 3);
        normalized.put("Carried", looseCarried);
        var looseMenu = InventorySnapshot.decodeMenu(registries, normalized);
        check(looseMenu.carried().is(Items.EMERALD) && looseMenu.carried().getCount() == 3,
                "accept harmless NBT normalization on carried item");
        var looseBag = new ListTag();
        var looseSlot = new CompoundTag();
        looseSlot.putByte("Slot", (byte) 0);
        looseSlot.putString("id", "gold_ingot");
        looseSlot.putByte("count", (byte) 5);
        looseBag.add(looseSlot);
        var decodedBag = InventorySnapshot.decodeInventory(registries, null, looseBag);
        check(decodedBag.getItem(0).is(Items.GOLD_INGOT) && decodedBag.getItem(0).getCount() == 5,
                "accept harmless NBT normalization in inventory");
        var badBag = new ListTag();
        var badSlot = new CompoundTag();
        badSlot.putByte("Slot", (byte) 0);
        badSlot.putString("id", "cs2:unregistered_item");
        badSlot.putInt("count", 1);
        badBag.add(badSlot);
        try {
            InventorySnapshot.decodeInventory(registries, null, badBag);
            throw new AssertionError("unregistered inventory item accepted");
        } catch (IllegalStateException expected) {
            check(badBag.getCompound(0).getString("id").equals("cs2:unregistered_item"), "preserve bad slot");
        }
        check(menu.carried().is(Items.EMERALD) && menu.carried().getCount() == 23, "full backpack plus cursor");
        for (int i = 0; i < 4; i++) check(menu.craft()[i].getCount() == i + 1, "crafting input " + i);
        var original = new Inventory(null);
        original.selected = reloaded.getInt("Selected");
        for (int i = 0; i < 41; i++) original.setItem(i, ItemStack.parse(registries, items.getCompound(i)).orElseThrow());
        var target = new Inventory(null);
        target.setItem(8, new ItemStack(Items.DIAMOND));
        target.replaceWith(original);
        check(target.selected == 8 && target.getContainerSize() == 41, "selected hotbar");
        for (int i = 0; i < 41; i++) check(target.getItem(i).getCount() == i + 1, "replace slot " + i);

        for (String key : List.of("mode", "Items", "Selected", "Carried", "Craft", "Locked", "Unlocked", "health")) {
            var damaged = snapshot.copy();
            damaged.remove(key);
            check(!ChallengeInventory.complete(damaged), "reject missing " + key);
        }
        reloaded.remove("Locked");
        reloaded.putInt("Unlocked", -1);
        check(ChallengeInventory.complete(reloaded), "InventoryFree absent");
        items.getCompound(40).putByte("Slot", (byte) 35);
        check(!ChallengeInventory.complete(snapshot), "duplicate slot");
        items.getCompound(40).putByte("Slot", (byte) 99);
        check(!ChallengeInventory.complete(snapshot), "invalid slot");
        items.remove(40);
        check(!ChallengeInventory.complete(snapshot), "truncated inventory");
        reloaded.getList("Craft", net.minecraft.nbt.Tag.TAG_COMPOUND).remove(3);
        check(!ChallengeInventory.complete(reloaded), "truncated crafting grid");
        var diamond = new ItemStack(Items.DIAMOND);
        check(!ChallengeShopItem.matches(diamond), "ignore normal diamonds");
        CustomData.update(DataComponents.CUSTOM_DATA, diamond, data -> {
            data.putBoolean("cs2_shop_item", true);
            data.putString("cs2_shop_id", "challenge/main");
        });
        check(ChallengeShopItem.matches(diamond), "recognize moved shop item");
        target.setItem(8, diamond);
        for (int i = 9; i < 36; i++) target.setItem(i, ItemStack.EMPTY);
        var station = new ChallengeAmmo.Station(9);
        var ammo = net.minecraft.resources.ResourceLocation.parse("tacz:9mm");
        station.gun(ammo);
        station.box(9, ammo, 0, 2, false, false);
        check(station.plan(id -> 60).isEmpty(), "never fill locked boxes or create new ones");
        station.box(7, ammo, 20, 2, false, false);
        check(station.plan(id -> 60).keySet().equals(java.util.Set.of(7)), "use only the available box slot");
        ChallengeAmmoRegression.temporaryBoxes();
        System.out.println("Challenge inventory regression passed (41 slots, cursor, crafting, locked slots, restart, death and restore order)");
    }
}
