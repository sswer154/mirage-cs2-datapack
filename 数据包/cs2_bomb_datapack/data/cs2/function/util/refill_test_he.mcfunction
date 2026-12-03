# 自由测试和训练可补充。正式参赛者沿用普通手雷的消耗行为。
execute if score @s cs2_inmatch matches 1 unless score #solo cs2_counts matches 1..2 run return 0
item modify entity @s weapon.mainhand {function:"minecraft:set_count",count:2}
