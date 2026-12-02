package com.sandrone.cs2fairplay;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.slf4j.Logger;

public final class MatchDataAccess {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final SimpleCommandExceptionType OTHER_PLAYER_DATA = new SimpleCommandExceptionType(
            Component.literal("正式比赛期间不能查询其他参赛者的实体数据。"));

    private MatchDataAccess() {}

    public static void checkEntityQuery(CommandSourceStack source, Entity entity) throws CommandSyntaxException {
        if (!(entity instanceof ServerPlayer target) || !MatchFairPlay.formal(source.getServer())
                || !MatchFairPlay.participant(target)) return;

        // execute as preserves the original source, including when a player runs a silent function.
        if (source.source instanceof ServerPlayer requester) {
            if (requester == target) return;
            LOGGER.info("Blocked in-match entity data query from {} for {}", requester.getScoreboardName(),
                    target.getScoreboardName());
        } else {
            // Silent game-loop functions maintain match state without an interactive requester.
            if (source.isSilent()) return;
            LOGGER.info("Blocked in-match entity data query from command source {} for {}",
                    source.source.getClass().getSimpleName(), target.getScoreboardName());
        }
        throw OTHER_PLAYER_DATA.create();
    }
}
