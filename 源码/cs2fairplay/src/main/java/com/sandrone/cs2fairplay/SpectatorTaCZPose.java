package com.sandrone.cs2fairplay;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.animation.ObjectAnimation;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import java.util.ArrayList;
import net.minecraft.world.item.ItemStack;

/** Loaded only by the optional TaCZ first-person adapter. */
final class SpectatorTaCZPose {
    private SpectatorTaCZPose() {}

    // The local state machine keeps static_idle on the base track under the action.
    // Compose only missing channels in the observer's private copy, before binding
    // listeners. A transition can otherwise interpolate a missing hand back to bind pose.
    static void completeGrip(Object pose, Object idle) {
        if (!(pose instanceof ObjectAnimation action) || !(idle instanceof ObjectAnimation grip)) return;
        var channels = action.getChannels();
        new ObjectAnimation(grip).getChannels().forEach((bone, defaults) -> {
            var keyed = channels.computeIfAbsent(bone, ignored -> new ArrayList<>());
            for (var base : defaults) {
                if (keyed.stream().noneMatch(channel -> channel.type == base.type)) keyed.add(base);
            }
        });
    }

    // When the owner's exact motion is unavailable, follow TaCZ's attachment priority.
    static String melee(ItemStack stack) {
        if (stack.getItem() instanceof IGun gun) {
            if (hasMelee(gun, stack, AttachmentType.MUZZLE)) return "melee_bayonet_1";
            if (hasMelee(gun, stack, AttachmentType.STOCK)) return "melee_stock";
            return TimelessAPI.getClientGunIndex(gun.getGunId(stack))
                    .map(index -> index.getGunData().getMeleeData())
                    .map(melee -> melee.getDefaultMeleeData())
                    .map(melee -> "melee_stock".equals(melee.getAnimationType()) ? "melee_stock" : "melee_push")
                    .orElse("melee_stock");
        }
        return "melee_stock";
    }

    private static boolean hasMelee(IGun gun, ItemStack stack, AttachmentType type) {
        var id = gun.getAttachmentId(stack, type);
        return !DefaultAssets.isEmptyAttachmentId(id) && TimelessAPI.getClientAttachmentIndex(id)
                .map(index -> index.getData().getMeleeData()).isPresent();
    }
}
