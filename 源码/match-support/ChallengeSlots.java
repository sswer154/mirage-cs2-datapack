package cs2_inventory_package;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.util.INBTSerializable;

/** InventoryFree stores hidden items separately from Inventory.save. */
final class ChallengeSlots {
    private static final String PACKAGE = "kirderf1.inventoryfree.";
    private record Api(Method read, Method write, Method available, Method applies, Method capacity, Method sync,
                       AttachmentType<INBTSerializable<ListTag>> locked) {}

    private static Api api;

    @SuppressWarnings("unchecked")
    private static Api find(ServerPlayer player) throws ReflectiveOperationException {
        if (player.isFakePlayer()) return null;
        if (api != null) return api;
        Class<?> data;
        try {
            data = Class.forName(PACKAGE + "PlayerData");
        } catch (ClassNotFoundException absent) {
            if (net.neoforged.fml.ModList.get().isLoaded("inventory_free")) throw absent;
            return null;
        }
        // Once the mod is present an incompatible API must fail the snapshot, never guess 36.
        var mod = Class.forName(PACKAGE + "InventoryFree");
        var supplier = (Supplier<?>) mod.getField("LOCKED_INVENTORY").get(null);
        api = new Api(data.getMethod("getUnlockedSlots", ServerPlayer.class),
                data.getMethod("setUnlockedSlots", ServerPlayer.class, int.class),
                data.getMethod("getAvailableSlots", ServerPlayer.class),
                mod.getMethod("appliesTo", GameType.class), mod.getMethod("getAvailableSlots", int.class),
                Class.forName(PACKAGE + "locked_inventory.LockedInvHandler").getMethod("sendLockedInv", ServerPlayer.class),
                (AttachmentType<INBTSerializable<ListTag>>) supplier.get());
        return api;
    }

    static void capture(ServerPlayer player, CompoundTag snapshot) throws ReflectiveOperationException {
        var access = find(player);
        if (access == null) {
            snapshot.putInt("Unlocked", -1);
            return;
        }
        snapshot.putInt("Unlocked", (int) access.read.invoke(null, player));
        snapshot.put("Locked", player.getData(access.locked).serializeNBT(player.registryAccess()).copy());
    }

    private final Api access;
    private final int unlocked;
    private final Layout layout;

    ChallengeSlots(ServerPlayer player, CompoundTag snapshot, GameType mode) throws ReflectiveOperationException {
        access = find(player);
        unlocked = snapshot.getInt("Unlocked");
        // setUnlockedSlots mutates live attachments and can move or drop stacks.
        // Ask the installed mod about the target mode/config without calling the setter.
        var visible = snapshot.getList("Items", Tag.TAG_COMPOUND);
        int available = Inventory.INVENTORY_SIZE;
        if (access != null) {
            int target = unlocked == -1 ? (int) access.read.invoke(null, player) : unlocked;
            if ((boolean) access.applies.invoke(null, mode))
                available = (int) access.capacity.invoke(null, target);
            preflight(visible, available);
        }
        if (unlocked == -1 && !snapshot.contains("Locked")) {
            layout = null;
            return;
        }
        if (unlocked < 0 || access == null || !(snapshot.get("Locked") instanceof ListTag items))
            throw new IllegalStateException("无法读取 InventoryFree 锁格记录");
        layout = plan(visible, items, decodeLocked(player.registryAccess(), items), available);
        // Decode in an independent handler. Unknown items would otherwise be silently dropped.
        var probe = player.getData(access.locked).getClass().getConstructor().newInstance();
        @SuppressWarnings("unchecked")
        var check = (INBTSerializable<ListTag>) probe;
        check.deserializeNBT(player.registryAccess(), layout.locked.copy());
        verifyLocked(player.registryAccess(), layout.hidden, check.serializeNBT(player.registryAccess()));
    }

    ChallengeSlots(ServerPlayer player, CompoundTag snapshot) throws ReflectiveOperationException {
        this(player, snapshot, GameType.byId(snapshot.getInt("mode")));
    }

    // InventoryFree moves hidden stacks only at the instant its capacity changes. At
    // that point our attachment is empty. Stage newly reachable items ourselves.
    record Layout(ListTag locked, Map<Integer, ItemStack> hidden, Map<Integer, ItemStack> exposed) {
        void stage(Inventory inventory) {
            for (int slot : exposed.keySet()) {
                if (!inventory.getItem(slot).isEmpty())
                    throw new IllegalStateException("解锁格与现有物品冲突 " + slot);
            }
            exposed.forEach((slot, item) -> inventory.setItem(slot, item.copy()));
            verifyVisible(inventory);
        }

        void verifyVisible(Inventory inventory) {
            for (var entry : exposed.entrySet()) {
                if (!ItemStack.matches(entry.getValue(), inventory.getItem(entry.getKey())))
                    throw new IllegalStateException("解锁格物品核对失败 " + entry.getKey());
            }
        }
    }

    static Layout plan(ListTag visible, ListTag locked, Map<Integer, ItemStack> decoded, int available) {
        for (var value : visible) {
            int slot = Byte.toUnsignedInt(((CompoundTag) value).getByte("Slot"));
            if (decoded.containsKey(slot)) throw new IllegalStateException("背包和锁格记录重复 " + slot);
        }
        var retained = new ListTag();
        var hidden = new HashMap<Integer, ItemStack>();
        var exposed = new HashMap<Integer, ItemStack>();
        for (var value : locked) {
            int slot = ((CompoundTag) value).getInt("Slot");
            if (slot < available) {
                exposed.put(slot, decoded.get(slot));
            } else {
                retained.add(value.copy());
                hidden.put(slot, decoded.get(slot));
            }
        }
        return new Layout(retained, Map.copyOf(hidden), Map.copyOf(exposed));
    }

