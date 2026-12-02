package com.sandrone.cs2fairplay.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ClientPacketListener.class)
abstract class ClientTeamPacketMixin {
    @Redirect(method = "handleSetPlayerTeamPacket", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/scores/Scoreboard;removePlayerFromTeam(Ljava/lang/String;Lnet/minecraft/world/scores/PlayerTeam;)V"))
    private void cs2fairplay$ignoreStaleTeamRemoval(Scoreboard scoreboard, String playerName, PlayerTeam team) {
        String teamName = team.getName();
        if ((teamName.equals("cs2_t") || teamName.equals("cs2_ct") || teamName.equals("cs2_cast"))
                && scoreboard.getPlayersTeam(playerName) != team) {
            return;
        }
        scoreboard.removePlayerFromTeam(playerName, team);
    }
}
