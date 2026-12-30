package com.sandrone.cs2ai;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.AttachmentItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.util.AttachmentDataUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** A positive list keeps new gun packs from unexpectedly adding a launcher to the lobby. */
final class TerminalArsenal {
    static final String AK = "tacz:ak47";
    private static final Set<String> CALIBERS = Set.of("12g", "338", "762x39", "556x45", "9mm", "50ae",
            "357mag", "308", "45acp", "792x57", "30_06", "57x28", "58x42", "45_70", "500mag", "762x54");
    private static final Set<String> MACHINE_GUNS = Set.of("m249", "rpk", "fn_evolys", "mg42", "lewis", "chauchat");
    private static final Map<String, String> NAMES = new LinkedHashMap<>();
    static {
        add("tacz", "ak47 AK-47", "m4a1 M4A1", "hk416d HK416D", "m16a4 M16A4", "m16a1 M16A1",
                "scar_l SCAR-L", "scar_h SCAR-H", "fn_fal FN FAL", "hk_g3 G3", "aug AUG", "g36k G36K",
                "qbz_191 QBZ-191", "qbz_95 QBZ-95", "type_81 81 式", "spr15hb SPR-15 HB", "mk14 MK14 EBR",
                "sks_tactical 战术 SKS", "hk_mp5a5 MP5A5", "p90 P90", "ump45 UMP45", "uzi UZI",
                "vector45 Vector .45", "m1014 M1014", "m870 M870", "aa12 AA-12", "spas_12 SPAS-12",
                "db_long 双管猎枪", "db_short 短双管猎枪", "ai_awp AWM", "m700 M700", "kar98 Kar98k",
                "springfield1873 春田 1873", "rpk RPK", "m249 M249", "fn_evolys FN EVOLYS");
        add("bf1", "vg15 VG 1-5", "m1916 M1916", "de_lisle 德利尔", "liu 刘氏步枪", "rsc1917 RSC 1917",
                "martini 马提尼", "zk383 ZK-383", "smg0818 SMG 08/18", "vp1915 VP 1915", "model10 Model 10",
                "sjogren 舍格伦", "mg42 MG42", "lewis 刘易斯", "chauchat 绍沙");
        add("tacz", "cz75 CZ75", "deagle 沙漠之鹰", "deagle_golden 黄金沙鹰", "b93r 93R", "glock_17 Glock 17",
                "hk_mk23 MK23", "m1911 M1911", "m9a4 M9A4", "p320 P320", "rhino357 Rhino 357",
                "taurus500 Taurus 500", "lonetrail 远行者", "timeless50 Timeless .50");
        add("bf1", "handgun 手枪", "kolibri 蜂鸟", "obrez 奥布雷兹", "sw_model3 S&W Model 3", "welrod 韦尔罗德");
    }

    private static void add(String pack, String... entries) {
        for (var entry : entries) {
            int split = entry.indexOf(' ');
            NAMES.put(pack + ":" + entry.substring(0, split), entry.substring(split + 1));
        }
    }

    record Gun(String id, String name, boolean pistol, ResourceLocation ammo, int rounds,
               Map<AttachmentType, ResourceLocation> parts, ItemStack prototype) {
        ItemStack weapon() { return prototype.copy(); }
        ItemStack reserve() {
            return AmmoItemBuilder.create().setId(ammo).setCount(rounds).build();
        }
    }

    private record Part(ResourceLocation id, AttachmentType slot, ItemStack stack) {}
    private final Map<String, Gun> guns = new LinkedHashMap<>();

    TerminalArsenal(HolderLookup.Provider registries) {
        var parts = new ArrayList<Part>();
        for (var entry : TimelessAPI.getAllCommonAttachmentIndex()) {
            var id = entry.getKey();
            if (!permittedPart(id)) continue;
            var stack = AttachmentItemBuilder.create().setId(id).build();
            if (!stack.isEmpty()) parts.add(new Part(id, entry.getValue().getType(), stack));
        }
        parts.sort(Comparator.comparing(p -> p.id().toString()));
        NAMES.forEach((id, name) -> {
            var key = ResourceLocation.parse(id);
            if (TimelessAPI.getCommonGunIndex(key).isEmpty()) return;
            try {
                var gun = build(registries, key, name, parts);
                if (gun != null) guns.put(id, gun);
            } catch (RuntimeException error) {
                LogUtils.getLogger().warn("[cs2terminal] incompatible weapon {}", id, error);
            }
        });
    }

    Gun get(String id) { return guns.get(id); }
    List<Gun> list(boolean pistol) { return guns.values().stream().filter(g -> g.pistol == pistol).toList(); }

    private static boolean permittedPart(ResourceLocation id) {
        String path = id.getPath();
        return switch (id.getNamespace()) {
            case "tacz" -> path.startsWith("scope_") || path.startsWith("sight_") || path.startsWith("muzzle_")
                    || path.startsWith("laser_") || path.startsWith("stock_") || path.startsWith("oem_stock_")
                    || path.startsWith("grip_") || path.matches("([a-z]+_)?extended_mag_[123]")
                    || path.equals("ammo_mod_fmj") || path.equals("ammo_mod_hp") || path.equals("ammo_mod_slug")
                    || path.equals("deagle_golden_long_barrel") || path.equals("bayonet_6h3") || path.equals("bayonet_m9");
            case "huanmeng" -> Set.of("bt_545_mag", "dbp191_58_mag", "fmjsx_46_mag", "hp_556_mag",
                    "hp_762_mag", "hydrashok_45_mag", "m856a1_556_mag", "m856_556_mag", "n7n31_9x19_mag",
                    "pp_762_mag", "ps_762x39_mag", "sp_545_mag", "ss197sr_57_laser", "l191_57_muzzle").contains(path);
            case "bf1" -> Set.of("bayonet_general", "raider_club", "ammo_mod_chauchat", "grip_light_bipods", "grip_trench_bipods",
                    "laser_integrated", "marksman_scope", "oem_muzzle_choke", "sight_fusion_holo",
                    "sight_nydar", "sight_okp8", "sight_reflector", "sniper_scope").contains(path);
            default -> false;
        };
    }

