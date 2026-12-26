package com.sandrone.cs2fairplay;

import net.minecraft.server.level.ServerPlayer;

final class ModeOwnership {
    private ModeOwnership() {}

    static boolean raid(ServerPlayer player) {
        var tags = player.getTags();
        return tags.contains("cs2_raid_member") || tags.contains("cs2_icebreaker");
    }

    static boolean rainport(ServerPlayer player) {
        return player.getTags().contains("cs2_rainport_member")
                || player.getPersistentData().contains("cs2scorchwing:entry_inventory");
    }

    static boolean hunt(ServerPlayer player) {
        return player.getTags().contains("cs2_hunt_member")
                || player.getPersistentData().contains("cs2hunt:entry_inventory");
    }
}
