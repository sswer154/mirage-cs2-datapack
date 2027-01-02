# 保留训练阶段的重置流程，不进行正式经济与胜负结算。
scoreboard players set #state cs2_state 5
function cs2:pvp/round_end
scoreboard players operation #timer cs2_timer = round_end cs2_cfg
scoreboard players operation #timer cs2_timer *= #20 cs2_const
bossbar set cs2:round visible false
execute if score #bomb cs2_bomb_state matches 3 run function cs2:bomb/clear
execute unless score #bomb cs2_bomb_state matches 3 run bossbar set cs2:bomb visible false
gamemode adventure @a[scores={cs2_inmatch=1,cs2_team=1..2,cs2_alive=1}]
