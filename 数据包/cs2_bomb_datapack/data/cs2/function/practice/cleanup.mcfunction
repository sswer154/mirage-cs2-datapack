# 训练模式：结束练习时清除训练靶并恢复准备倒计时状态
execute if score #solo cs2_counts matches 1..2 run cs2grenade clear_practice
function cs2:practice/disable_dummy_drops
kill @e[type=minecraft:zombie,tag=cs2_training_dummy]
scoreboard players set #train_hold cs2_counts 0
