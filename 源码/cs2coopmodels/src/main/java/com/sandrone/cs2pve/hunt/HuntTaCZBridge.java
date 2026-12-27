package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.resource.index.CommonGunIndex;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

/** Optional TaCZ bridge with safe vanilla fallbacks when TaCZ is not installed. */
public final class HuntTaCZBridge {
    private static final boolean PRESENT = ModList.get().isLoaded("tacz");

    private HuntTaCZBridge() {}

    public static boolean available() {
        return PRESENT;
    }

    public static HuntConfig.WeaponCategory classifyHeld(ServerPlayer player) {
        if (player == null) return HuntConfig.WeaponCategory.OTHER;
        return classifyStack(player.getMainHandItem());
    }

    public static HuntConfig.WeaponCategory classifyStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return HuntConfig.WeaponCategory.OTHER;
        if (PRESENT) {
            try {
                String id = Inner.gunId(stack);
                if (id != null && !id.isEmpty()) return HuntConfig.WeaponCategory.classifyGunId(id);
            } catch (LinkageError | RuntimeException ignored) {}
        }
        String key = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return HuntConfig.WeaponCategory.classifyGunId(key);
    }

    public static boolean giveGun(ServerPlayer player, String gunIdStr, int ammoCount, String fallbackItemId) {
        if (player == null) return false;
        if (PRESENT && gunIdStr != null && gunIdStr.contains(":")) {
            try {
                return Inner.giveGunAndAmmo(player, ResourceLocation.parse(gunIdStr), ammoCount);
            } catch (LinkageError | RuntimeException e) {
                Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to give TaCZ gun {}", gunIdStr, e);
            }
        }
        Item fallback = fallbackItemId != null && fallbackItemId.contains(":")
                ? BuiltInRegistries.ITEM.get(ResourceLocation.parse(fallbackItemId)) : Items.IRON_SWORD;
        if (fallback == Items.AIR) fallback = Items.IRON_SWORD;
        giveOrDrop(player, new ItemStack(fallback));
        return true;
    }

    public static void refillAmmo(ServerPlayer player, float logisticsMult, int defaultCount) {
        if (player == null) return;
        int amount = Math.max(10, Math.round(defaultCount * logisticsMult));
        if (PRESENT) {
            try {
                if (Inner.refillHeldOrInventory(player, amount)) return;
            } catch (LinkageError | RuntimeException e) {
                Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to refill TaCZ ammo", e);
            }
        }
        giveOrDrop(player, new ItemStack(Items.ARROW, Math.min(64, Math.max(16, amount / 2))));
    }

    public static void topOffCurrentMagazineIfEmpty(ServerPlayer player) {
        if (!PRESENT || player == null) return;
        try {
            Inner.topOffMag(player);
        } catch (LinkageError | RuntimeException ignored) {}
    }

    public static void giveItem(ServerPlayer player, String itemId, int amount) {
        if (player == null || itemId == null || itemId.isBlank()) return;
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
        if (item == Items.AIR) return;
        int left = Math.max(1, amount);
        while (left > 0) {
            int n = Math.min(item.getDefaultMaxStackSize(), left);
            giveOrDrop(player, new ItemStack(item, n));
            left -= n;
        }
    }

    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    private static final class Inner {
        static String gunId(ItemStack stack) {
            if (stack.getItem() instanceof IGun gun) {
                ResourceLocation id = gun.getGunId(stack);
                return id == null ? "" : id.toString();
            }
            return "";
        }

        static boolean giveGunAndAmmo(ServerPlayer player, ResourceLocation id, int ammoCount) {
            Optional<CommonGunIndex> opt = TimelessAPI.getCommonGunIndex(id);
            if (opt.isEmpty()) return false;
            var gunData = opt.get().getGunData();
            int magSize = Math.max(1, gunData.getAmmoAmount());
            ItemStack gunStack = GunItemBuilder.create()
                    .setId(id)
                    .setCount(1)
                    .setAmmoCount(magSize)
                    .setAmmoInBarrel(true)
                    .build(player.registryAccess());
            giveOrDrop(player, gunStack);
            if (ammoCount > 0 && gunData.getAmmoId() != null) {
                ItemStack ammoStack = AmmoItemBuilder.create()
                        .setId(gunData.getAmmoId())
                        .setCount(ammoCount)
                        .build();
                giveOrDrop(player, ammoStack);
            }
            return true;
        }

        static boolean refillHeldOrInventory(ServerPlayer player, int amount) {
            boolean refilled = false;
            ItemStack main = player.getMainHandItem();
            if (main.getItem() instanceof IGun gun) {
                ResourceLocation gunId = gun.getGunId(main);
                var idx = TimelessAPI.getCommonGunIndex(gunId);
                if (idx.isPresent() && idx.get().getGunData().getAmmoId() != null) {
                    ItemStack ammo = AmmoItemBuilder.create()
                            .setId(idx.get().getGunData().getAmmoId())
                            .setCount(amount)
                            .build();
                    giveOrDrop(player, ammo);
                    refilled = true;
                }
            }
            if (!refilled) {
                for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                    ItemStack s = player.getInventory().getItem(i);
                    if (s.getItem() instanceof IGun gun) {
                        var idx = TimelessAPI.getCommonGunIndex(gun.getGunId(s));
                        if (idx.isPresent() && idx.get().getGunData().getAmmoId() != null) {
                            giveOrDrop(player, AmmoItemBuilder.create()
                                    .setId(idx.get().getGunData().getAmmoId())
                                    .setCount(amount)
                                    .build());
                            refilled = true;
                            break;
                        }
                    }
                }
            }
            return refilled;
        }

        static void topOffMag(ServerPlayer player) {
            ItemStack main = player.getMainHandItem();
            if (!(main.getItem() instanceof IGun gun)) return;
            if (gun.getCurrentAmmoCount(main) > 0) return;
            var idx = TimelessAPI.getCommonGunIndex(gun.getGunId(main));
            if (idx.isPresent()) {
                gun.setCurrentAmmoCount(main, Math.max(1, idx.get().getGunData().getAmmoAmount()));
            }
        }
    }
}
