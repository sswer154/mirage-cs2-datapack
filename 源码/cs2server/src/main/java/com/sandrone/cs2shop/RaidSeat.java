package com.sandrone.cs2shop;

import net.minecraft.server.level.ServerPlayer;

final class RaidSeat {
    private RaidSeat() {}

    static boolean terminal(ServerPlayer player) {
        var tags = player.getTags();
        return tags.contains("cs2_terminal_member") || tags.contains("cs2_terminal");
    }

    static boolean active(ServerPlayer player) {
        var tags = player.getTags();
        return tags.contains("cs2_raid_member") || tags.contains("cs2_icebreaker") || terminal(player);
    }
}
