function cs2:player/sync_scale
gamemode adventure @s
clear @s
effect clear @s
function cs2:util/speed
function cs2:util/jump_unlock
scoreboard players set @s cs2_alive 0
scoreboard players set @s cs2_was_alive 0
scoreboard players set @s cs2_needs_default 1
cs2fairplay lobby
