# 回合开始未完成的参赛者只在准备阶段补做，不让本回合已阵亡者复活。
execute if score @s cs2_dead_round = #epoch cs2_health_round run return 0
execute unless score @s cs2_health_round = #epoch cs2_health_round run function cs2:player/rejoin_round_reset
execute unless score @s cs2_alive matches 1 run return 0
function cs2:player/rejoin_freeze
cs2inventory sync
