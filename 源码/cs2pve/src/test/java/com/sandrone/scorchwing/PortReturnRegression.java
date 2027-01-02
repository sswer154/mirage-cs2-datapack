package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

public final class PortReturnRegression {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Rainport clone and return");
    }

    static void run() throws ReflectiveOperationException {
        var items = new ListTag();
        for (int slot : new int[]{3, 100, 103, 150}) {
            var stack = new CompoundTag();
            stack.putByte("Slot", (byte)slot);
            stack.putString("id", "minecraft:iron_helmet");
            stack.putInt("count", 1);
            var components = new CompoundTag();
            components.putString("minecraft:custom_name", "\"保留物品 " + slot + "\"");
            stack.put("components", components);
            items.add(stack);
        }
        var original = new CompoundTag();
        var entry = new CompoundTag();
        entry.put("items", items.copy());
        entry.putInt("selected", 3);
        entry.putDouble("x", 57.25);
        original.put(PortReturn.ENTRY, entry);
        original.putInt("cs2scorchwing:campaign_mode", 2);
        original.putLong("cs2scorchwing:winch_release", 130);
        original.putString("other:state", "old");
        var respawn = new CompoundTag();
        respawn.putString("other:state", "new");
        PortReturn.copy(original, respawn);
        entry.getList("items", 10).clear();
        var replacement = new CompoundTag();
        PortReturn.copy(respawn, replacement);
        check(respawn.getString("other:state").equals("new") && !replacement.contains("other:state"));
        check(replacement.getInt("cs2scorchwing:campaign_mode") == 2
                && replacement.getLong("cs2scorchwing:winch_release") == 130
                && replacement.getCompound(PortReturn.ENTRY).getDouble("x") == 57.25);
        try {
            PortReturn.restore(replacement, (bag, legacy) -> { throw new IllegalStateException("missing item"); });
            throw new AssertionError("failed decode swallowed");
        } catch (IllegalStateException expected) {
            check(replacement.contains(PortReturn.ENTRY));
        }
        PortReturn.restore(replacement, (bag, legacy) -> check(legacy && bag.get("Items").equals(items)
                && bag.getInt("Selected") == 3));
        check(!replacement.contains(PortReturn.ENTRY));
        PortReturn.restore(replacement, (bag, legacy) -> { throw new AssertionError("returned twice"); });
    }

    // Server world and packet handlers need a live player. Verify the order in
    // their bytecode in addition to exercising real item codecs and NBT below.
    private static void order(Class<?> type, String method, String... expected) throws Exception {
        var node = new ClassNode();
        try (var stream = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
        }
        var body = node.methods.stream().filter(m -> m.name.equals(method)).findFirst().orElseThrow();
        int next = 0;
        for (var op : body.instructions) {
            if (op instanceof MethodInsnNode call && call.name.equals(expected[next]) && ++next == expected.length)
                return;
        }
        throw new AssertionError(type.getSimpleName() + "." + method + " missing " + expected[next]);
    }

    private static ChallengeSlots.Layout plan(HolderLookup.Provider registries, CompoundTag snapshot, int available) {
        var visible = (ListTag)snapshot.get("Items");
        var locked = (ListTag)snapshot.get("Locked");
        ChallengeSlots.preflight(visible, available);
        return ChallengeSlots.plan(visible, locked, ChallengeSlots.decodeLocked(registries, locked), available);
    }

    private static void locked(HolderLookup.Provider registries) throws Exception {
        var snapshot = new CompoundTag();
        snapshot.putInt("mode", 0);
        snapshot.putInt("Unlocked", 0);
        snapshot.putInt("Selected", 3);
        var items = new ListTag();
        var item = new CompoundTag();
        item.putByte("Slot", (byte)3);
        items.add(new ItemStack(Items.CLOCK).save(registries, item));
        snapshot.put("Items", items);
        snapshot.putInt("StackCount", 1);
        snapshot.put("Carried", new CompoundTag());
        var grid = new ListTag();
        for (int i = 0; i < 4; i++) grid.add(new CompoundTag());
        snapshot.put("Craft", grid);

        var vanilla = snapshot.copy();
        vanilla.putInt("Unlocked", -1);
        var plain = new CompoundTag();
        plain.put(PortReturn.ENTRY, PortReturn.encode(vanilla));
        check(!PortReturn.managesSlots(plain));
        PortReturn.restore(plain, (bag, legacy) -> check(!legacy && bag.getInt("Unlocked") == -1));
        check(!plain.contains(PortReturn.ENTRY));

        var gun = new ItemStack(Items.CROSSBOW);
        var data = new CompoundTag();
        data.putString("GunId", "tacz:m4a1");
        data.putInt("GunCurrentAmmoCount", 17);
        gun.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        var records = new ListTag();
        var rifle = new CompoundTag();
        rifle.putInt("Slot", 35);
        records.add(gun.save(registries, rifle));
        var ammo = new CompoundTag();
        ammo.putInt("Slot", 10);
        records.add(new ItemStack(Items.ARROW, 5).save(registries, ammo));
        records.getCompound(0).putByte("Slot", (byte)35);
        records.getCompound(0).putShort("count", (short)1);
        snapshot.put("Locked", records);
        var original = new CompoundTag();
        original.put(PortReturn.ENTRY, PortReturn.encode(snapshot));
        original.putInt(PortReturn.ORIGINAL, 0);
        original.putBoolean(PortReturn.DEFERRED, true);
        check(PortReturn.managesSlots(original));

        var respawn = new CompoundTag();
        PortReturn.copy(original, respawn);
        original.getCompound(PortReturn.ENTRY).getList("Locked", 10).clear();
        var reconnected = new CompoundTag();
        PortReturn.copy(respawn, reconnected);
        respawn.getCompound(PortReturn.ENTRY).remove("Locked");
        check(reconnected.getCompound(PortReturn.ENTRY).get("Locked").equals(records));
        check(reconnected.getBoolean(PortReturn.DEFERRED));
        for (int fault = 0; fault < 8; fault++) {
            var damaged = reconnected.copy();
            var entry = damaged.getCompound(PortReturn.ENTRY);
            var locked = entry.getList("Locked", 10);
            switch (fault) {
                case 0 -> entry.remove("format");
                case 1 -> entry.remove("Locked");
                case 2 -> locked.remove(1);
                case 3 -> locked.getCompound(0).putInt("Slot", 3);
                case 4 -> locked.getCompound(0).putInt("Slot", 10);
                case 5 -> damaged.putInt(PortReturn.ORIGINAL, 3);
                case 6 -> entry.remove("Unlocked");
                case 7 -> entry.remove("StackCount");
            }
            var retained = damaged.copy();
            try {
                PortReturn.restore(damaged, (bag, legacy) -> {
                    check(!legacy);
                    plan(registries, bag, 9);
                });
                throw new AssertionError("accepted invalid entry " + fault);
            } catch (IllegalStateException rejected) {
                check(damaged.equals(retained));
            }
        }
        var retained = reconnected.copy();
        try {
            PortReturn.restore(reconnected, (bag, legacy) -> {
                bag.getList("Locked", 10).clear();
                throw new ReflectiveOperationException("attachment unavailable");
            });
            throw new AssertionError("return failure swallowed");
        } catch (ReflectiveOperationException rejected) {
            check(reconnected.equals(retained));
        }
        PortReturn.restore(reconnected, (bag, legacy) -> {
            check(!legacy && bag.getInt("mode") == 0 && bag.getInt("Unlocked") == 0);
            var originalLayout = plan(registries, bag, 9);
            check(originalLayout.exposed().isEmpty() && originalLayout.hidden().size() == 2);
            check(ItemStack.matches(gun, originalLayout.hidden().get(35)));
            var expanded = plan(registries, bag, 11);
            var restored = InventorySnapshot.decodeInventory(registries, null, (ListTag)bag.get("Items"));
            expanded.stage(restored);
            check(restored.getItem(3).is(Items.CLOCK) && restored.getItem(10).getCount() == 5);
            check(restored.getItem(35).isEmpty() && expanded.hidden().size() == 1);
            check(ItemStack.matches(gun, expanded.hidden().get(35)));
        });
        check(!reconnected.contains(PortReturn.ENTRY) && !reconnected.contains(PortReturn.DEFERRED));
        PortReturn.restore(reconnected, (bag, legacy) -> { throw new AssertionError("locked items returned twice"); });
    }

    public static void main(String[] args) throws Exception {
        order(Rainport.class, "start", "prepare", "enter", "start");
        order(PortKit.class, "prepare", "captureItems", "prepare", "encode");
        order(PortKit.class, "enter", "put", "clear", "ensureLoadoutSlots", "sync");
        order(PortKit.class, "ensureLoadoutSlots", "managesSlots", "ensureAvailable");
        order(Rainport.class, "respawn", "isolated", "restoreMode", "ensureLoadoutSlots");
        order(Rainport.class, "login", "ensureLoadoutSlots", "rejoin");
        order(Campaign.class, "rejoin", "apply", "setGameMode");
        order(Campaign.class, "retry", "apply", "deploy");
        order(CampaignTeam.class, "restoreMode", "isAlive", "putBoolean", "leave", "remove");
        order(PortKit.class, "restore", "prepare", "clear", "setMode", "write");
        order(PortReturn.class, "restore", "complete", "write", "remove");
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), new ArrayList<>(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        locked(RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
    }
}
