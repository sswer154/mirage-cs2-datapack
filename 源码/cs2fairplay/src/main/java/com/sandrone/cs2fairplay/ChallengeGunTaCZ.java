package com.sandrone.cs2fairplay;

import com.tacz.guns.api.GunProperties;
import com.tacz.guns.api.event.common.AttachmentPropertyEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.modifier.AttachmentCacheProperty;
import com.tacz.guns.resource.modifier.AttachmentPropertyManager;
import com.tacz.guns.resource.pojo.data.gun.ExtraDamage.DistanceDamagePair;
import com.tacz.guns.resource.pojo.data.gun.MoveSpeed;
import java.util.LinkedList;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Loaded only with TaCZ present. Its draw and fire-mode changes post the same event on both sides. */
final class ChallengeGunTaCZ {
    private ChallengeGunTaCZ() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ChallengeGunTaCZ::properties);
        NeoForge.EVENT_BUS.addListener(ChallengeGunTaCZ::tick);
    }

    private static ResourceLocation gunId(ItemStack stack) {
        return stack.getItem() instanceof IGun gun ? gun.getGunId(stack) : null;
    }

    private static void properties(AttachmentPropertyEvent event) {
        if (!(event.getShooter() instanceof Player player)) return;
        var current = ChallengeGuns.state(player);
        if (current == null) return;
        current.restore();
        current.slot = player.getInventory().selected;
        current.gun = gunId(event.getGunItem());
        current.restoreCache = apply(event.getCacheProperty(), current.rules);
    }

    static Runnable apply(AttachmentCacheProperty cache, ChallengeGunRules rules) {
        var damage = cache.getCache(GunProperties.DAMAGE);
        float armor = cache.getCache(GunProperties.ARMOR_IGNORE);
        int rate = cache.getCache(GunProperties.ROUNDS_PER_MINUTE);
        MoveSpeed moveSpeed = rules.reloadMoveBonusPct() == 0 ? null : optionalMoveSpeed(cache);
        if (rules.damageBonus() != 0) {
            // Keep every distance breakpoint and replace the whole list. Shared pack data stays untouched.
            var copy = new LinkedList<DistanceDamagePair>();
            for (var pair : damage) {
                copy.add(new DistanceDamagePair(pair.getDistance(), rules.damage(pair.getDamage())));
            }
            cache.setCache(GunProperties.DAMAGE, copy);
        }
        if (rules.pierceBonus() != 0) {
            cache.setCache(GunProperties.ARMOR_IGNORE, rules.armorIgnore(armor));
        }
        if (rules.rateBonus() != 0) {
            cache.setCache(GunProperties.ROUNDS_PER_MINUTE, rules.rpm(rate));
        }
        if (moveSpeed != null) {
            cache.setCache(GunProperties.MOVE_SPEED, new MoveSpeed(
                    moveSpeed.getBaseMultiplier(),
                    moveSpeed.getAimMultiplier(),
                    rules.reloadMoveMultiplier(moveSpeed.getReloadMultiplier())));
        }
        // postChangeEvent returns early for an empty hand. Restore the last live cache in place too.
        // Setting the entire cache to null would break a delayed TaCZ subshot still referencing the shooter.
        return () -> {
            if (rules.damageBonus() != 0) cache.setCache(GunProperties.DAMAGE, damage);
            if (rules.pierceBonus() != 0) cache.setCache(GunProperties.ARMOR_IGNORE, armor);
            if (rules.rateBonus() != 0) cache.setCache(GunProperties.ROUNDS_PER_MINUTE, rate);
            if (moveSpeed != null) cache.setCache(GunProperties.MOVE_SPEED, moveSpeed);
        };
    }

    private static MoveSpeed optionalMoveSpeed(AttachmentCacheProperty cache) {
        // TaCZ 1.1.8 calls getValue() on the map entry even when the gun pack omitted this property.
        try {
            return cache.getCache(GunProperties.MOVE_SPEED);
        } catch (NullPointerException missingEntry) {
            return null;
        }
    }

    private static void tick(PlayerTickEvent.Post event) {
        Player player = event.getEntity();
        var current = ChallengeGuns.state(player);
        if (current == null) return;
        if (player instanceof ServerPlayer serverPlayer
                && !ChallengeMode.challengeGunActive(serverPlayer)
                && !PveGunModifier.hasExternal(serverPlayer)) {
            ChallengeGuns.clear(serverPlayer);
            return;
        }
        // Cover same-slot shop replacements where the normal draw callback can be absent.
        if (current.slot != player.getInventory().selected || !Objects.equals(current.gun, gunId(player.getMainHandItem()))) {
            refresh(player);
        }
    }

    static void refresh(Player player) {
        var hand = player.getMainHandItem();
        var current = ChallengeGuns.state(player);
        if (current != null) {
            current.restore();
            current.slot = player.getInventory().selected;
            current.gun = gunId(hand);
        }
        AttachmentPropertyManager.postChangeEvent(player, hand);
    }
}
