package com.sandrone.cs2fairplay;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/** Challenge ownership includes the player's entry location, health and hunger. */
final class ChallengeInventory extends InventorySnapshot {
    private ChallengeInventory() {}

    static boolean complete(CompoundTag snapshot) {
        return InventorySnapshot.complete(snapshot)
                && snapshot.contains("health", Tag.TAG_FLOAT) && snapshot.getFloat("health") > 0
                && Float.isFinite(snapshot.getFloat("health")) && snapshot.contains("foodLevel", Tag.TAG_INT)
                && snapshot.contains("dimension", Tag.TAG_STRING) && snapshot.contains("x", Tag.TAG_DOUBLE)
                && snapshot.contains("y", Tag.TAG_DOUBLE) && snapshot.contains("z", Tag.TAG_DOUBLE);
    }

    static CompoundTag capture(ServerPlayer player) throws ReflectiveOperationException {
        var snapshot = Deathmatch.Spawn.capture(player);
        captureItems(player, snapshot);
        snapshot.putFloat("health", player.getHealth());
        player.getFoodData().addAdditionalSaveData(snapshot);
        return snapshot;
    }

    static Contents prepare(ServerPlayer player, CompoundTag snapshot, boolean legacy) throws ReflectiveOperationException {
        if (!legacy && !complete(snapshot)) throw new IllegalStateException("挑战快照字段不完整");
        return InventorySnapshot.prepare(player, snapshot, legacy);
    }

    static void restore(ServerPlayer player, CompoundTag previous) throws ReflectiveOperationException {
        boolean legacy = !previous.contains("Items") && !previous.contains("Unlocked");
        var snapshot = legacy ? MatchInventory.legacyChallengeInventory(player) : previous;
        var contents = prepare(player, snapshot, legacy);
        var point = Deathmatch.Spawn.read(player.server, previous);
        if (point == null) throw new IllegalStateException("原维度尚未加载");
        clear(player, contents.slots());
        setMode(player, GameType.byId(previous.getInt("mode")));
        player.resetFallDistance();
        point.teleport(player);
        write(player, contents, snapshot);
        player.setHealth(previous.getFloat("health"));
        if (legacy) {
            player.getFoodData().setFoodLevel(previous.getInt("food"));
            MatchInventory.finishLegacyChallenge(player);
        } else player.getFoodData().readAdditionalSaveData(previous);
    }
}
