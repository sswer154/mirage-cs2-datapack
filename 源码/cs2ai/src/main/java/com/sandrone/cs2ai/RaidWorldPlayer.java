package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/** Only restore state the raid owns. Never replace a player's complete NBT, capabilities or advancements. */
final class RaidWorldPlayer {
    private RaidWorldPlayer() {}

    private static boolean owned(String tag) {
        return tag.startsWith("cs2_zone.") || tag.equals("cs2_icebreaker")
                || tag.equals("cs2_raid_down") || tag.equals("cs2_gasmask_active");
    }

    static CompoundTag capture(ServerPlayer player) {
        var data = new CompoundTag();
        data.putString("dimension", player.level().dimension().location().toString());
        data.putDouble("x", player.getX());
        data.putDouble("y", player.getY());
        data.putDouble("z", player.getZ());
        data.putFloat("yaw", player.getYRot());
        data.putFloat("pitch", player.getXRot());
        data.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        player.getAbilities().addSaveData(data);
        player.getFoodData().addAdditionalSaveData(data);
        data.putBoolean("invulnerable", player.isInvulnerable());
        data.putFloat("health", player.getHealth());
        data.putFloat("absorption", player.getAbsorptionAmount());
        data.putInt("fire", player.getRemainingFireTicks());
        data.putInt("frozen", player.getTicksFrozen());
        data.putInt("air", player.getAirSupply());
        data.putInt("unlocked", RaidKit.unlocked(player));
        var inventory = player.getInventory();
        data.put("inventory", inventory.save(new ListTag()));
        data.putInt("selected", inventory.selected);
        var effects = new ListTag();
        for (var effect : player.getActiveEffects()) effects.add(effect.save());
        data.put("effects", effects);
        var labels = new ListTag();
        for (var label : player.getTags()) if (owned(label)) labels.add(StringTag.valueOf(label));
        data.put("labels", labels);
        return data;
    }

    static void restore(ServerPlayer player, CompoundTag data) {
        player.setForcedPose(null);
        var dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(data.getString("dimension")));
        var level = player.serverLevel().getServer().getLevel(dimension);
        if (level == null) throw new IllegalStateException("Missing lobby dimension " + dimension);
        player.stopUsingItem();
        player.containerMenu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.clearCraftingContent();
        player.closeContainer();
        player.setCamera(player);
        player.stopRiding();
        player.setGameMode(GameType.byId(data.getInt("mode")));
        player.getAbilities().loadSaveData(data);
        player.onUpdateAbilities();
        player.setInvulnerable(data.getBoolean("invulnerable"));
        player.setDeltaMovement(0, 0, 0);
        player.resetFallDistance();
        player.teleportTo(level, data.getDouble("x"), data.getDouble("y"), data.getDouble("z"),
                data.getFloat("yaw"), data.getFloat("pitch"));

        for (var label : List.copyOf(player.getTags())) if (owned(label)) player.removeTag(label);
        for (var tag : data.getList("labels", Tag.TAG_STRING)) player.addTag(tag.getAsString());

        var inventory = player.getInventory();
        inventory.clearContent();
        RaidKit.restoreSlots(player, data.getInt("unlocked"));
        inventory.load(data.getList("inventory", Tag.TAG_COMPOUND));
        inventory.selected = data.getInt("selected");
        inventory.setChanged();
        player.inventoryMenu.sendAllDataToRemote();
        player.connection.send(new ClientboundSetCarriedItemPacket(inventory.selected));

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
