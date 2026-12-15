package com.sandrone.cs2fairplay;

import net.minecraft.server.level.ServerPlayer;

final class ModeOwnership {
    private ModeOwnership() {}

    static boolean raid(ServerPlayer player) {
        var tags = player.getTags();
        return tags.contains("cs2_raid_member") || tags.contains("cs2_icebreaker");
    }
}
