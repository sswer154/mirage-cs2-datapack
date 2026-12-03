# 阵亡后旁观本队仍存活的队友；没有存活队友时回大厅
gamemode spectator @s
execute if score #state cs2_state matches 2 run function cs2:util/jump_unlock
execute if score #solo cs2_counts matches 0 run return run cs2fairplay watch

execute if score @s cs2_team matches 1 if entity @a[team=cs2_t,scores={cs2_alive=1}] run spectate @r[team=cs2_t,scores={cs2_alive=1}] @s
execute if score @s cs2_team matches 2 if entity @a[team=cs2_ct,scores={cs2_alive=1}] run spectate @r[team=cs2_ct,scores={cs2_alive=1}] @s

execute unless score #state cs2_state matches 2 if score @s cs2_team matches 1 unless entity @a[team=cs2_t,scores={cs2_alive=1}] run cs2fairplay lobby
execute unless score #state cs2_state matches 2 if score @s cs2_team matches 2 unless entity @a[team=cs2_ct,scores={cs2_alive=1}] run cs2fairplay lobby