    boolean stage(Inventory inventory) {
        if (layout == null || layout.exposed.isEmpty()) return false;
        layout.stage(inventory);
        return true;
    }

    void verifyVisible(Inventory inventory) {
        if (layout != null) layout.verifyVisible(inventory);
    }

    static void preflight(ListTag visible, int available) {
        if (available < 1 || available > Inventory.INVENTORY_SIZE || !InventorySnapshot.validSlots(visible))
            throw new IllegalStateException("无法核对目标背包格数");
        for (var value : visible) {
            int slot = Byte.toUnsignedInt(((CompoundTag) value).getByte("Slot"));
            if (slot >= available && slot < Inventory.INVENTORY_SIZE)
                throw new IllegalStateException("目标背包槽位仍被锁定 " + slot);
        }
    }

    // InventoryFree writes int slot numbers, while vanilla Inventory uses bytes.
    // Decode both sides with the same registry so default values, namespace and
    // numeric encoding normalize before comparing item, count and components.
    static Map<Integer, ItemStack> decodeLocked(HolderLookup.Provider registries, ListTag records) {
        var stacks = new HashMap<Integer, ItemStack>();
        for (var value : records) {
            if (!(value instanceof CompoundTag entry) || !(entry.contains("Slot", Tag.TAG_INT)
                    || entry.contains("Slot", Tag.TAG_BYTE) || entry.contains("Slot", Tag.TAG_SHORT)))
                throw new IllegalStateException("锁格物品缺少有效槽位");
            int slot = entry.getInt("Slot");
            if (slot < 0 || slot >= Inventory.INVENTORY_SIZE || stacks.containsKey(slot))
                throw new IllegalStateException("锁格槽位无效或重复 " + slot);
            var stack = InventorySnapshot.decode(registries, entry);
            if (stack.isEmpty()) throw new IllegalStateException("锁格物品为空 " + slot);
            stacks.put(slot, stack);
        }
        return stacks;
    }

    static void verifyLocked(HolderLookup.Provider registries, Map<Integer, ItemStack> expected, ListTag records) {
        var actual = decodeLocked(registries, records);
        if (!expected.keySet().equals(actual.keySet())) throw new IllegalStateException("锁格物品槽位核对失败");
        for (var entry : expected.entrySet()) {
            if (!ItemStack.matches(entry.getValue(), actual.get(entry.getKey())))
                throw new IllegalStateException("锁格物品核对失败 " + entry.getKey());
        }
    }

    void clear(ServerPlayer player) throws ReflectiveOperationException {
        if (layout == null) return;
        player.removeData(access.locked);
        access.sync.invoke(null, player);
    }

    void verify(ServerPlayer player) throws ReflectiveOperationException {
        if (layout == null) return;
        if ((int) access.read.invoke(null, player) != unlocked)
            throw new IllegalStateException("锁格状态核对失败");
        verifyLocked(player.registryAccess(), layout.hidden,
                player.getData(access.locked).serializeNBT(player.registryAccess()));
    }

    void ensureHotbar(ServerPlayer player) throws ReflectiveOperationException {
        if (access == null) return;
        int count = (int) access.available.invoke(null, player);
        if (count >= 9) return;
        access.write.invoke(null, player, unlocked + 9 - count);
        if ((int) access.available.invoke(null, player) < 9)
            throw new IllegalStateException("挑战快捷栏不足九格");
    }

    // Call only after the original attachment is isolated. Spectators currently see
    // 36 slots, so query the intended combat mode before they rejoin or retry.
    static void ensureAvailable(ServerPlayer player, GameType mode, int minimum) throws ReflectiveOperationException {
        if (minimum < 1 || minimum > Inventory.INVENTORY_SIZE) throw new IllegalArgumentException("minimum");
        var api = find(player);
        if (api == null || !(boolean) api.applies.invoke(null, mode)) return;
        int unlocked = (int) api.read.invoke(null, player);
        int target = unlocked;
        // Consult the installed config without moving stacks or sending intermediate updates.
        while ((int) api.capacity.invoke(null, target) < minimum) {
            if (target < 0 || target >= Inventory.INVENTORY_SIZE)
                throw new IllegalStateException("可用背包格数不足");
            target++;
        }
        if (target == unlocked) return;
        api.write.invoke(null, player, target);
        if ((int) api.read.invoke(null, player) != target)
            throw new IllegalStateException("背包格数更新失败");
    }

    void restore(ServerPlayer player, Inventory inventory) throws ReflectiveOperationException {
        if (layout != null) {
            access.write.invoke(null, player, unlocked);
            var hidden = player.getData(access.locked);
            hidden.deserializeNBT(player.registryAccess(), layout.locked.copy());
            verify(player);
            access.sync.invoke(null, player);
        }
        if (access != null) {
            int available = (int) access.available.invoke(null, player);
            if (layout != null) {
                for (int slot : layout.hidden.keySet()) {
                    if (slot < available) throw new IllegalStateException("锁格已解锁但物品未转回 " + slot);
                }
            }
            for (int i = available; i < Inventory.INVENTORY_SIZE; i++)
                if (!inventory.getItem(i).isEmpty())
                    throw new IllegalStateException("原背包槽位仍被锁定 " + i);
        }
    }
}
