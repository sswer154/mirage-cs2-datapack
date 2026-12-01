# 携带 C4 的玩家切换阵营时（仍在原队时调用）：
# 1) 已安包（#bomb=3）：只清自身 C4 与 cs2_carrier，不重发。
# 2) 进行中且仍有其他存活 T：清自身 C4 与 cs2_carrier，重置 #bomb=0 并随机发给存活 T。
# 3) 无其他存活 T：按 carrier_lost 掉落 C4，并清理自身标记。
execute if score #bomb cs2_bomb_state matches 3 run clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
execute if score #bomb cs2_bomb_state matches 3 run return run scoreboard players set @s cs2_carrier 0

tag @s add cs2_bomb_switching
execute if score #state cs2_state matches 3 if entity @a[team=cs2_t,tag=!cs2_bomb_switching,scores={cs2_inmatch=1,cs2_alive=1}] run clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
execute if score #state cs2_state matches 3 if entity @a[team=cs2_t,tag=!cs2_bomb_switching,scores={cs2_inmatch=1,cs2_alive=1}] run scoreboard players set @s cs2_carrier 0
execute if score #state cs2_state matches 3 if entity @a[team=cs2_t,tag=!cs2_bomb_switching,scores={cs2_inmatch=1,cs2_alive=1}] run scoreboard players set #bomb cs2_bomb_state 0
execute if score #state cs2_state matches 3 if entity @a[team=cs2_t,tag=!cs2_bomb_switching,scores={cs2_inmatch=1,cs2_alive=1}] if score #bomb cs2_bomb_state matches 0 as @r[team=cs2_t,tag=!cs2_bomb_switching,scores={cs2_inmatch=1,cs2_alive=1}] run function cs2:loadout/bomb_item
tag @s remove cs2_bomb_switching
execute unless score @s cs2_carrier matches 1 run return 0

function cs2:bomb/carrier_lost
clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
scoreboard players set @s cs2_carrier 0
