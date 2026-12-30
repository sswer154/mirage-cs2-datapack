package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.config.sync.SyncConfig;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.init.ModItems;
import com.tacz.guns.item.AmmoBoxItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.util.AttachmentDataUtils;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.fml.ModList;

/** Keep TaCZ-specific classes behind Inner so the standalone whitebox still works without TaCZ. */
public final class HuntTaCZBridge {
    private static final boolean PRESENT = ModList.get() != null && ModList.get().isLoaded("tacz");
    static final String PRIMARY_BOX_TAG = "cs2hunt_primary_box";
    static final String SECONDARY_BOX_TAG = "cs2hunt_secondary_box";
    static final String MAG_PCT_TAG = "cs2hunt_mag_pct";

    static int boundedAdd(int current, int delta, int cap) {
        if (cap <= 0 || delta <= 0) return 0;
        int cur = Math.clamp(current, 0, cap);
        int next = Math.min(cap, (int) Math.min((long) cap, (long) cur + delta));
        return Math.max(0, next - cur);
    }

    public enum RefillResult { REFILLED, ALREADY_FULL, FAILED }

    private HuntTaCZBridge() {}

    public static boolean available() { return PRESENT; }

    public static HuntConfig.WeaponCategory classifyHeld(ServerPlayer player) {
        return player == null ? HuntConfig.WeaponCategory.OTHER : classifyStack(player.getMainHandItem());
    }

    /** Only direct melee hits may use the current hand. A projectile retains its launch weapon. */
    static HuntConfig.WeaponCategory classifyHit(DamageSource source, ServerPlayer shooter) {
        Entity direct = source.getDirectEntity();
        if (direct == shooter) return classifyHeld(shooter);
        if (PRESENT && direct != null) {
            try {
                return Inner.projectileCategory(direct);
            } catch (LinkageError | RuntimeException ignored) {
                // Unknown projectile types never inherit weapon bonuses from a subsequent switch.
            }
        }
        return HuntConfig.WeaponCategory.OTHER;
    }

