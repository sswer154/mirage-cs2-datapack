scoreboard players reset @s cs2_join_cast
scoreboard players enable @s cs2_join_cast
execute if entity @s[tag=cs2_raid_member] run return run tellraw @s {"text":"请先退出破冰船小队。","color":"red"}
execute if entity @s[tag=cs2_icebreaker] run return run tellraw @s {"text":"请先退出破冰船小队。","color":"red"}
execute if score @s cs2_dm matches 1 run return run tellraw @s {"text":"请先退出死斗，再转为解说。","color":"red"}
execute if score @s cs2_pve matches 1 run return run tellraw @s {"text":"请先退出挑战，再转为解说。","color":"red"}
# 只有非参赛者才能转解说，避免从 T/CT 拉人影响回合人数/胜负
execute if score @s cs2_inmatch matches 1 run tellraw @s {"text":"你正在参加比赛，不能直接转为解说。请先结束/离开当前对局。","color":"red"}
execute if score @s cs2_inmatch matches 1 run return 0
execute if entity @s[team=cs2dm_lobby_t] run cs2dm leave
execute if entity @s[team=cs2dm_lobby_ct] run cs2dm leave
execute if entity @s[team=cs2dm_lobby_t] run return fail
execute if entity @s[team=cs2dm_lobby_ct] run return fail
execute unless function cs2:player/save_team run return fail
cs2lobby clear_seat
execute if entity @s[team=cs2_t] run team leave @s
execute if entity @s[team=cs2_ct] run team leave @s
execute unless entity @s[team=cs2_cast] run team join cs2_cast @s
scoreboard players set @s cs2_team 3
scoreboard players set @s cs2_alive 0
scoreboard players set @s cs2_carrier 0
scoreboard players set @s cs2_kit 0
scoreboard players set @s cs2_inmatch 0
scoreboard players reset @s cs2_ready_team
function cs2:join/clear_queue
scoreboard players set @s cs2_needs_default 0
scoreboard players set @s cs2_was_alive 0
function cs2:player/tag
clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
clear @s minecraft:shears[minecraft:custom_data={cs2_kit:1b}]
effect clear @s minecraft:speed
effect give @s minecraft:night_vision infinite 0 true
effect give @s minecraft:invisibility infinite 0 true
function cs2:util/freeze_unlock
gamemode spectator @s
cs2inventory restore
tellraw @s {"text":"已加入解说队伍：可查看击杀播报，不参与回合、不影响比分。","color":"aqua"}
tellraw @s {"text":"离开解说请使用 /trigger cs2_leave。","color":"gray"}
