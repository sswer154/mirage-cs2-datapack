execute unless score #state cs2_state matches 4..6 run return 0
execute unless score #bomb cs2_bomb_state matches 3 run return 0
execute if score #state cs2_state matches 4 run scoreboard players set #reason cs2_counts 3

execute at @e[type=marker,tag=cs2_bomb,limit=1] run particle minecraft:explosion_emitter ~ ~ ~ 1 1 1 0 1
execute at @e[type=marker,tag=cs2_bomb,limit=1] run particle minecraft:explosion ~ ~ ~ 3 3 3 0 10
execute at @e[type=marker,tag=cs2_bomb,limit=1] as @a[distance=..20,gamemode=!spectator,scores={cs2_inmatch=1}] run damage @s 1000 minecraft:explosion
execute at @e[type=marker,tag=cs2_bomb,limit=1] run kill @e[type=item,tag=cs2_util_projectile,distance=..20]
execute at @e[type=marker,tag=cs2_bomb,limit=1] as @e[type=item,distance=..20] run function cs2:bomb/cleanup_blast_drop

execute if score #state cs2_state matches 4 run function cs2:round/end_t
function cs2:bomb/clear
