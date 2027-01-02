package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.GameType;

/** Persist the return point alongside the inventory attachment, including across logout and restart. */
final class HuntReturn {
    private HuntReturn() {}

    static boolean pending(ServerPlayer p) {
        return p.getPersistentData().contains(HuntSession.ENTRY_INV_KEY);
    }

    static boolean canEnter(ServerPlayer p) {
        var tags = p.getTags();
        if (tags.contains("cs2_raid_member") || tags.contains("cs2_icebreaker")
                || tags.contains("cs2_terminal_member") || tags.contains("cs2_terminal")
                || tags.contains("cs2_rainport_member") || p.getPersistentData().contains("cs2scorchwing:entry_inventory"))
            return false;
        if (pending(p) || tags.contains(HuntSession.MEMBER_TAG)
                || !p.isAlive() || p.hasDisconnected() || p.isPassenger()) return false;
        if (HuntFairPlayBridge.available()) return HuntFairPlayBridge.preflightInventory(p);
        // Standalone development server. Without the FairPlay bridge only a plain inventory is safe.
        return p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty()
                && p.inventoryMenu.getCraftSlots().isEmpty()
                && decode(p, p.getInventory().save(new ListTag())) != null;
    }

    private static Inventory decode(ServerPlayer p, ListTag items) {
        var inventory = new Inventory(p);
        inventory.load(items);
        return inventory.save(new ListTag()).equals(items) ? inventory : null;
    }

    static boolean save(ServerPlayer p) {
        var state = new CompoundTag();
        state.putString("dimension", p.level().dimension().location().toString());
        state.putDouble("x", p.getX());
        state.putDouble("y", p.getY());
        state.putDouble("z", p.getZ());
        state.putFloat("yaw", p.getYRot());
        state.putFloat("pitch", p.getXRot());
        state.putInt("mode", p.gameMode.getGameModeForPlayer().getId());
        state.putFloat("hp", p.getHealth());
        state.putDouble("maxHealth", p.getAttributeBaseValue(Attributes.MAX_HEALTH));
        state.putFloat("absorption", p.getAbsorptionAmount());
        p.getFoodData().addAdditionalSaveData(state);
        var effects = new ListTag();
        for (var effect : p.getActiveEffects()) effects.add(effect.save());
        state.put("effects", effects);
        if (HuntFairPlayBridge.available()) {
            if (!HuntFairPlayBridge.saveInventory(p)) return false;
        } else {
            state.put("items", p.getInventory().save(new ListTag()));
            state.putInt("selected", p.getInventory().selected);
        }
        p.getPersistentData().put(HuntSession.ENTRY_INV_KEY, state);
        p.addTag(HuntSession.MEMBER_TAG);
        p.removeTag(HuntSession.DOWN_TAG);
        return true;
    }

    static boolean restore(ServerPlayer p) {
        if (!pending(p)) return true;
        HuntFrenzy.clearSpeed(p);
        // FairPlay deliberately refuses to consume the attachment once a connection is gone.
        // The persistent key protects it from other modes until onLogin retries the whole operation.
        if (!p.isAlive() || p.hasDisconnected() || !p.server.isRunning()) return false;
        try {
            HuntFairPlayBridge.clearGunModifier(p);
            HuntWire.sendHud(p, HuntWire.HudPayload.CLEAR);
            HuntWire.sendTelegraphs(p, List.of());
            var data = p.getPersistentData();
            boolean legacy = data.contains(HuntSession.ENTRY_INV_KEY, Tag.TAG_BYTE);
            var state = data.getCompound(HuntSession.ENTRY_INV_KEY);
            if (!legacy) {
                var key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(state.getString("dimension")));
                ServerLevel dest = p.server.getLevel(key);
                if (dest == null) throw new IllegalStateException("原维度未加载");
                p.setCamera(p);
                p.resetFallDistance();
                p.teleportTo(dest, state.getDouble("x"), state.getDouble("y"), state.getDouble("z"),
                        state.getFloat("yaw"), state.getFloat("pitch"));
                if (p.level() != dest) throw new IllegalStateException("返程传送失败");
            }
            if (!state.getBoolean("returned")) {
                if (state.contains("items", Tag.TAG_LIST)) {
                    var inv = decode(p, state.getList("items", Tag.TAG_COMPOUND));
                    if (inv == null) throw new IllegalStateException("背包快照校验失败");
                    HuntLoadout.clear(p);
                    p.setGameMode(GameType.byId(state.getInt("mode")));
                    p.getInventory().replaceWith(inv);
                    p.getInventory().selected = state.getInt("selected");
                    HuntLoadout.sync(p);
                } else if (!HuntFairPlayBridge.available() || !HuntFairPlayBridge.restoreInventory(p)) {
                    throw new IllegalStateException("FairPlay 原背包尚未返还");
                }
                state.putBoolean("returned", true);
            }
            var hp = p.getAttribute(Attributes.MAX_HEALTH);
            if (hp != null) hp.setBaseValue(legacy ? 20 : state.getDouble("maxHealth"));
            if (!legacy) {
                p.removeAllEffects();
                for (var tag : state.getList("effects", Tag.TAG_COMPOUND)) {
                    var effect = MobEffectInstance.load((CompoundTag) tag);
                    if (effect != null) p.addEffect(effect);
                }
                p.setAbsorptionAmount(state.getFloat("absorption"));
                p.setHealth(state.getFloat("hp"));
                p.getFoodData().readAdditionalSaveData(state);
            }
            p.removeTag(HuntSession.MEMBER_TAG);
            p.removeTag(HuntSession.DOWN_TAG);
            data.remove(HuntSession.ENTRY_INV_KEY);
            return true;
        } catch (RuntimeException | LinkageError e) {
            Cs2CoopModels.LOGGER.error("[cs2hunt] Kept pending return for {}", p.getUUID(), e);
            p.sendSystemMessage(Component.literal("§c[猎场] 返还未完成，原记录已保留。重新登录或 /cs2hunt leave 重试。"));
            return false;
        }
    }
}
