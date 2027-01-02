package com.sandrone.cs2fairplay;

import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

final class ModeOwnership {
    private ModeOwnership() {}

    // A staging seat or pending inventory return owns the player before any match score is set.
    static boolean occupied(ServerPlayer player) {
        return occupied(player.getTags(), player.getPersistentData());
    }

    static boolean occupied(Set<String> tags, CompoundTag data) {
        return raid(tags) || rainport(tags, data) || hunt(tags, data);
    }

    static boolean raid(ServerPlayer player) {
        return raid(player.getTags());
    }

    private static boolean raid(Set<String> tags) {
        return tags.contains("cs2_raid_member") || tags.contains("cs2_icebreaker")
                || tags.contains("cs2_terminal_member") || tags.contains("cs2_terminal");
    }

    static boolean rainport(ServerPlayer player) {
        return rainport(player.getTags(), player.getPersistentData());
    }

    private static boolean rainport(Set<String> tags, CompoundTag data) {
        return tags.contains("cs2_rainport_member") || data.contains("cs2scorchwing:entry_inventory");
    }

    static boolean hunt(ServerPlayer player) {
        return hunt(player.getTags(), player.getPersistentData());
    }

    private static boolean hunt(Set<String> tags, CompoundTag data) {
        return tags.contains("cs2_hunt_member") || data.contains("cs2hunt:entry_inventory");
    }
}
