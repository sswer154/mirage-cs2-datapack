package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

/** Keep TaCZ-specific classes behind Inner so the standalone whitebox still works without TaCZ. */
public final class HuntTaCZBridge {
    private static final boolean PRESENT = ModList.get().isLoaded("tacz");

    private HuntTaCZBridge() {}

    public static boolean available() { return PRESENT; }

    public static HuntConfig.WeaponCategory classifyHeld(ServerPlayer player) {
        return player == null ? HuntConfig.WeaponCategory.OTHER : classifyStack(player.getMainHandItem());
    }

    public static HuntConfig.WeaponCategory classifyStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return HuntConfig.WeaponCategory.OTHER;
        String id = gunId(stack);
        if (id.isEmpty()) id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return HuntConfig.WeaponCategory.classifyGunId(id);
    }

    static String gunId(ItemStack stack) {
        if (!PRESENT || stack.isEmpty()) return "";
        try {
            return Inner.gunId(stack);
        } catch (LinkageError | RuntimeException e) {
            return "";
        }
    }

    static int findGun(ServerPlayer player, String id) {
        if (id.isEmpty()) return -1;
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (id.equals(gunId(inv.getItem(i)))) return i;
        }
        return -1;
    }

    static boolean giveGun(ServerPlayer p, String id, int ammo, String fallbackItemId, int slot) {
        if (p == null) return false;
        try {
            if (!PRESENT) return putWeapon(p, vanilla(fallbackItemId), slot);
            return Inner.giveGunAndAmmo(p, ResourceLocation.parse(id), ammo, slot);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot create gun {}", id, e);
            return false;
        }
    }

    static boolean refillAmmo(ServerPlayer player, float logisticsMult, int defaultCount) {
        return refillAmmo(player, logisticsMult, defaultCount, null);
    }

    static void checkpointAmmo(ServerPlayer player, HuntPlayerState ps) {
        refillAmmo(player, HuntUpgrades.ammoRefillMultiplier(ps.logisticsLv), 60, ps);
    }

    private static boolean refillAmmo(ServerPlayer player, float logisticsMult, int defaultCount, HuntPlayerState free) {
        if (player == null) return false;
        int amount = Math.max(1, Math.round(defaultCount * logisticsMult));
        if (!PRESENT) return stock(player, new ItemStack(Items.ARROW), Math.max(16, amount / 2));
        try {
            return Inner.refill(player, amount, free);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot refill TaCZ ammo", e);
            return false;
        }
    }

    /** Stage gifts and last-resort rounds target the starter only. Never fill a chamber or an RPG. */
    static int starterRounds(ServerPlayer p, HuntPlayerState ps, int amount, boolean emergency) {
        if (!PRESENT || amount <= 0) return 0;
        try {
            if (emergency && !Inner.allEmpty(p)) return 0;
            for (var starter : HuntLoader.shop().starters()) {
                if (!starter.isGun() || HuntConfig.WeaponCategory.classifyGunId(starter.itemId())
                        != HuntConfig.WeaponCategory.PISTOL || findGun(p, starter.itemId()) < 0) continue;
                var ammo = Inner.ammoId(starter.itemId());
                if (ammo != null) return Inner.freeRounds(p, ps, ammo, amount);
            }
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot issue starter ammunition", e);
        }
        return 0;
    }

    static void expireHeavy(ServerPlayer player, String id) {
        if (!PRESENT || id.isEmpty()) return;
        Inner.removeHeavy(player, ResourceLocation.parse(id));
    }

    static void topOffCurrentMagazineIfEmpty(ServerPlayer player) {
        if (!PRESENT || player == null || classifyHeld(player) == HuntConfig.WeaponCategory.LAUNCHER) return;
        try {
            Inner.topOffMag(player);
        } catch (LinkageError | RuntimeException ignored) {}
    }

    private static ItemStack vanilla(String id) {
        ResourceLocation rl = id == null ? null : ResourceLocation.tryParse(id);
        return rl == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(rl));
    }

    static boolean giveItem(ServerPlayer p, String itemId, int amount) {
        return stock(p, vanilla(itemId), amount);
    }

    private static boolean putWeapon(ServerPlayer p, ItemStack gun, int slot) {
        if (gun.isEmpty()) return false;
        var inv = p.getInventory();
        var prev = inv.getItem(slot);
        if (!prev.isEmpty()) {
            int free = inv.getFreeSlot();
            if (free < 0) return false;
            inv.setItem(free, prev);
        }
        inv.setItem(slot, gun);
        inv.setChanged();
        return true;
    }

    /** Merge first, then fill storage before using hotbar space. Never drop unpaid or excess stock. */
    private static boolean stock(ServerPlayer p, ItemStack sample, int count) {
        if (sample.isEmpty() || count < 1) return false;
        var inv = p.getInventory();
        int limit = Math.min(sample.getMaxStackSize(), inv.getMaxStackSize());
        int space = 0;
        for (var stack : inv.items) {
            if (stack.isEmpty()) space += limit;
            else if (ItemStack.isSameItemSameComponents(stack, sample)) space += Math.max(0, limit - stack.getCount());
        }
        if (space < count) return false;
        for (int pass = 0; pass < 2 && count > 0; pass++) {
            for (int i = 0; i < inv.items.size() && count > 0; i++) {
                int slot = (i + 9) % inv.items.size();
                var stack = inv.getItem(slot);
                if (pass == 0 && ItemStack.isSameItemSameComponents(stack, sample)) {
                    int n = Math.clamp(limit - stack.getCount(), 0, count);
                    stack.grow(n);
                    count -= n;
                } else if (pass == 1 && stack.isEmpty()) {
                    int n = Math.min(limit, count);
                    inv.setItem(slot, sample.copyWithCount(n));
                    count -= n;
                }
            }
        }
        inv.setChanged();
        return count == 0;
    }

    private static final class Inner {
        static String gunId(ItemStack stack) {
            if (stack.getItem() instanceof IGun gun) {
                ResourceLocation id = gun.getGunId(stack);
                return id == null ? "" : id.toString();
            }
            return "";
        }

        static boolean giveGunAndAmmo(ServerPlayer p, ResourceLocation id, int ammo, int slot) {
            var index = TimelessAPI.getCommonGunIndex(id).orElse(null);
            if (index == null) return false;
            var data = index.getGunData();
            var modes = data.getFireModeSet();
            if (modes.isEmpty() || data.getAmmoAmount() < 1) return false;
            var mode = modes.contains(FireMode.AUTO) ? FireMode.AUTO
                    : modes.contains(FireMode.SEMI) ? FireMode.SEMI : modes.getFirst();
            boolean chambered = data.getBolt() != Bolt.OPEN_BOLT;
            var gun = GunItemBuilder.create().setId(id).setCount(1).setFireMode(mode)
                    .setAmmoCount(data.getAmmoAmount() - (chambered ? 1 : 0))
                    .setAmmoInBarrel(chambered).build(p.registryAccess());
            if (gun.isEmpty() || !id.toString().equals(gunId(gun)) || !putWeapon(p, gun, slot)) return false;
            return ammo <= 0 || giveAmmo(p, data.getAmmoId(), ammo);
        }

        static boolean giveAmmo(ServerPlayer p, ResourceLocation id, int count) {
            return id != null && stock(p, AmmoItemBuilder.create().setId(id).setCount(1).build(), count);
        }

        static boolean refill(ServerPlayer p, int amount, HuntPlayerState free) {
            var inv = p.getInventory();
            for (int i = -1; i < inv.getContainerSize(); i++) {
                var stack = i < 0 ? p.getMainHandItem() : inv.getItem(i);
                if (!(stack.getItem() instanceof IGun gun)
                        || classifyStack(stack) == HuntConfig.WeaponCategory.LAUNCHER) continue;
                var index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
                if (index == null) continue;
                var ammo = index.getGunData().getAmmoId();
                if (free != null && ammo != null && HuntLoader.shop().starters().stream()
                        .anyMatch(it -> it.isGun() && HuntConfig.WeaponCategory.classifyGunId(it.itemId())
                                == HuntConfig.WeaponCategory.PISTOL && ammo.equals(ammoId(it.itemId())))) {
                    return freeRounds(p, free, ammo, amount) > 0;
                }
                return giveAmmo(p, ammo, amount);
            }
            return false;
        }

        static ResourceLocation ammoId(String id) {
            var idx = TimelessAPI.getCommonGunIndex(ResourceLocation.parse(id)).orElse(null);
            return idx == null ? null : idx.getGunData().getAmmoId();
        }

        static int freeRounds(ServerPlayer p, HuntPlayerState ps, ResourceLocation id, int amount) {
            int stored = 0;
            var inv = p.getInventory();
            var grid = p.inventoryMenu.getCraftSlots();
            int size = inv.getContainerSize();
            for (int i = -1; i < size + grid.getContainerSize(); i++) {
                var stack = i < 0 ? p.containerMenu.getCarried()
                        : i < size ? inv.getItem(i) : grid.getItem(i - size);
                if (!stack.isEmpty() && stack.getItem() instanceof IAmmo a && id.equals(a.getAmmoId(stack))) {
                    stored += stack.getCount();
                }
            }
            int gift = ps.freePistolRounds(amount, stored);
            return gift > 0 && giveAmmo(p, id, gift) ? gift : 0;
        }

        static boolean allEmpty(ServerPlayer p) {
            Set<ResourceLocation> compatible = new HashSet<>();
            Set<ResourceLocation> spare = new HashSet<>();
            var inv = p.getInventory();
            var grid = p.inventoryMenu.getCraftSlots();
            int size = inv.getContainerSize();
            for (int i = -1; i < size + grid.getContainerSize(); i++) {
                var stack = i < 0 ? p.containerMenu.getCarried()
                        : i < size ? inv.getItem(i) : grid.getItem(i - size);
                if (stack.isEmpty()) continue;
                if (stack.getItem() instanceof IAmmo ammo) {
                    spare.add(ammo.getAmmoId(stack));
                } else if (stack.getItem() instanceof IGun gun
                        && classifyStack(stack) != HuntConfig.WeaponCategory.LAUNCHER) {
                    if (gun.getCurrentAmmoCount(stack) > 0 || gun.hasBulletInBarrel(stack)) return false;
                    var idx = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
                    if (idx != null) compatible.add(idx.getGunData().getAmmoId());
                }
            }
            return !compatible.isEmpty() && java.util.Collections.disjoint(compatible, spare);
        }

        static void topOffMag(ServerPlayer p) {
            var stack = p.getMainHandItem();
            if (!(stack.getItem() instanceof IGun gun) || gun.getCurrentAmmoCount(stack) > 0) return;
            var idx = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
            if (idx == null) return;
            var data = idx.getGunData();
            boolean chambered = data.getBolt() != Bolt.OPEN_BOLT;
            gun.setBulletInBarrel(stack, chambered);
            gun.setCurrentAmmoCount(stack, Math.max(0, data.getAmmoAmount() - (chambered ? 1 : 0)));
        }

        static void removeHeavy(ServerPlayer p, ResourceLocation id) {
            var idx = TimelessAPI.getCommonGunIndex(id).orElse(null);
            var ammo = idx == null ? null : idx.getGunData().getAmmoId();
            p.stopUsingItem();
            remove(p.getInventory(), id, ammo);
            remove(p.inventoryMenu.getCraftSlots(), id, ammo);
            if (belongs(p.containerMenu.getCarried(), id, ammo)) p.containerMenu.setCarried(ItemStack.EMPTY);
            HuntLoadout.sync(p);
        }

        private static void remove(Container container, ResourceLocation id, ResourceLocation ammo) {
            for (int i = 0; i < container.getContainerSize(); i++) {
                if (belongs(container.getItem(i), id, ammo)) container.setItem(i, ItemStack.EMPTY);
            }
        }

        private static boolean belongs(ItemStack stack, ResourceLocation id, ResourceLocation ammo) {
            return id.toString().equals(gunId(stack))
                    || ammo != null && stack.getItem() instanceof IAmmo a && ammo.equals(a.getAmmoId(stack));
        }
    }
}
