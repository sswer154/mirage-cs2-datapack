# 训练可缺阵营。若该阵营有人参赛但全部阵亡，仍按正常方式结算。
$execute if score #solo cs2_counts matches 1..2 unless entity @a[team=$(side),scores={cs2_inmatch=1}] run return 0
$scoreboard players set #reason cs2_counts $(reason)
$return run function cs2:round/end_$(winner)
