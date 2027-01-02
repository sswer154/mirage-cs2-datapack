package com.sandrone.cs2ai;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.util.AttachmentDataUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemStack;

/** Full Deathmatch shop weapon catalog parsed dynamically from the datapack with an offline fallback. */
final class DeathmatchLoadouts {
    static final String SHOP_RESOURCE_PREFIX = "function/deathmatch/shop/items";

    private static final Pattern CAT_PATTERN = Pattern.compile("cs2_dm_weapon\\s+matches\\s+(\\d+)");
    private static final Pattern BUY_PATTERN = Pattern.compile(
            "cs2shop\\s+buy_gun\\s+(primary|secondary)\\s+\\d+\\s+tacz:modern_kinetic_gun\\[minecraft:custom_data=\\{(.+)\\}\\]");
    private static final Pattern GUN_ID_PATTERN = Pattern.compile("GunId:\"([^\"]+)\"");
    private static final Pattern FIRE_MODE_PATTERN = Pattern.compile("GunFireMode:\"([^\"]+)\"");
    private static final Pattern ATTACHMENT_PATTERN = Pattern.compile(
            "(Attachment[A-Z_]+):\\{components:\\{\"minecraft:custom_data\":\\{AttachmentId:\"([^\"]+)\"\\}\\}");

    private static final Map<ResourceManager, List<Entry>> CACHE = new WeakHashMap<>();

    record Entry(String id, int category, String slot, String gunId, String fireMode,
                 Map<AttachmentType, String> attachments) {
        Entry {
            attachments = attachments == null || attachments.isEmpty() ? Map.of() : Map.copyOf(attachments);
        }

        boolean primary() {
            return "primary".equals(slot) && category >= 1 && category <= 5;
        }

        boolean secondary() {
            return "secondary".equals(slot) || category == 6;
        }
    }

    record Selection(Entry primaryEntry, ItemStack primaryStack, int magazineSize, Bolt bolt,
                     int emptyReloadTicks, int tacticalReloadTicks, ItemStack secondaryStack,
                     DeathmatchTactics.WeaponStyle style, double weaponSight) {}

