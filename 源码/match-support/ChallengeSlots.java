package cs2_inventory_package;

import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.util.INBTSerializable;

/** InventoryFree stores hidden items separately from Inventory.save. */
final class ChallengeSlots {
    private static final String PACKAGE = "kirderf1.inventoryfree.";
    private record Api(Method read, Method write, Method available, Method sync,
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
        var supplier = (Supplier<?>) Class.forName(PACKAGE + "InventoryFree").getField("LOCKED_INVENTORY").get(null);
        api = new Api(data.getMethod("getUnlockedSlots", ServerPlayer.class),
                data.getMethod("setUnlockedSlots", ServerPlayer.class, int.class),
                data.getMethod("getAvailableSlots", ServerPlayer.class),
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
    private final ListTag locked;

    ChallengeSlots(ServerPlayer player, CompoundTag snapshot) throws ReflectiveOperationException {
        access = find(player);
        unlocked = snapshot.getInt("Unlocked");
        if (unlocked == -1 && !snapshot.contains("Locked")) {
            locked = null;
            return;
        }
        if (unlocked < 0 || access == null || !(snapshot.get("Locked") instanceof ListTag items))
            throw new IllegalStateException("无法读取 InventoryFree 锁格记录");
        locked = items;
        // Decode in an independent handler. Unknown items would otherwise be silently dropped.
        var probe = player.getData(access.locked).getClass().getConstructor().newInstance();
        @SuppressWarnings("unchecked")
        var check = (INBTSerializable<ListTag>) probe;
        check.deserializeNBT(player.registryAccess(), locked.copy());
        if (!locked.equals(check.serializeNBT(player.registryAccess())))
            throw new IllegalStateException("无法完整还原锁格物品");
    }

    void clear(ServerPlayer player) throws ReflectiveOperationException {
        if (locked == null) return;
        player.removeData(access.locked);
        access.sync.invoke(null, player);
    }

    void verify(ServerPlayer player) throws ReflectiveOperationException {
        if (locked != null && ((int) access.read.invoke(null, player) != unlocked
                || !locked.equals(player.getData(access.locked).serializeNBT(player.registryAccess()))))
            throw new IllegalStateException("锁格状态或物品核对失败");
    }

    void ensureHotbar(ServerPlayer player) throws ReflectiveOperationException {
        if (access == null) return;
        int count = (int) access.available.invoke(null, player);
        if (count >= 9) return;
        access.write.invoke(null, player, unlocked + 9 - count);
        if ((int) access.available.invoke(null, player) < 9)
            throw new IllegalStateException("挑战快捷栏不足九格");
    }

    void restore(ServerPlayer player, Inventory inventory) throws ReflectiveOperationException {
        if (locked != null) {
            access.write.invoke(null, player, unlocked);
            var hidden = player.getData(access.locked);
            hidden.deserializeNBT(player.registryAccess(), locked.copy());
            verify(player);
            access.sync.invoke(null, player);
        }
        if (access != null) {
            int available = (int) access.available.invoke(null, player);
            for (int i = available; i < Inventory.INVENTORY_SIZE; i++)
                if (!inventory.getItem(i).isEmpty())
                    throw new IllegalStateException("原背包槽位仍被锁定 " + i);
        }
    }
}
