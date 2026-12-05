# 按本回合登记的阵营传送；每条开场或重连路径只调用一次。
execute if score @s cs2_team matches 1..2 run return run cs2spawn teleport
execute if score @s cs2_team matches 0 run cs2fairplay lobby
