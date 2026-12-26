package com.sandrone.scorchwing;

import com.google.gson.JsonParser;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.fml.ModList;

/** Build detached, validated stacks. The caller owns inventory changes and merges boxes by ammo ID. */
final class PortGuns {
    record Gun(ItemStack gun, ItemStack box, ResourceLocation ammo, int magazine, int reserve) {}
    record Info(String caliber, int magazine, int reserve) {}

    private static final ResourceLocation BULLET = ResourceLocation.parse("tacz:bullet");
    private static final TagKey<DamageType> BULLETS =
        TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.parse("tacz:bullets"));
    private static final ResourceLocation BOX = ResourceLocation.parse("tacz:ammo_box");
    private static final ResourceLocation GUN = ResourceLocation.parse("tacz:modern_kinetic_gun");
    private static final String CALIBER = "cs2scorchwing:caliber";

    static boolean bullet(DamageSource source) {
        return source != null && source.getDirectEntity() instanceof Projectile projectile
            && BULLET.equals(BuiltInRegistries.ENTITY_TYPE.getKey(projectile.getType())) && source.is(BULLETS);
    }

    /** Use the actual projectile. A player can switch hands before a distant shot lands. */
    static String shotKey(DamageSource source, CampaignTeam.Seat seat) {
        if (!bullet(source) || Bridge.SHOT_ID == null) return "";
        try {
            Object id = Bridge.SHOT_ID.invoke(source.getDirectEntity());
            if (id instanceof ResourceLocation gun) {
                if (gun.equals(Bridge.ISSUED.get(seat.primary))) return seat.primary;
                if (gun.equals(Bridge.ISSUED.get(seat.secondary))) return seat.secondary;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // An unsupported optional TaCZ API must not prevent the hit from being counted.
        }
        return "";
    }

    static ResourceLocation gunId(ItemStack stack) {
        if (stack.isEmpty() || !GUN.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) return null;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        String id = data == null ? "" : data.copyTag().getString("GunId");
        return id.isBlank() ? null : ResourceLocation.tryParse(id);
    }

    static ResourceLocation boundAmmo(ItemStack stack) {
        if (!PortKit.role(stack).equals("ammo")) return null;
        String caliber = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(CALIBER);
        return caliber.isBlank() ? null : ResourceLocation.tryParse(caliber);
    }

    static boolean present() {
        return ModList.get() != null && ModList.get().isLoaded("tacz");
    }

    static ItemStack loose(Gun kit,int count) {
        try {
            var item=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo")).orElseThrow();
            var stack=new ItemStack(item,count);
            var api=Class.forName("com.tacz.guns.api.item.IAmmo");
            api.getMethod("setAmmoId",ItemStack.class,ResourceLocation.class).invoke(item,stack,kit.ammo());
            if(count<1 || count>stack.getMaxStackSize() || !(boolean)api.getMethod("isAmmoOfGun",
                    ItemStack.class,ItemStack.class).invoke(item,kit.gun(),stack))
                throw new IllegalStateException("隐藏弹药口径或数量不符 " + kit.ammo());
            return PortKit.tag(stack,"loose");
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("无法装配散装弹药",failure);
        }
    }

    static Info info(ServerPlayer player, String template, int tier) {
        Gun kit = make(player, template, tier);
        return new Info(kit.ammo.toString(), kit.magazine, kit.reserve);
    }

    static Gun make(ServerPlayer player, String template, int tier) {
        return make(player,template,tier,null);
    }

    static Gun hidden(ServerPlayer player, PortArsenal.Weapon weapon) {
        return make(player,weapon.key,0,weapon);
    }

    private static Gun make(ServerPlayer player, String template, int tier, PortArsenal.Weapon hidden) {
        if (!present()) throw new IllegalStateException("未安装 TaCZ");
        if (tier < 0 || tier > 2) throw new IllegalStateException("弹药盒等级无效");
        if (Bridge.API == null) throw new IllegalStateException("TaCZ 接口不可用");
        String spec = template == null ? null : Bridge.PRESETS.get(template);
        if (spec == null) throw new IllegalStateException("缺少港区武器预设");
        try {
            var reader = new StringReader(spec);
            var item = new ItemParser(player.registryAccess()).parse(reader);
            var stack = new ItemInput(item.item(), item.components()).createItemStack(1, false);
            var id = gunId(stack);
            if (reader.canRead() || id == null) throw new IllegalStateException("无效的港区武器预设");
            var kit = Bridge.API.build(stack, id, tier, hidden);
            Bridge.ISSUED.put(template, id);
            return kit;
        } catch (IllegalStateException problem) {
            throw problem;
        } catch (CommandSyntaxException | ReflectiveOperationException | LinkageError | RuntimeException problem) {
            throw new IllegalStateException("无法装配武器 " + template, problem);
        }
    }

    // Only cache bundled item expressions and reflection metadata. Re-read pack data on each request.
    private static final class Bridge {
        static final Map<String, String> PRESETS = presets();
        // Only validated preset IDs, never player data or mutable item stacks.
        static final Map<String, ResourceLocation> ISSUED = new HashMap<>();
        static final Method SHOT_ID = shotId();
        static final Bridge API = load();

        private static Method shotId() {
            try {
                return Class.forName("com.tacz.guns.entity.EntityKineticBullet").getMethod("getGunId");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return null;
            }
        }

        private static Map<String, String> presets() {
            try (var input = PortGuns.class.getResourceAsStream("/scorchwing/port_guns.json")) {
                if (input == null) throw new IOException("Missing port_guns.json");
                var json = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8));
                var result = new HashMap<String, String>();
                json.getAsJsonObject().entrySet().forEach(e -> result.put(e.getKey(), e.getValue().getAsString()));
                return Map.copyOf(result);
            } catch (IOException | RuntimeException problem) {
                LogUtils.getLogger().error("无法读取港区武器预设", problem);
                return Map.of();
            }
        }

        private static Bridge load() {
            try {
                return new Bridge();
            } catch (ReflectiveOperationException | LinkageError | RuntimeException problem) {
                LogUtils.getLogger().error("无法加载港区 TaCZ 接口", problem);
                return null;
            }
        }

        private final Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
        private final Class<?> gun = Class.forName("com.tacz.guns.api.item.IGun");
        private final Class<?> box = Class.forName("com.tacz.guns.api.item.IAmmoBox");
        private final Class<?> slot = Class.forName("com.tacz.guns.api.item.attachment.AttachmentType");
        private final Class<?> data = Class.forName("com.tacz.guns.resource.pojo.data.gun.GunData");
        private final Method gunIndex = api.getMethod("getCommonGunIndex", ResourceLocation.class);
        private final Method attachmentIndex = api.getMethod("getCommonAttachmentIndex", ResourceLocation.class);
        private final Method ammoIndex = api.getMethod("getCommonAmmoIndex", ResourceLocation.class);
        private final Method magSize = Class.forName("com.tacz.guns.util.AttachmentDataUtils")
            .getMethod("getAmmoCountWithAttachment", ItemStack.class, data);
        private final Supplier<?> groups = (Supplier<?>) Class.forName("com.tacz.guns.config.sync.SyncConfig")
            .getField("AMMO_BOX_STACK_SIZE").get(null);
        private final Object empty = Class.forName("com.tacz.guns.api.DefaultAssets").getField("EMPTY_AMMO_ID").get(null);

        private Bridge() throws ReflectiveOperationException {}

        private Object index(Method lookup, ResourceLocation id) throws ReflectiveOperationException {
            return ((Optional<?>) lookup.invoke(null, id))
                .orElseThrow(() -> new IllegalStateException("缺少枪包数据 " + id));
        }

        private Object read(Class<?> type, ItemStack stack, String key) throws ReflectiveOperationException {
            return type.getMethod(key, ItemStack.class).invoke(stack.getItem(), stack);
        }

        private void attachments(ItemStack stack, CompoundTag tag) throws ReflectiveOperationException {
            for (String key : tag.getAllKeys()) {
                if (!key.startsWith("Attachment") || key.equals("AttachmentLock")) continue;
                var part = tag.getCompound(key);
                if (!part.getString("id").equals("tacz:attachment") || part.getInt("count") != 1)
                    throw new IllegalStateException("预设配件格式错误 " + key);
                var id = ResourceLocation.parse(part.getCompound("components")
                    .getCompound("minecraft:custom_data").getString("AttachmentId"));
                index(attachmentIndex, id);
                Object kind = slot.getField(key.substring("Attachment".length())).get(null);
                if (!id.equals(gun.getMethod("getAttachmentId", ItemStack.class, slot)
                        .invoke(stack.getItem(), stack, kind))) {
                    throw new IllegalStateException("配件不兼容 " + id);
                }
            }
        }

        private Gun build(ItemStack stack, ResourceLocation id, int tier, PortArsenal.Weapon hidden) throws ReflectiveOperationException {
            var entry = index(gunIndex, id);
            var spec = entry.getClass().getMethod("getGunData").invoke(entry);
            var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            attachments(stack, tag);
            var mode = (Enum<?>) read(gun, stack, "getFireMode");
            if (!mode.name().equals(tag.getString("GunFireMode"))
                    || !((List<?>) data.getMethod("getFireModeSet").invoke(spec)).contains(mode)) {
                throw new IllegalStateException("预设射击模式不兼容 " + id);
            }
            int magazine = (int) magSize.invoke(null, stack, spec);
            var bolt = (Enum<?>) data.getMethod("getBolt").invoke(spec);
            boolean chambered = !"OPEN_BOLT".equals(bolt.name());
            if (magazine <= 0) throw new IllegalStateException("弹匣容量无效 " + id);
            gun.getMethod("setAttachmentLock", ItemStack.class, boolean.class).invoke(stack.getItem(), stack, true);
            // Match campaign capacity: a chambered round counts toward the advertised total.
            int inMag=magazine-(chambered?1:0);
            gun.getMethod("setCurrentAmmoCount", ItemStack.class, int.class).invoke(stack.getItem(), stack, inMag);
            gun.getMethod("setBulletInBarrel", ItemStack.class, boolean.class).invoke(stack.getItem(), stack, chambered);
            if (!(boolean) read(gun, stack, "hasAttachmentLock") || !id.equals(read(gun, stack, "getGunId"))
                    || (int) read(gun, stack, "getCurrentAmmoCount") != inMag
                    || (boolean) read(gun, stack, "hasBulletInBarrel") != chambered) {
                throw new IllegalStateException("武器装填失败 " + id);
            }

            var ammo = (ResourceLocation) data.getMethod("getAmmoId").invoke(spec);
            if (ammo == null || ammo.equals(empty)) throw new IllegalStateException("缺少口径 " + id);
            var bullets = index(ammoIndex, ammo);
            int size = (int) bullets.getClass().getMethod("getStackSize").invoke(bullets);
            if (hidden != null) {
                if (magazine != hidden.loaded || !ammo.toString().equals(hidden.ammo) || size <= 0)
                    throw new IllegalStateException("隐藏军械容量或口径不符 " + id);
                return new Gun(PortKit.tag(stack,"hidden"),ItemStack.EMPTY,ammo,magazine,0);
            }
            int count = (int) groups.get();
            if (size <= 0 || count <= 0) throw new IllegalStateException("备弹容量无效 " + ammo);
            int reserve = Math.multiplyExact(tier + 1, Math.multiplyExact(count, size));
            var item = BuiltInRegistries.ITEM.getOptional(BOX).orElseThrow();
            var supply = new ItemStack(item);
            box.getMethod("setAmmoLevel", ItemStack.class, int.class).invoke(item, supply, tier);
            box.getMethod("setAmmoId", ItemStack.class, ResourceLocation.class).invoke(item, supply, ammo);
            box.getMethod("setAmmoCount", ItemStack.class, int.class).invoke(item, supply, reserve);
            // TaCZ clears AmmoId on the last reload. Preserve the issued caliber across empty boxes and retries.
            CustomData.update(DataComponents.CUSTOM_DATA, supply, tagData -> tagData.putString(CALIBER, ammo.toString()));
            if ((boolean) read(box, supply, "isCreative") || (boolean) read(box, supply, "isAllTypeCreative")
                    || (int) read(box, supply, "getAmmoLevel") != tier || !ammo.equals(read(box, supply, "getAmmoId"))
                    || (int) read(box, supply, "getAmmoCount") != reserve
                    || !(boolean) box.getMethod("isAmmoBoxOfGun", ItemStack.class, ItemStack.class)
                        .invoke(item, stack, supply)) {
                throw new IllegalStateException("弹药盒装填失败 " + ammo);
            }
            return new Gun(stack, supply, ammo, magazine, reserve);
        }
    }

    private PortGuns() {}
}
