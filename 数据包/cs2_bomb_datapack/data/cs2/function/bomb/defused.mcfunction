execute unless score #state cs2_state matches 4 run return 0
execute unless score #bomb cs2_bomb_state matches 3 run return 0
execute unless score #bomb_timer cs2_bomb_timer matches 1.. run return 0
execute if score #boom_armed cs2_counts matches 1.. run return 0
scoreboard players set #boom_armed cs2_counts 0
scoreboard players set #reason cs2_counts 4
scoreboard players set #winner cs2_counts 2
function cs2:util/feed_target
# 拆除成功提示音：只给参赛者与解说
scoreboard players set #c4_sfx cs2_sfx 2
tag @s add cs2_last_defuser
scoreboard players add @s cs2_defuses 1
execute if score #bomb_timer cs2_bomb_timer matches ..99 run scoreboard players add @s cs2_clutch_defuse 1
function cs2:round/end_ct
