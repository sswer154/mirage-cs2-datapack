package com.sandrone.cs2fairplay;

import com.tacz.guns.api.item.IGun;
import java.util.Locale;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * Attachment-free magazine capacity scaling for Hunt-issued guns.
 * Controlled solely by CUSTOM_DATA NBT {@value #NBT_KEY}; non-Hunt weapons incur zero overhead.
 */
public final class HuntMagCapacity {
    public static final String NBT_KEY = "cs2hunt_mag_pct";

    private HuntMagCapacity() {}

    public static boolean isExcluded(String gunId, int baseCapacity) {
        if (baseCapacity <= 2) return true;
        if (gunId == null || gunId.isBlank()) return false;
        String id = gunId.toLowerCase(Locale.ROOT);
        return id.contains("rpg") || id.contains("m320") || id.contains("gl_")
                || id.contains("launcher") || id.contains("db_short") || id.contains("db_long");
    }

    public static int scale(int baseCapacity, int bonusPct, String gunId) {
        if (bonusPct <= 0 || baseCapacity <= 0 || isExcluded(gunId, baseCapacity)) return baseCapacity;
        int pct = Math.clamp(bonusPct, 0, 200);
        long scaled = Math.round(baseCapacity * (100.0 + pct) / 100.0);
        return (int) Math.clamp(Math.max(baseCapacity + 1L, scaled), 1L, 9999L);
    }

    public static int apply(ItemStack stack, int baseCapacity) {
        if (stack == null || stack.isEmpty() || baseCapacity <= 2) return baseCapacity;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || !data.contains(NBT_KEY)) return baseCapacity;
        int pct = data.copyTag().getInt(NBT_KEY);
        if (pct <= 0) return baseCapacity;
        try {
            return scale(baseCapacity, pct, TacZLookup.gunId(stack));
        } catch (LinkageError | RuntimeException ignored) {
            return baseCapacity;
        }
    }

    private static final class TacZLookup {
        static String gunId(ItemStack stack) {
            if (stack.getItem() instanceof IGun gun) {
                ResourceLocation id = gun.getGunId(stack);
                return id == null ? "" : id.toString();
            }
            return "";
        }
    }
}
