execute unless score #state cs2_state matches 4 run return 0
execute unless score #bomb cs2_bomb_state matches 3 run return 0
execute unless score #bomb_timer cs2_bomb_timer matches 0 run return 0
execute unless score #boom_armed cs2_counts matches 1 run return 0
scoreboard players set #boom_armed cs2_counts 0
scoreboard players set #reason cs2_counts 3

execute as @e[type=marker,tag=cs2_bomb,limit=1] at @s run cs2wave detonate
execute at @e[type=marker,tag=cs2_bomb,limit=1] run kill @e[type=item,tag=cs2_util_projectile,distance=..20]
execute at @e[type=marker,tag=cs2_bomb,limit=1] as @e[type=item,distance=..20] run function cs2:bomb/cleanup_blast_drop

function cs2:round/end_t
