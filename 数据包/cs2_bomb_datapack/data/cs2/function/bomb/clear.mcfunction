# 清理已结束的 C4 或下一回合前的残留。
execute if score #boom_armed cs2_counts matches 1.. run stopsound @a player cs2:c4.explosion
# 拆除成功的提示音由服务端在同一 tick 尾部消费。
execute unless score #c4_sfx cs2_sfx matches 2 run scoreboard players set #c4_sfx cs2_sfx 0
kill @e[type=marker,tag=cs2_bomb]
kill @e[type=item_display,tag=cs2_c4_display]
kill @e[type=armor_stand,tag=cs2_c4_hit]
execute as @e[type=item] if data entity @s Item.components."minecraft:custom_data".cs2_bomb run kill @s
clear @a[scores={cs2_inmatch=1}] minecraft:nautilus_shell[minecraft:custom_data~{cs2_bomb:1b}]
scoreboard players reset * cs2_carrier
scoreboard players reset * cs2_defuse
bossbar set cs2:bomb visible false
scoreboard players set #bomb cs2_bomb_state 0
scoreboard players set #bomb_timer cs2_bomb_timer 0
scoreboard players set #boom_armed cs2_counts 0
scoreboard players set #blink cs2_blink 0
scoreboard players set #blink_on cs2_blink 0
