# 错过回合初始化但在进行/雷包阶段重连，或本回合已阵亡：同步回合标记但保持阵亡观战，不复活。
execute if score #epoch cs2_health_round matches 1.. run scoreboard players operation @s cs2_health_round = #epoch cs2_health_round
scoreboard players set @s cs2_alive 0
scoreboard players set @s cs2_carrier 0
scoreboard players set @s cs2_defuse 0
scoreboard players set @s cs2_planter 0
clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
function cs2:stats/reset_round_highlights
function cs2:shop/reset_round_purchases
cs2econ claim
