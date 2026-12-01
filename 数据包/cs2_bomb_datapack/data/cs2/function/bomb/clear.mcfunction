# 清理已结束的 C4 或下一回合前的残留。
kill @e[type=marker,tag=cs2_bomb]
kill @e[type=item_display,tag=cs2_c4_display]
kill @e[type=armor_stand,tag=cs2_c4_hit]
execute as @e[type=item] if data entity @s Item.components."minecraft:custom_data".cs2_bomb run kill @s
bossbar set cs2:bomb visible false
scoreboard players set #bomb cs2_bomb_state 0
scoreboard players set #bomb_timer cs2_bomb_timer 0
scoreboard players set #boom_armed cs2_counts 0
scoreboard players set #blink cs2_blink 0
scoreboard players set #blink_on cs2_blink 0