    private static Gun build(HolderLookup.Provider registries, ResourceLocation id, String name, List<Part> parts) {
        var index = TimelessAPI.getCommonGunIndex(id).orElseThrow();
        var data = index.getGunData();
        var ammo = data.getAmmoId();
        if (!"tacz".equals(ammo.getNamespace()) || !CALIBERS.contains(ammo.getPath())) return null;
        var explosion = index.getBulletData().getExplosionData();
        if (explosion != null && explosion.isExplode()) return null;
        var type = index.getType();
        if (type.equals("mg") && !MACHINE_GUNS.contains(id.getPath())) return null;
        if (!Set.of("rifle", "smg", "mg", "shotgun", "sniper", "pistol").contains(type)) return null;
        var modes = data.getFireModeSet();
        var mode = modes.contains(FireMode.AUTO) ? FireMode.AUTO : modes.contains(FireMode.SEMI)
                ? FireMode.SEMI : modes.getFirst();
        boolean chambered = data.getBolt() != Bolt.OPEN_BOLT;
        var builder = GunItemBuilder.create().setId(id).setFireMode(mode).setAmmoInBarrel(chambered);
        var template = builder.build(registries);
        var api = IGun.getIGunOrNull(template);
        if (api == null) return null;
        var chosen = new EnumMap<AttachmentType, ResourceLocation>(AttachmentType.class);
        for (var slot : data.getAllowAttachments()) {
            if (!api.allowAttachmentType(template, slot)) return null;
            int best = -1;
            for (var part : parts) {
                if (part.slot != slot || !api.allowAttachment(template, part.stack)) continue;
                int score = rank(id.getPath(), type, part.id);
                if (score > best) {
                    best = score;
                    chosen.put(slot, part.id);
                }
            }
            if (!chosen.containsKey(slot)) return null;
        }
        if (chosen.isEmpty()) return null;
        var gun = builder.putAllAttachment(chosen).build(registries);
        if (gun.isEmpty() || !id.equals(api.getGunId(gun))) return null;
        for (var slot : chosen.entrySet()) {
            if (!slot.getValue().equals(api.getAttachmentId(gun, slot.getKey()))
                    || !api.allowAttachment(gun, api.getAttachment(registries, gun, slot.getKey()))) return null;
        }
        int capacity = AttachmentDataUtils.getAmmoCountWithAttachment(gun, data);
        if (capacity < 1) return null;
        api.setCurrentAmmoCount(gun, capacity - (chambered ? 1 : 0));
        api.setBulletInBarrel(gun, chambered);
        api.setAttachmentLock(gun, true);
        gun.set(DataComponents.ITEM_NAME, Component.literal(name));
        var reserve = AmmoItemBuilder.create().setId(ammo).setCount(1).build();
        if (reserve.isEmpty()) return null;
        int rounds = Math.min(reserve.getMaxStackSize(), TimelessAPI.getCommonAmmoIndex(ammo).orElseThrow().getStackSize());
        if (rounds <= 0) return null;
        return new Gun(id.toString(), name, type.equals("pistol"), ammo, rounds, Map.copyOf(chosen), gun);
    }

    private static int rank(String gun, String type, ResourceLocation part) {
        String p = part.getPath();
        if (p.startsWith("bayonet") || p.equals("raider_club")) return 10;
        if (part.getNamespace().equals("huanmeng")) return switch (p) {
            case "ps_762x39_mag", "n7n31_9x19_mag", "m856a1_556_mag", "dbp191_58_mag" -> 100;
            default -> 80;
        };
        if (type.equals("sniper") || gun.equals("mk14") || gun.equals("sks_tactical")) {
            if (p.equals("scope_lpvo_1_6") || p.equals("scope_vudu")) return 100;
            if (p.equals("scope_mk5hd") || p.equals("scope_standard_8x")) return 95;
            if (p.equals("scope_hamr")) return 90;
        }
        if (type.equals("rifle") || type.equals("mg")) {
            if (p.equals("scope_hamr")) return 99;
            if (p.equals("scope_elcan_4x")) return 91;
        }
        if (p.endsWith("extended_mag_3")) return 76;
        if (p.endsWith("extended_mag_2")) return 72;
        if (p.endsWith("extended_mag_1")) return 68;
        return switch (p) {
            case "sight_exp3", "sight_acro_pistol", "grip_se_5", "stock_carbon_bone_c5",
                    "laser_peq15", "muzzle_brake_cthulhu", "muzzle_choke_sg" -> 90;
            case "oem_stock_tactical", "laser_compact", "sight_coyote", "muzzle_brake_cyclone_d2",
                    "muzzle_compensator_trident", "grip_rk1_b25u", "sight_deltapoint_pistol" -> 85;
            case "ammo_mod_fmj" -> 65;
            default -> p.startsWith("sight_") || p.startsWith("muzzle_brake") ? 50 : 40;
        };
    }
}