    public static HuntConfig.WeaponCategory classifyStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return HuntConfig.WeaponCategory.OTHER;
        String id = gunId(stack);
        if (id.isEmpty()) id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return HuntConfig.WeaponCategory.classifyGunId(id);
    }

    static boolean isMagExcluded(String rawId, int baseCapacity) {
        if (baseCapacity <= 2) return true;
        if (rawId == null || rawId.isBlank()) return false;
        String id = rawId.toLowerCase(Locale.ROOT);
        return id.contains("rpg") || id.contains("m320") || id.contains("gl_")
                || id.contains("launcher") || id.contains("db_short") || id.contains("db_long");
    }

    static int scaleMag(int baseCapacity, int bonusPct, String gunId) {
        if (bonusPct <= 0 || baseCapacity <= 0 || isMagExcluded(gunId, baseCapacity)) return baseCapacity;
        int pct = Math.clamp(bonusPct, 0, 200);
        long scaled = Math.round(baseCapacity * (100.0 + pct) / 100.0);
        return (int) Math.clamp(Math.max(baseCapacity + 1L, scaled), 1L, 9999L);
    }

    static String gunId(ItemStack stack) {
        if (!PRESENT || stack.isEmpty()) return "";
        try {
            return Inner.gunId(stack);
        } catch (LinkageError | RuntimeException e) {
            return "";
        }
    }

    static String ammoIdString(ItemStack stack) {
        if (!PRESENT || stack.isEmpty()) return "";
        try {
            var rl = Inner.ammoIdOfStack(stack);
            return rl == null ? "" : rl.toString();
        } catch (LinkageError | RuntimeException e) {
            return "";
        }
    }

    static boolean isGun(ItemStack stack) {
        return PRESENT && Inner.isGun(stack);
    }

    static String ammoForGun(String id) {
        if (!PRESENT || id == null || id.isBlank()) return "";
        try {
            return Inner.ammoForGun(id);
        } catch (LinkageError | RuntimeException ignored) {
            return "";
        }
    }

    static String primaryAmmoIdString(ServerPlayer player) {
        if (!PRESENT || player == null) return "";
        try {
            var primary = Inner.findPrimaryGun(player);
            var rl = primary.isEmpty() ? null : Inner.ammoIdOfStack(primary);
            return rl == null ? "" : rl.toString();
        } catch (LinkageError | RuntimeException e) {
            return "";
        }
    }

    static void clearLooseAmmo(ServerPlayer player, String ammoIdStr) {
        if (!PRESENT || player == null || ammoIdStr == null || ammoIdStr.isEmpty()) return;
        try {
            ResourceLocation target = ResourceLocation.tryParse(ammoIdStr);
            if (target == null) return;
            Inner.removeLooseAmmo(player.getInventory(), target);
            Inner.removeLooseAmmo(player.inventoryMenu.getCraftSlots(), target);
        } catch (LinkageError | RuntimeException ignored) {}
    }

    static int findGun(ServerPlayer player, String id) {
        if (id == null || id.isEmpty()) return -1;
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (id.equals(gunId(inv.getItem(i)))) return i;
        }
        return -1;
    }

    static boolean giveGun(ServerPlayer p, String id, int ammo, String fallbackItemId, int slot) {
        return giveGun(p, id, ammo, fallbackItemId, slot, 0, "", Map.of());
    }

    static boolean giveGun(ServerPlayer p, String id, int ammo, String fallbackItemId, int slot, int logisticsLv) {
        return giveGun(p, id, ammo, fallbackItemId, slot, logisticsLv, "", Map.of());
    }

    static boolean giveGun(ServerPlayer p, String id, int ammo, String fallbackItemId, int slot, int logisticsLv,
                           String fireMode, Map<String, String> attachments) {
        if (p == null) return false;
        try {
            if (!PRESENT) return putWeapon(p, vanilla(fallbackItemId), slot);
            return Inner.giveGunAndAmmo(p, ResourceLocation.parse(id), ammo, slot, logisticsLv, fireMode, attachments);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot create gun {}", id, e);
            return false;
        }
    }

    static ItemStack shopIcon(ServerPlayer player, HuntConfig.ShopItemDef item) {
        if (item == null) return ItemStack.EMPTY;
        if (item.isGun()) {
            if (PRESENT && player != null) {
                try {
                    ItemStack gun = Inner.iconGun(player, ResourceLocation.parse(item.itemId()),
                            item.fireMode(), item.attachments());
                    if (!gun.isEmpty()) return gun;
                } catch (LinkageError | RuntimeException ignored) {}
            }
            return vanilla(item.fallbackItem());
        }
        if (item.isAmmo()) {
            if (PRESENT) {
                try {
                    return new ItemStack(ModItems.AMMO_BOX.get());
                } catch (LinkageError | RuntimeException ignored) {}
            }
            return new ItemStack(Items.ARROW);
        }
        if (item.isHeal()) return HuntShop.createMedkit(1);
        return new ItemStack(Items.IRON_CHESTPLATE);
    }

    static boolean giveStack(ServerPlayer p, ItemStack stack) {
        if (p == null || stack == null || stack.isEmpty()) return false;
        return stock(p, stack.copyWithCount(1), stack.getCount());
    }

    static boolean ensurePrimaryAmmoBox(ServerPlayer p, int boxLevel, boolean fillFull) {
        if (!PRESENT || p == null) return true;
        try {
            var primary = Inner.findPrimaryGun(p);
            var ammo = primary.isEmpty() ? null : Inner.ammoIdOfStack(primary);
            return Inner.ensureAmmoBox(p, PRIMARY_BOX_TAG, boxLevel, ammo, fillFull);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot initialize TaCZ primary ammo box", e);
            return false;
        }
    }

    static boolean ensureSecondaryAmmoBox(ServerPlayer p, int boxLevel, boolean fillFull) {
        if (!PRESENT || p == null) return true;
        try {
            var pistol = Inner.findPistolGun(p);
            var ammo = pistol.isEmpty() ? null : Inner.ammoIdOfStack(pistol);
            return Inner.ensureAmmoBox(p, SECONDARY_BOX_TAG, boxLevel, ammo, fillFull);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot initialize TaCZ secondary ammo box", e);
            return false;
        }
    }

    static boolean upgradeLogisticsGear(ServerPlayer p, int nextLevel) {
        if (!PRESENT) return true;
        try {
            return Inner.upgradeLogisticsGear(p, nextLevel);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot upgrade logistics gear", e);
            return false;
        }
    }

    static RefillResult refillPrimaryAmmoBox(ServerPlayer p, HuntPlayerState ps) {
        if (p == null || ps == null) return RefillResult.FAILED;
        if (!PRESENT) return stock(p, new ItemStack(Items.ARROW), 30) ? RefillResult.REFILLED : RefillResult.FAILED;
        try {
            return Inner.refillAmmoBoxes(p, ps);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot refill TaCZ ammo boxes", e);
            return RefillResult.FAILED;
        }
    }

    static void checkpointAmmo(ServerPlayer player, HuntPlayerState ps) {
        if (player == null || ps == null) return;
        if (!PRESENT) {
            stock(player, new ItemStack(Items.ARROW), 30);
            return;
        }
        try {
            if (!Inner.findPrimaryGun(player).isEmpty()) {
                var ammo = Inner.ammoIdOfStack(Inner.findPrimaryGun(player));
                if (ammo != null) Inner.ensureAmmoBox(player, PRIMARY_BOX_TAG, HuntUpgrades.ammoBoxLevel(ps.logisticsLv), ammo, true);
            }
            starterRounds(player, ps, 60, false);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot refill checkpoint ammo", e);
        }
    }

    /** Stage gifts and emergency rounds fill the sidearm ammo box up to capacity without spilling loose ammo. */
    static int starterRounds(ServerPlayer p, HuntPlayerState ps, int amount, boolean emergency) {
        if (!PRESENT || p == null || ps == null || amount <= 0) return 0;
        try {
            if (emergency && !Inner.allEmpty(p)) return 0;
            return Inner.addToSecondaryAmmoBox(p, ps, amount);
        } catch (LinkageError | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot top up secondary ammo box", e);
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
        static HuntConfig.WeaponCategory projectileCategory(Entity direct) {
            if (direct instanceof EntityKineticBullet bullet && bullet.getGunId() != null) {
                return HuntConfig.WeaponCategory.classifyGunId(bullet.getGunId().toString());
            }
            return HuntConfig.WeaponCategory.OTHER;
        }

        static boolean isGun(ItemStack stack) {
            return stack.getItem() instanceof IGun;
        }

        static String ammoForGun(String id) {
            return TimelessAPI.getCommonGunIndex(ResourceLocation.parse(id))
                    .map(index -> index.getGunData().getAmmoId()).map(ResourceLocation::toString).orElse("");
        }

        static String gunId(ItemStack stack) {
            if (stack.getItem() instanceof IGun gun) {
                ResourceLocation id = gun.getGunId(stack);
                return id == null ? "" : id.toString();
            }
            return "";
        }

        static ResourceLocation ammoIdOfStack(ItemStack stack) {
            if (!(stack.getItem() instanceof IGun gun)) return null;
            ResourceLocation gid = gun.getGunId(stack);
            if (gid == null) return null;
            var idx = TimelessAPI.getCommonGunIndex(gid).orElse(null);
            if (idx == null) return null;
            var ammo = idx.getGunData().getAmmoId();
            return ammo == null || DefaultAssets.EMPTY_AMMO_ID.equals(ammo) ? null : ammo;
        }

        static ItemStack findPrimaryGun(ServerPlayer p) {
            var inv = p.getInventory();
            ItemStack slot0 = inv.getItem(0);
            if (isPrimaryGun(slot0)) return slot0;
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                if (isPrimaryGun(s)) return s;
            }
            return ItemStack.EMPTY;
        }

        private static boolean isPrimaryGun(ItemStack s) {
            if (s.isEmpty() || !(s.getItem() instanceof IGun)) return false;
            var cat = classifyStack(s);
            return cat != HuntConfig.WeaponCategory.PISTOL && cat != HuntConfig.WeaponCategory.LAUNCHER;
        }

        static ItemStack findPistolGun(ServerPlayer p) {
            var inv = p.getInventory();
            ItemStack slot1 = inv.getItem(1);
            if (isPistolGun(slot1)) return slot1;
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                if (isPistolGun(s)) return s;
            }
            return ItemStack.EMPTY;
        }

        private static boolean isPistolGun(ItemStack s) {
            return !s.isEmpty() && s.getItem() instanceof IGun
                    && classifyStack(s) == HuntConfig.WeaponCategory.PISTOL;
        }

        static int boxCapacity(ResourceLocation ammoId, int boxLevel) {
            if (ammoId == null) return 0;
            var idx = TimelessAPI.getCommonAmmoIndex(ammoId).orElse(null);
            if (idx == null) return 0;
            int stacksPerTier = Math.max(1, SyncConfig.AMMO_BOX_STACK_SIZE.get());
            long cap = (long) idx.getStackSize() * stacksPerTier * (Math.clamp(boxLevel, 0, AmmoBoxItem.DIAMOND_LEVEL) + 1);
            return (int) Math.clamp(cap, 0L, Integer.MAX_VALUE);
        }

        private record BoxSlot(ItemStack stack, Consumer<ItemStack> replace) {}

        private static AttachmentType parseAttachmentType(String key) {
            if (key == null) return AttachmentType.NONE;
            return switch (key.trim().toUpperCase(Locale.ROOT)) {
                case "SCOPE" -> AttachmentType.SCOPE;
                case "MUZZLE" -> AttachmentType.MUZZLE;
                case "GRIP" -> AttachmentType.GRIP;
                case "EXTENDED_MAG" -> AttachmentType.EXTENDED_MAG;
                case "STOCK" -> AttachmentType.STOCK;
                case "LASER" -> AttachmentType.LASER;
                default -> AttachmentType.NONE;
            };
        }

        private static void applyAttachments(GunItemBuilder builder, Map<String, String> attachments) {
            if (attachments == null || attachments.isEmpty()) return;
            for (var entry : attachments.entrySet()) {
                AttachmentType type = parseAttachmentType(entry.getKey());
                if (type == AttachmentType.NONE) continue;
                String raw = entry.getValue();
                if (raw == null || raw.isBlank()) continue;
                ResourceLocation attId = ResourceLocation.tryParse(raw.trim());
                if (attId != null && TimelessAPI.getCommonAttachmentIndex(attId).isPresent()) {
                    builder.putAttachment(type, attId);
                }
            }
        }

        private static FireMode pickFireMode(List<FireMode> modes, String preferred) {
            if (preferred != null && !preferred.isBlank()) {
                String key = preferred.trim().toUpperCase(Locale.ROOT);
                for (FireMode fm : modes) {
                    if (fm.name().equalsIgnoreCase(key)) return fm;
                }
            }
            return modes.contains(FireMode.AUTO) ? FireMode.AUTO
                    : modes.contains(FireMode.SEMI) ? FireMode.SEMI : modes.getFirst();
        }

        private static int attachedBaseMag(ItemStack stack, GunData data) {
            int fallback = data.getAmmoAmount();
            if (stack == null || stack.isEmpty()) return fallback;
            ItemStack probe = stack.copy();
            CustomData custom = probe.get(DataComponents.CUSTOM_DATA);
            if (custom != null && custom.contains(MAG_PCT_TAG)) {
                CustomData.update(DataComponents.CUSTOM_DATA, probe, tag -> tag.remove(MAG_PCT_TAG));
            }
            int resolved = AttachmentDataUtils.getAmmoCountWithAttachment(probe, data);
            return resolved > 0 ? resolved : fallback;
        }

        static ItemStack iconGun(ServerPlayer p, ResourceLocation id, String fireMode, Map<String, String> attachments) {
            var index = TimelessAPI.getCommonGunIndex(id).orElse(null);
            if (index == null) return ItemStack.EMPTY;
            var builder = GunItemBuilder.create().setId(id).setCount(1)
                    .setAmmoCount(0).setAmmoInBarrel(false);
            var modes = index.getGunData().getFireModeSet();
            if (!modes.isEmpty()) builder.setFireMode(pickFireMode(modes, fireMode));
            applyAttachments(builder, attachments);
            var gun = builder.build(p.registryAccess());
            return !gun.isEmpty() && id.toString().equals(gunId(gun)) ? gun : ItemStack.EMPTY;
        }

        private static boolean isBox(ItemStack stack, String boxTag) {
            if (!(stack.getItem() instanceof IAmmoBox)) return false;
            var tag = stack.get(DataComponents.CUSTOM_DATA);
            return tag != null && tag.contains(boxTag);
        }

        /** InventoryMenu also exposes the offhand and crafting input slots. Exclude the craft result. */
        private static BoxSlot findBox(ServerPlayer player, String boxTag) {
            for (var slot : player.inventoryMenu.slots) {
                if (slot.container != player.getInventory() && slot.container != player.inventoryMenu.getCraftSlots()) continue;
                if (isBox(slot.getItem(), boxTag)) return new BoxSlot(slot.getItem(), slot::set);
            }
            var menu = player.containerMenu;
            return isBox(menu.getCarried(), boxTag) ? new BoxSlot(menu.getCarried(), menu::setCarried) : null;
        }

        private static BoxSlot emptyStorage(ServerPlayer p) {
            var inv = p.getInventory();
            for (int i = 0; i < inv.items.size(); i++) {
                int slot = (i + 9) % inv.items.size();
                if (inv.getItem(slot).isEmpty()) return new BoxSlot(ItemStack.EMPTY, box -> inv.setItem(slot, box));
            }
            return null;
        }

        static boolean ensureAmmoBox(ServerPlayer p, String boxTag, int boxLevel, ResourceLocation ammoId, boolean fillFull) {
            int level = Math.clamp(boxLevel, 0, AmmoBoxItem.DIAMOND_LEVEL);
            var slot = findBox(p, boxTag);
            if (slot == null) slot = emptyStorage(p);
            if (slot == null) return false;
            ItemStack box = slot.stack().isEmpty() ? new ItemStack(ModItems.AMMO_BOX.get()) : slot.stack().copy();
            if (!(box.getItem() instanceof IAmmoBox api)) return false;
            box = api.setAmmoLevel(box, level);
            if (box.isEmpty() || api.getAmmoLevel(box) != level) return false;
            CustomData.update(DataComponents.CUSTOM_DATA, box, tag -> tag.putBoolean(boxTag, true));
            if (ammoId != null) {
                int cap = boxCapacity(ammoId, level);
                if (cap <= 0 || DefaultAssets.EMPTY_AMMO_ID.equals(ammoId)) return false;
                boolean changedCaliber = !ammoId.equals(api.getAmmoId(box));
                api.setAmmoId(box, ammoId);
                if (fillFull || changedCaliber || api.getAmmoCount(box) > cap) api.setAmmoCount(box, cap);
                if (!ammoId.equals(api.getAmmoId(box)) || (fillFull && api.getAmmoCount(box) != cap)) return false;
            }
            slot.replace().accept(box);
            p.getInventory().setChanged();
            return true;
        }

        static int addToSecondaryAmmoBox(ServerPlayer p, HuntPlayerState ps, int amount) {
            ItemStack pistol = findPistolGun(p);
            if (pistol.isEmpty()) return 0;
            ResourceLocation ammoId = ammoIdOfStack(pistol);
            int level = HuntUpgrades.ammoBoxLevel(ps.logisticsLv);
            int cap = boxCapacity(ammoId, level);
            if (ammoId == null || cap <= 0) return 0;
            var slot = findBox(p, SECONDARY_BOX_TAG);
            if (slot == null) slot = emptyStorage(p);
            if (slot == null) return 0;
            ItemStack box = slot.stack().isEmpty() ? new ItemStack(ModItems.AMMO_BOX.get()) : slot.stack().copy();
            if (!(box.getItem() instanceof IAmmoBox api)) return 0;
            box = api.setAmmoLevel(box, level);
            if (box.isEmpty() || api.getAmmoLevel(box) != level) return 0;
            CustomData.update(DataComponents.CUSTOM_DATA, box, tag -> tag.putBoolean(SECONDARY_BOX_TAG, true));
            int current = ammoId.equals(api.getAmmoId(box)) ? Math.clamp(api.getAmmoCount(box), 0, cap) : 0;
            int added = boundedAdd(current, amount, cap);
            if (added <= 0) return 0;
            api.setAmmoId(box, ammoId);
            api.setAmmoCount(box, current + added);
            slot.replace().accept(box);
            p.getInventory().setChanged();
            HuntLoadout.sync(p);
            return added;
        }

        static boolean upgradeLogisticsGear(ServerPlayer p, int nextLevel) {
            int boxLevel = HuntUpgrades.ammoBoxLevel(nextLevel);
            int magPct = HuntUpgrades.magazineBonusPct(nextLevel);
            ItemStack primary = findPrimaryGun(p);
            ResourceLocation primaryAmmo = primary.isEmpty() ? null : ammoIdOfStack(primary);
            if (!primary.isEmpty() && primaryAmmo == null) return false;
            if (!ensureAmmoBox(p, PRIMARY_BOX_TAG, boxLevel, primaryAmmo, primaryAmmo != null)) return false;
            ItemStack pistol = findPistolGun(p);
            if (!pistol.isEmpty()) {
                ResourceLocation sidearmAmmo = ammoIdOfStack(pistol);
                if (sidearmAmmo == null || !ensureAmmoBox(p, SECONDARY_BOX_TAG, boxLevel, sidearmAmmo, true)) return false;
            }
            var inv = p.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (!isPrimaryGun(stack) || !(stack.getItem() instanceof IGun gun)) continue;
                if (gun.useInventoryAmmo(stack)) {
                    // Old builds wrote GunData's default magazine to belt-fed weapons.
                    gun.setCurrentAmmoCount(stack, 0);
                    gun.setBulletInBarrel(stack, false);
                    CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.remove(MAG_PCT_TAG));
                    continue;
                }
                ResourceLocation gid = gun.getGunId(stack);
                if (gid == null) return false;
                var idx = TimelessAPI.getCommonGunIndex(gid).orElse(null);
                if (idx == null) return false;
                GunData data = idx.getGunData();
                int baseMag = attachedBaseMag(stack, data);
                if (baseMag <= 0 || isMagExcluded(gid.toString(), baseMag)) continue;
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(MAG_PCT_TAG, magPct));
            }
            HuntLoadout.sync(p);
            return true;
        }

        private static boolean boxFull(ServerPlayer p, String boxTag, ResourceLocation ammoId, int boxLevel, int cap) {
            var slot = findBox(p, boxTag);
            if (slot == null) return false;
            ItemStack existing = slot.stack();
            return existing.getItem() instanceof IAmmoBox api
                    && ammoId.equals(api.getAmmoId(existing))
                    && api.getAmmoLevel(existing) == boxLevel
                    && api.getAmmoCount(existing) >= cap;
        }

        static RefillResult refillAmmoBoxes(ServerPlayer p, HuntPlayerState ps) {
            int boxLevel = HuntUpgrades.ammoBoxLevel(ps.logisticsLv);
            ItemStack primary = findPrimaryGun(p);
            ItemStack pistol = findPistolGun(p);
            if (primary.isEmpty() && pistol.isEmpty()) return RefillResult.FAILED;
            boolean refilled = false;
            if (!primary.isEmpty()) {
                ResourceLocation ammoId = ammoIdOfStack(primary);
                int cap = boxCapacity(ammoId, boxLevel);
                if (ammoId == null || cap <= 0) return RefillResult.FAILED;
                if (!boxFull(p, PRIMARY_BOX_TAG, ammoId, boxLevel, cap)) {
                    if (!ensureAmmoBox(p, PRIMARY_BOX_TAG, boxLevel, ammoId, true)) return RefillResult.FAILED;
                    refilled = true;
                }
            }
            if (!pistol.isEmpty()) {
                ResourceLocation ammoId = ammoIdOfStack(pistol);
                int cap = boxCapacity(ammoId, boxLevel);
                if (ammoId == null || cap <= 0) return RefillResult.FAILED;
                if (!boxFull(p, SECONDARY_BOX_TAG, ammoId, boxLevel, cap)) {
                    if (!ensureAmmoBox(p, SECONDARY_BOX_TAG, boxLevel, ammoId, true)) return RefillResult.FAILED;
                    refilled = true;
                }
            }
            if (!refilled) return RefillResult.ALREADY_FULL;
            HuntLoadout.sync(p);
            return RefillResult.REFILLED;
        }

        static int effectiveMagAmount(ItemStack stack, GunData data, String gunIdStr) {
            int base = attachedBaseMag(stack, data);
            if (base <= 0) return 0;
            CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
            int pct = custom != null && custom.contains(MAG_PCT_TAG) ? custom.copyTag().getInt(MAG_PCT_TAG) : 0;
            return scaleMag(base, pct, gunIdStr);
        }

        static boolean giveGunAndAmmo(ServerPlayer p, ResourceLocation id, int ammo, int slot, int logisticsLv,
                                      String fireMode, Map<String, String> attachments) {
            var index = TimelessAPI.getCommonGunIndex(id).orElse(null);
            if (index == null) return false;
            var data = index.getGunData();
            var modes = data.getFireModeSet();
            if (modes.isEmpty()) return false;
            var mode = pickFireMode(modes, fireMode);
            String idStr = id.toString();
            HuntConfig.WeaponCategory cat = HuntConfig.WeaponCategory.classifyGunId(idStr);
            boolean isPrimary = cat != HuntConfig.WeaponCategory.PISTOL && cat != HuntConfig.WeaponCategory.LAUNCHER;
            var builder = GunItemBuilder.create().setId(id).setCount(1).setFireMode(mode)
                    .setAmmoCount(0).setAmmoInBarrel(false);
            applyAttachments(builder, attachments);
            var gun = builder.build(p.registryAccess());
            if (gun.isEmpty() || !idStr.equals(gunId(gun))) return false;

            if (gun.getItem() instanceof IGun gunApi && !gunApi.useInventoryAmmo(gun)) {
                int baseMag = attachedBaseMag(gun, data);
                if (baseMag > 0) {
                    if (isPrimary && !isMagExcluded(idStr, baseMag)) {
                        int magPct = HuntUpgrades.magazineBonusPct(logisticsLv);
                        if (magPct > 0) {
                            CustomData.update(DataComponents.CUSTOM_DATA, gun, tag -> tag.putInt(MAG_PCT_TAG, magPct));
                        }
                    }
                    int magCap = effectiveMagAmount(gun, data, idStr);
                    boolean chambered = data.getBolt() != Bolt.OPEN_BOLT;
                    gunApi.setBulletInBarrel(gun, chambered);
                    gunApi.setCurrentAmmoCount(gun, Math.max(0, magCap - (chambered ? 1 : 0)));
                }
            }
            if (!putWeapon(p, gun, slot)) return false;
            if (isPrimary) {
                return ensureAmmoBox(p, PRIMARY_BOX_TAG, HuntUpgrades.ammoBoxLevel(logisticsLv), data.getAmmoId(), true);
            }
            if (cat == HuntConfig.WeaponCategory.PISTOL) {
                return ensureAmmoBox(p, SECONDARY_BOX_TAG, HuntUpgrades.ammoBoxLevel(logisticsLv), data.getAmmoId(), true);
            }
            return ammo <= 0 || giveAmmo(p, data.getAmmoId(), ammo);
        }

        static boolean giveAmmo(ServerPlayer p, ResourceLocation id, int count) {
            return id != null && stock(p, AmmoItemBuilder.create().setId(id).setCount(1).build(), count);
        }

        static int countLooseAmmo(ServerPlayer p, ResourceLocation id) {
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
            return stored;
        }

        static int freeRounds(ServerPlayer p, HuntPlayerState ps, ResourceLocation id, int amount) {
            int stored = countLooseAmmo(p, id);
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
                } else if (stack.getItem() instanceof IAmmoBox box) {
                    ResourceLocation boxAmmo = box.getAmmoId(stack);
                    if (boxAmmo != null && !DefaultAssets.EMPTY_AMMO_ID.equals(boxAmmo) && box.getAmmoCount(stack) > 0) {
                        spare.add(boxAmmo);
                    }
                } else if (stack.getItem() instanceof IGun gun
                        && classifyStack(stack) != HuntConfig.WeaponCategory.LAUNCHER) {
                    if (!gun.useInventoryAmmo(stack)
                            && (gun.getCurrentAmmoCount(stack) > 0 || gun.hasBulletInBarrel(stack))) return false;
                    var idx = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
                    if (idx != null) compatible.add(idx.getGunData().getAmmoId());
                }
            }
            return !compatible.isEmpty() && java.util.Collections.disjoint(compatible, spare);
        }

        static void topOffMag(ServerPlayer p) {
            var stack = p.getMainHandItem();
            if (!(stack.getItem() instanceof IGun gun) || gun.useInventoryAmmo(stack)
                    || gun.getCurrentAmmoCount(stack) > 0) return;
            ResourceLocation gid = gun.getGunId(stack);
            var idx = TimelessAPI.getCommonGunIndex(gid).orElse(null);
            if (idx == null) return;
            var data = idx.getGunData();
            if (data.getAmmoAmount() <= 0) return;
            int magCap = effectiveMagAmount(stack, data, gid == null ? "" : gid.toString());
            boolean chambered = data.getBolt() != Bolt.OPEN_BOLT;
            gun.setBulletInBarrel(stack, chambered);
            gun.setCurrentAmmoCount(stack, Math.max(0, magCap - (chambered ? 1 : 0)));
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

        private static void removeLooseAmmo(Container container, ResourceLocation ammo) {
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack s = container.getItem(i);
                if (!s.isEmpty() && s.getItem() instanceof IAmmo a && ammo.equals(a.getAmmoId(s))) {
                    container.setItem(i, ItemStack.EMPTY);
                }
            }
        }

        private static boolean belongs(ItemStack stack, ResourceLocation id, ResourceLocation ammo) {
            return id.toString().equals(gunId(stack))
                    || ammo != null && stack.getItem() instanceof IAmmo a && ammo.equals(a.getAmmoId(stack));
        }
    }
}
