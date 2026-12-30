package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.level.GameType;

/** Only restore state the raid owns. Never replace a player's complete NBT, capabilities or advancements. */
final class RaidWorldPlayer {
    private RaidWorldPlayer() {}

    private static boolean owned(String tag) {
        return tag.startsWith("cs2_zone.") || tag.equals("cs2_icebreaker") || tag.equals("cs2_terminal")
                || tag.equals("cs2_raid_down") || tag.equals("cs2_gasmask_active");
    }

    static boolean preflight(List<ServerPlayer> party) {
        for (var player : party) {
            try {
                capture(player);
            } catch (RuntimeException failure) {
                com.mojang.logging.LogUtils.getLogger().error("Cannot preserve raid inventory {}", player.getUUID(), failure);
                String reason = InventorySnapshot.safeMenu(player)
                        ? " 的背包暂时无法保存，请联系管理员检查日志。"
                        : " 先关闭工作台等外部容器，再重新准备。";
                var message = Component.literal("出击暂停 · " + player.getScoreboardName() + reason);
                party.forEach(member -> member.sendSystemMessage(message));
                return false;
            }
        }
        return true;
    }

    static CompoundTag capture(ServerPlayer player) {
        var data = new CompoundTag();
        data.putString("dimension", player.level().dimension().location().toString());
        data.putDouble("x", player.getX());
        data.putDouble("y", player.getY());
        data.putDouble("z", player.getZ());
        data.putFloat("yaw", player.getYRot());
        data.putFloat("pitch", player.getXRot());
        player.getAbilities().addSaveData(data);
        player.getFoodData().addAdditionalSaveData(data);
        data.putBoolean("invulnerable", player.isInvulnerable());
        data.putFloat("health", player.getHealth());
        data.putFloat("absorption", player.getAbsorptionAmount());
        data.putInt("fire", player.getRemainingFireTicks());
        data.putInt("frozen", player.getTicksFrozen());
        data.putInt("air", player.getAirSupply());
        try {
            InventorySnapshot.captureItems(player, data);
            InventorySnapshot.prepare(player, data, false);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("无法保存破冰船入场背包", failure);
        }
        var effects = new ListTag();
        for (var effect : player.getActiveEffects()) effects.add(effect.save());
        data.put("effects", effects);
        var labels = new ListTag();
        for (var label : player.getTags()) if (owned(label)) labels.add(StringTag.valueOf(label));
        data.put("labels", labels);
        return data;
    }

    static void clearForEntry(ServerPlayer player) {
        clearForEntry(player, RaidWorld.get(player.serverLevel()));
    }

    static void clearForEntry(ServerPlayer player, RaidWorld journal) {
        try {
            // Only a completed world checkpoint may authorize destructive inventory changes.
            var snapshot = journal.checkedEntry(player.getUUID());
            InventorySnapshot.clear(player, new ChallengeSlots(player, snapshot));
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("无法隔离破冰船入场背包", failure);
        }
    }

    // Pre-upgrade raids saved only ordinary slots and the unlocked count.
    static CompoundTag inventoryRecord(CompoundTag data) {
        if (!data.contains("inventory")) {
            if (!InventorySnapshot.complete(data)) throw new IllegalStateException("破冰船入场记录不完整");
            return data;
        }
        if (data.contains("Items") || data.contains("Unlocked") || data.contains("Carried") || data.contains("Craft")
                || !(data.get("inventory") instanceof ListTag items) || !InventorySnapshot.validSlots(items)
                || !data.contains("selected", Tag.TAG_INT) || !data.contains("unlocked", Tag.TAG_INT)
                || data.getInt("unlocked") < -1)
            throw new IllegalStateException("旧版破冰船入场记录无效");
        var snapshot = new CompoundTag();
        snapshot.put("Items", items.copy());
        snapshot.putInt("Selected", data.getInt("selected"));
        return snapshot;
    }

    static void restore(ServerPlayer player, CompoundTag data) {
        try {
            restoreChecked(player, data);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("无法返还破冰船入场背包", failure);
        }
    }

    private static void restoreChecked(ServerPlayer player, CompoundTag data) throws ReflectiveOperationException {
        var snapshot = inventoryRecord(data);
        boolean legacy = data.contains("inventory");
        var contents = InventorySnapshot.prepare(player, snapshot, legacy);
        if (legacy && data.getInt("unlocked") >= 0 && RaidKit.unlocked(player) < 0)
            throw new IllegalStateException("旧版破冰船背包需要 InventoryFree");
        if (!data.contains("mode", Tag.TAG_INT) || data.getInt("mode") < 0 || data.getInt("mode") > 3)
            throw new IllegalStateException("缺少破冰船入场游戏模式");
        var dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(data.getString("dimension")));
        var level = player.serverLevel().getServer().getLevel(dimension);
        if (level == null) throw new IllegalStateException("Missing lobby dimension " + dimension);
        InventorySnapshot.clear(player, contents.slots());
        player.setForcedPose(null);
        player.setCamera(player);
        player.stopRiding();
        InventorySnapshot.setMode(player, GameType.byId(data.getInt("mode")));
        player.getAbilities().loadSaveData(data);
        player.onUpdateAbilities();
        player.setInvulnerable(data.getBoolean("invulnerable"));
        player.setDeltaMovement(0, 0, 0);
        player.resetFallDistance();
        player.teleportTo(level, data.getDouble("x"), data.getDouble("y"), data.getDouble("z"),
                data.getFloat("yaw"), data.getFloat("pitch"));

        for (var label : List.copyOf(player.getTags())) if (owned(label)) player.removeTag(label);
        for (var tag : data.getList("labels", Tag.TAG_STRING)) player.addTag(tag.getAsString());

        if (legacy) RaidKit.restoreSlots(player, data.getInt("unlocked"));
        InventorySnapshot.write(player, contents, snapshot);
        player.removeAllEffects();
        var effects = data.getList("effects", Tag.TAG_COMPOUND);
        for (int i = 0; i < effects.size(); i++) {
            var effect = MobEffectInstance.load(effects.getCompound(i));
            if (effect != null) player.addEffect(effect);
        }
        player.getFoodData().readAdditionalSaveData(data);
        player.setHealth(data.getFloat("health"));
        player.setAbsorptionAmount(data.getFloat("absorption"));
        player.setRemainingFireTicks(data.getInt("fire"));
        player.setTicksFrozen(data.getInt("frozen"));
        player.setAirSupply(data.getInt("air"));
    }
}