    // Complete 45-entry fallback snapshot matching data/cs2/function/deathmatch/shop/items/*.mcfunction.
    static final List<Entry> FALLBACK = List.of(
            new Entry("aa12", 4, "primary", "tacz:aa12", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "tacz:extended_mag_1", AttachmentType.GRIP, "tacz:grip_rk1_b25u", AttachmentType.MUZZLE, "tacz:muzzle_brake_mastiff_sg", AttachmentType.SCOPE, "tacz:sight_exp3")),
            new Entry("ak", 1, "primary", "tacz:ak47", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:ps_762x39_mag")),
            new Entry("ak_full", 1, "primary", "tacz:ak47", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:ps_762x39_mag", AttachmentType.MUZZLE, "tacz:muzzle_brake_cyclone_d2", AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:oem_stock_tactical")),
            new Entry("aug", 1, "primary", "tacz:aug", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:hp_556_mag")),
            new Entry("awm", 3, "primary", "tacz:ai_awp", "SEMI", Map.of(AttachmentType.SCOPE, "tacz:scope_standard_8x")),
            new Entry("chauchat", 5, "primary", "bf1:chauchat", "AUTO", Map.of()),
            new Entry("cz75", 6, "secondary", "tacz:cz75", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:n7n31_9x19_mag")),
            new Entry("db4", 4, "primary", "tacz:db_long", "SEMI", Map.of()),
            new Entry("deagle", 6, "secondary", "tacz:deagle", "SEMI", Map.of()),
            new Entry("ef46", 4, "primary", "bf1:m2_2", "AUTO", Map.of()),
            new Entry("fnfal", 1, "primary", "tacz:fn_fal", "AUTO", Map.of(AttachmentType.SCOPE, "tacz:scope_hamr")),
            new Entry("g36k", 1, "primary", "tacz:g36k", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:hp_556_mag", AttachmentType.SCOPE, "tacz:scope_hamr")),
            new Entry("handgun", 6, "secondary", "bf1:handgun", "SEMI", Map.of()),
            new Entry("hk416", 1, "primary", "tacz:hk416d", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:m856a1_556_mag", AttachmentType.GRIP, "tacz:grip_se_5", AttachmentType.MUZZLE, "tacz:muzzle_brake_cthulhu", AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:stock_carbon_bone_c5")),
            new Entry("kar98k", 3, "primary", "tacz:kar98", "SEMI", Map.of()),
            new Entry("lewis", 5, "primary", "bf1:lewis", "AUTO", Map.of(AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:stock_hk_slim_line")),
            new Entry("liu", 3, "primary", "bf1:liu", "BURST", Map.of()),
            new Entry("m16", 1, "primary", "tacz:m16a4", "BURST", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:m856a1_556_mag", AttachmentType.SCOPE, "tacz:sight_uh1")),
            new Entry("m16_full", 1, "primary", "tacz:m16a4", "BURST", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:m856a1_556_mag", AttachmentType.GRIP, "tacz:grip_se_5", AttachmentType.MUZZLE, "tacz:muzzle_silencer_ursus", AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:stock_carbon_bone_c5")),
            new Entry("m1895", 3, "primary", "bf1:man_m95", "SEMI", Map.of(AttachmentType.SCOPE, "tacz:scope_standard_8x")),
            new Entry("m249", 5, "primary", "tacz:m249", "AUTO", Map.of(AttachmentType.GRIP, "tacz:grip_vertical_talon", AttachmentType.MUZZLE, "tacz:muzzle_brake_cyclone_d2", AttachmentType.SCOPE, "tacz:scope_hamr")),
            new Entry("m4a1", 1, "primary", "tacz:m4a1", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:m856a1_556_mag")),
            new Entry("m4a1_full", 1, "primary", "tacz:m4a1", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:m856a1_556_mag", AttachmentType.GRIP, "tacz:grip_se_5", AttachmentType.MUZZLE, "tacz:muzzle_brake_cthulhu", AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:stock_carbon_bone_c5")),
            new Entry("m870", 4, "primary", "tacz:m870", "SEMI", Map.of()),
            new Entry("mg42", 5, "primary", "bf1:mg42", "AUTO", Map.of()),
            new Entry("mk14", 3, "primary", "tacz:mk14", "SEMI", Map.of(AttachmentType.SCOPE, "tacz:scope_elcan_4x")),
            new Entry("mp5", 2, "primary", "tacz:hk_mp5a5", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:n7n31_9x19_mag")),
            new Entry("obrez", 6, "secondary", "bf1:obrez", "SEMI", Map.of()),
            new Entry("p320", 6, "secondary", "tacz:p320", "SEMI", Map.of()),
            new Entry("p90", 2, "primary", "tacz:p90", "AUTO", Map.of()),
            new Entry("qbz191", 1, "primary", "tacz:qbz_191", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:dbp191_58_mag", AttachmentType.GRIP, "tacz:grip_vertical_ranger", AttachmentType.MUZZLE, "tacz:muzzle_brake_cthulhu", AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:stock_carbon_bone_c5")),
            new Entry("qbz95", 5, "primary", "tacz:qbz_95", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "tacz:extended_mag_3", AttachmentType.GRIP, "tacz:grip_rk1_b25u", AttachmentType.SCOPE, "tacz:scope_hamr")),
            new Entry("scar", 1, "primary", "tacz:scar_l", "AUTO", Map.of()),
            new Entry("scar_full", 1, "primary", "tacz:scar_l", "AUTO", Map.of(AttachmentType.GRIP, "tacz:grip_se_5", AttachmentType.MUZZLE, "tacz:muzzle_brake_cthulhu", AttachmentType.SCOPE, "tacz:scope_hamr", AttachmentType.STOCK, "tacz:stock_tactical_ar")),
            new Entry("sks", 3, "primary", "tacz:sks_tactical", "SEMI", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:pp_762_mag", AttachmentType.SCOPE, "tacz:scope_elcan_4x")),
            new Entry("spr15", 3, "primary", "tacz:spr15hb", "SEMI", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:m856a1_556_mag", AttachmentType.SCOPE, "tacz:scope_contender")),
            new Entry("springfield", 3, "primary", "tacz:springfield1873", "SEMI", Map.of(AttachmentType.SCOPE, "tacz:scope_1873_6x")),
            new Entry("sw_model3", 6, "secondary", "bf1:sw_model3", "SEMI", Map.of()),
            new Entry("ump45", 2, "primary", "tacz:ump45", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "huanmeng:hydrashok_45_mag")),
            new Entry("vector", 2, "primary", "tacz:vector45", "AUTO", Map.of(AttachmentType.EXTENDED_MAG, "tacz:light_extended_mag_3", AttachmentType.SCOPE, "tacz:sight_coyote")),
            new Entry("vg15", 1, "primary", "bf1:vg15", "AUTO", Map.of()),
            new Entry("vp1915", 2, "primary", "bf1:vp1915", "BURST", Map.of()),
            new Entry("xm1014", 4, "primary", "tacz:m1014", "SEMI", Map.of()),
            new Entry("xm1014_full", 4, "primary", "tacz:m1014", "SEMI", Map.of(AttachmentType.EXTENDED_MAG, "tacz:ammo_mod_fmj", AttachmentType.MUZZLE, "tacz:muzzle_brake_mastiff_sg", AttachmentType.SCOPE, "tacz:sight_coyote")),
            new Entry("zk383", 2, "primary", "bf1:zk383", "AUTO", Map.of())
    );

    private DeathmatchLoadouts() {}

    static Entry parseFunction(String id, String text) {
        if (text == null || text.isBlank()) return null;
        int category = 0;
        Matcher catMatcher = CAT_PATTERN.matcher(text);
        while (catMatcher.find()) {
            int parsed = Integer.parseInt(catMatcher.group(1));
            if (parsed >= 1 && parsed <= 6) {
                category = parsed;
                break;
            }
        }
        Matcher buyMatcher = BUY_PATTERN.matcher(text);
        if (!buyMatcher.find()) return null;
        String slot = buyMatcher.group(1);
        String nbt = buyMatcher.group(2);
        Matcher gunMatcher = GUN_ID_PATTERN.matcher(nbt);
        if (!gunMatcher.find()) return null;
        String gunId = gunMatcher.group(1);
        Matcher modeMatcher = FIRE_MODE_PATTERN.matcher(nbt);
        String fireMode = modeMatcher.find() ? modeMatcher.group(1) : "AUTO";
        if (category == 0) category = "secondary".equals(slot) ? 6 : 1;
        Map<AttachmentType, String> attachments = new EnumMap<>(AttachmentType.class);
        Matcher attMatcher = ATTACHMENT_PATTERN.matcher(nbt);
        while (attMatcher.find()) {
            String key = attMatcher.group(1).substring("Attachment".length());
            AttachmentType type = parseAttachmentType(key);
            if (type != null) attachments.put(type, attMatcher.group(2));
        }
        return new Entry(id, category, slot, gunId, fireMode, attachments);
    }

    private static AttachmentType parseAttachmentType(String raw) {
        return switch (raw) {
            case "SCOPE" -> AttachmentType.SCOPE;
            case "MUZZLE" -> AttachmentType.MUZZLE;
            case "STOCK" -> AttachmentType.STOCK;
            case "GRIP" -> AttachmentType.GRIP;
            case "EXTENDED_MAG" -> AttachmentType.EXTENDED_MAG;
            case "LASER" -> AttachmentType.LASER;
            default -> null;
        };
    }

    static List<Entry> loadFromDirectory(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        List<Entry> parsed = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            var files = stream.filter(p -> p.getFileName().toString().endsWith(".mcfunction"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path file : files) {
                String name = file.getFileName().toString();
                String id = name.substring(0, name.length() - ".mcfunction".length());
                Entry entry = parseFunction(id, Files.readString(file, StandardCharsets.UTF_8));
                if (entry != null) parsed.add(entry);
            }
        }
        return List.copyOf(parsed);
    }

    static List<Entry> catalog(MinecraftServer server) {
        if (server == null) return FALLBACK;
        ResourceManager resources = server.getResourceManager();
        synchronized (CACHE) {
            List<Entry> cached = CACHE.get(resources);
            if (cached != null) return cached;
        }
        List<Entry> loaded = new ArrayList<>();
        var found = resources.listResources(SHOP_RESOURCE_PREFIX, path -> path.getPath().endsWith(".mcfunction"));
        found.entrySet().stream()
                .filter(e -> "cs2".equals(e.getKey().getNamespace()))
                .sorted(Comparator.comparing(e -> e.getKey().getPath()))
                .forEach(e -> {
                    String path = e.getKey().getPath();
                    String file = path.substring(path.lastIndexOf('/') + 1);
                    String id = file.substring(0, file.length() - ".mcfunction".length());
                    try (var in = e.getValue().open()) {
                        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        Entry entry = parseFunction(id, text);
                        if (entry != null) loaded.add(entry);
                    } catch (IOException ignored) {
                    }
                });
        List<Entry> result = loaded.isEmpty() ? FALLBACK : List.copyOf(loaded);
        synchronized (CACHE) {
            CACHE.put(resources, result);
        }
        return result;
    }

    // The player shop stays complete. Exclude known sniper IDs even when an
    // alternate resource pack lists them under a different category.
    private static final java.util.Set<String> SNIPERS = FALLBACK.stream()
            .filter(entry -> entry.category() == 3).map(Entry::gunId).collect(java.util.stream.Collectors.toSet());

    static boolean botWeapon(int category, String id) {
        return category != 3 && id != null && !SNIPERS.contains(id) && !"tacz:awm".equals(id);
    }

    private static boolean eligible(Entry entry) {
        return botWeapon(entry.category(), entry.gunId());
    }

    static List<Entry> filterPool(List<Entry> pool, int category) {
        if (pool == null || pool.isEmpty()) return List.of();
        pool = pool.stream().filter(DeathmatchLoadouts::eligible).toList();
        if (category == 6) {
            return pool.stream().filter(Entry::secondary).toList();
        }
        if (category >= 1 && category <= 5) {
            var matched = pool.stream().filter(e -> e.category() == category && e.primary()).toList();
            if (!matched.isEmpty()) return matched;
        }
        return pool.stream().filter(Entry::primary).toList();
    }

    static Entry pickEntry(List<Entry> pool, int category, Random random) {
        var candidates = filterPool(pool, category);
        if (candidates.isEmpty()) return null;
        return candidates.get(random.nextInt(candidates.size()));
    }

    static Selection select(MinecraftServer server, HolderLookup.Provider registries, int category, Random random) {
        List<Entry> rawPool = catalog(server);
        List<Entry> loaded = rawPool.stream()
                .filter(entry -> isGunLoaded(entry.gunId()))
                .toList();
        if (loaded.isEmpty()) return null;
        Entry primaryEntry = pickEntry(loaded, category, random);
        if (primaryEntry == null) return null;
        var builtPrimary = buildGun(primaryEntry, registries);
        if (builtPrimary == null) return null;

        ItemStack secondaryStack = ItemStack.EMPTY;
        if (category != 6) {
            var sidearms = filterPool(loaded, 6);
            if (!sidearms.isEmpty()) {
                var sideEntry = sidearms.get(random.nextInt(sidearms.size()));
                var builtSide = buildGun(sideEntry, registries);
                if (builtSide != null) secondaryStack = builtSide.stack();
            }
        }
        var style = DeathmatchTactics.classify(primaryEntry.category(), primaryEntry.gunId());
        double weaponSight = switch (style) {
            case SNIPER -> 1.25;
            case PISTOL, SHOTGUN -> 0.92;
            case SMG -> 0.96;
            case RIFLE, MG -> 1.05;
        };
        return new Selection(primaryEntry, builtPrimary.stack(), builtPrimary.magazine(), builtPrimary.bolt(),
                builtPrimary.emptyReloadTicks(), builtPrimary.tacticalReloadTicks(), secondaryStack, style, weaponSight);
    }

    static boolean isGunLoaded(String gunId) {
        var id = ResourceLocation.tryParse(gunId);
        return id != null && botWeapon(0, id.toString()) && TimelessAPI.getCommonGunIndex(id)
                .map(idx -> !"sniper".equalsIgnoreCase(idx.getType()) && !idx.getGunData().getFireModeSet().isEmpty())
                .orElse(false);
    }

    private record BuiltGun(ItemStack stack, int magazine, Bolt bolt, int emptyReloadTicks, int tacticalReloadTicks) {}

    private static BuiltGun buildGun(Entry entry, HolderLookup.Provider registries) {
        var gunId = ResourceLocation.tryParse(entry.gunId());
        if (gunId == null) return null;
        var index = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        if (index == null || index.getGunData().getFireModeSet().isEmpty()) return null;
        var data = index.getGunData();
        var modes = data.getFireModeSet();
        FireMode desired = parseFireMode(entry.fireMode());
        FireMode fireMode = desired != null && modes.contains(desired) ? desired
                : modes.contains(FireMode.AUTO) ? FireMode.AUTO
                : modes.contains(FireMode.SEMI) ? FireMode.SEMI : modes.iterator().next();
        int baseMag = Math.max(1, data.getAmmoAmount());
        Bolt bolt = data.getBolt();
        boolean chambered = bolt != Bolt.OPEN_BOLT;
        var cooldown = data.getReloadData() == null ? null : data.getReloadData().getCooldown();
        int emptyReloadTicks = cooldown == null ? 44 : Math.clamp(Math.round(cooldown.getEmptyTime() * 20), 15, 160);
        int tacticalReloadTicks = cooldown == null ? 36 : Math.clamp(Math.round(cooldown.getTacticalTime() * 20), 15, 160);

        var builder = GunItemBuilder.create().setId(gunId).setFireMode(fireMode)
                .setAmmoCount(Math.max(0, baseMag - (chambered ? 1 : 0))).setAmmoInBarrel(chambered);
        for (var att : entry.attachments().entrySet()) {
            var attId = ResourceLocation.tryParse(att.getValue());
            if (attId != null && TimelessAPI.getCommonAttachmentIndex(attId).isPresent()) {
                builder.putAttachment(att.getKey(), attId);
            }
        }
        ItemStack stack = builder.build(registries);
        if (stack.isEmpty()) return null;
        int finalMag = baseMag;
        try {
            int attached = AttachmentDataUtils.getAmmoCountWithAttachment(stack, data);
            if (attached > 0) finalMag = attached;
        } catch (RuntimeException ignored) {
        }
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            gun.setCurrentAmmoCount(stack, Math.max(0, finalMag - (chambered ? 1 : 0)));
            gun.setBulletInBarrel(stack, chambered);
        }
        return new BuiltGun(stack, finalMag, bolt, emptyReloadTicks, tacticalReloadTicks);
    }

    private static FireMode parseFireMode(String raw) {
        if (raw == null) return null;
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "AUTO" -> FireMode.AUTO;
            case "SEMI" -> FireMode.SEMI;
            case "BURST" -> FireMode.BURST;
            default -> null;
        };
    }
}
