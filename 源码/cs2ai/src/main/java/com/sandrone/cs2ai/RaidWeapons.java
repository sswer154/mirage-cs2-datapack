package com.sandrone.cs2ai;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.attachment.AttachmentType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Default weapon and attachment selection for raid and terminal boss roles. */
final class RaidWeapons {
    record Spec(ResourceLocation gun, Map<AttachmentType, ResourceLocation> attachments) {}

    static final ResourceLocation M4A1 = ResourceLocation.parse("tacz:m4a1");
    static final ResourceLocation P90 = ResourceLocation.parse("tacz:p90");
    static final ResourceLocation SILENCER_URSUS = ResourceLocation.parse("tacz:muzzle_silencer_ursus");
    static final ResourceLocation RPK = ResourceLocation.parse("tacz:rpk");
    static final ResourceLocation EXTENDED_MAG_3 = ResourceLocation.parse("tacz:extended_mag_3");
    static final ResourceLocation M249 = ResourceLocation.parse("tacz:m249");
    static final ResourceLocation AK47 = ResourceLocation.parse("tacz:ak47");
    static final ResourceLocation M16A4 = ResourceLocation.parse("tacz:m16a4");
    static final ResourceLocation UMP45 = ResourceLocation.parse("tacz:ump45");
    static final ResourceLocation SCAR_L = ResourceLocation.parse("tacz:scar_l");
    static final ResourceLocation SCAR_H = ResourceLocation.parse("tacz:scar_h");
    static final ResourceLocation HK416D = ResourceLocation.parse("tacz:hk416d");
    static final ResourceLocation AA12 = ResourceLocation.parse("tacz:aa12");
    static final ResourceLocation M1014 = ResourceLocation.parse("tacz:m1014");
    static final ResourceLocation M870 = ResourceLocation.parse("tacz:m870");

    static final List<ResourceLocation> ROGUE_POOL = List.of(AK47, M16A4, UMP45, SCAR_L);
    static final List<ResourceLocation> BLACK_FOX_POOL = List.of(M4A1, P90);

    private RaidWeapons() {}

    static Spec resolve(BotRole role, RandomSource random) {
        return resolve(role, random::nextInt,
                id -> TimelessAPI.getCommonGunIndex(id).isPresent(),
                id -> TimelessAPI.getCommonAttachmentIndex(id).isPresent());
    }

    static Spec resolve(BotRole role, IntUnaryOperator nextInt,
                        Predicate<ResourceLocation> gunExists,
                        Predicate<ResourceLocation> attachmentExists) {
        return switch (role) {
            case ROGUE -> {
                var gun = pickRandom(ROGUE_POOL, nextInt, gunExists);
                if (gun == null && gunExists.test(M4A1)) gun = M4A1;
                yield gun == null ? null : new Spec(gun, Map.of());
            }
            case KNIGHT -> {
                var gun = firstPresent(gunExists, SCAR_H, HK416D, M4A1);
                yield gun == null ? null : new Spec(gun, Map.of());
            }
            case BLACK_DIV, BLACK_DIV_ELITE -> {
                var gun = pickRandom(BLACK_FOX_POOL, nextInt, gunExists);
                yield gun == null ? null : new Spec(gun, silenced(attachmentExists));
            }
            case WEDGE -> gunExists.test(M4A1) ? new Spec(M4A1, silenced(attachmentExists)) : null;
            case BOSS_KILLA -> {
                var gun = firstPresent(gunExists, RPK, M249, AK47);
                if (gun == null) yield null;
                var attachments = RPK.equals(gun) && attachmentExists.test(EXTENDED_MAG_3)
                        ? Map.of(AttachmentType.EXTENDED_MAG, EXTENDED_MAG_3)
                        : Map.<AttachmentType, ResourceLocation>of();
                yield new Spec(gun, attachments);
            }
            case BOSS_TAGILLA -> {
                var gun = firstPresent(gunExists, AA12, M1014, M870);
                yield gun == null ? null : new Spec(gun, Map.of());
            }
        };
    }

    static void equipMeleeIfNeeded(TrainingBot bot, BotRole role) {
        if (role != BotRole.BOSS_TAGILLA) return;
        var mace = new ItemStack(Items.MACE);
        mace.set(DataComponents.ITEM_NAME, Component.literal("Dead Blow 大锤"));
        bot.configureMeleeWeapon(mace);
    }

    private static Map<AttachmentType, ResourceLocation> silenced(Predicate<ResourceLocation> attachmentExists) {
        return attachmentExists.test(SILENCER_URSUS)
                ? Map.of(AttachmentType.MUZZLE, SILENCER_URSUS)
                : Map.of();
    }

    private static ResourceLocation pickRandom(List<ResourceLocation> pool, IntUnaryOperator nextInt,
                                               Predicate<ResourceLocation> gunExists) {
        var available = new ArrayList<ResourceLocation>(pool.size());
        for (var id : pool) {
            if (gunExists.test(id)) available.add(id);
        }
        if (available.isEmpty()) return null;
        if (available.size() == 1) return available.get(0);
        return available.get(Math.floorMod(nextInt.applyAsInt(available.size()), available.size()));
    }

    private static ResourceLocation firstPresent(Predicate<ResourceLocation> gunExists,
                                                 ResourceLocation... candidates) {
        for (var id : candidates) {
            if (gunExists.test(id)) return id;
        }
        return null;
    }
}
