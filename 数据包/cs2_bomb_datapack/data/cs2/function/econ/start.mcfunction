# 比赛开始：每人 800，连败奖励从 1900 起
function cs2:econ/reset
scoreboard players operation @a[scores={cs2_inmatch=1}] cs2_money = start_money cs2_cfg
