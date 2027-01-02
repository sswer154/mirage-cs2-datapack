execute unless score #state cs2_state matches 4 run return 0
execute unless score #bomb cs2_bomb_state matches 3 run return 0
# 正数是已播放音效后的剩余延迟，锁定期间不能拆除或重复播放。
execute if score #bomb_timer cs2_bomb_timer matches 0 if score #boom_armed cs2_counts matches 1 run return run function cs2:bomb/explode
execute if score #bomb_timer cs2_bomb_timer matches 0 if score #boom_armed cs2_counts matches 2.. run return run scoreboard players remove #boom_armed cs2_counts 1
execute unless score #bomb_timer cs2_bomb_timer matches 1 run return 0
execute unless score #boom_armed cs2_counts matches -1 run return 0
scoreboard players set #bomb_timer cs2_bomb_timer 0
scoreboard players set #boom_armed cs2_counts 38
scoreboard players set #c4_sfx cs2_sfx 6
bossbar set cs2:bomb value 0
