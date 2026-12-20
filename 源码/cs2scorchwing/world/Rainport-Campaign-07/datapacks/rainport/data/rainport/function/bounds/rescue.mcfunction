execute if score @s rp_last matches 1 run function rainport:bounds/land_1
execute if score @s rp_last matches 2 run function rainport:bounds/land_2
execute if score @s rp_last matches 3 run function rainport:bounds/land_3
execute if score @s rp_last matches 4 run function rainport:bounds/land_4
execute if score @s rp_last matches 5 run function rainport:bounds/land_5
execute if score @s rp_last matches 6 run function rainport:bounds/land_6
execute if score @s rp_last matches 7 run function rainport:bounds/land_7
execute if score @s rp_last matches 8 run function rainport:bounds/land_8
execute if score @s rp_last matches 9 run function rainport:bounds/land_9
execute if score @s rp_last matches 10 run function rainport:bounds/land_10
execute if score @s rp_last matches 11 run function rainport:bounds/land_11
execute if score @s rp_last matches 12 run function rainport:bounds/land_12
execute if score @s rp_last matches 13 run function rainport:bounds/land_13
execute if score @s rp_last matches 14 run function rainport:bounds/land_14
execute if score @s rp_last matches 15 run function rainport:bounds/land_15
title @s actionbar {"text": "已送回警戒线内", "color": "aqua"}
scoreboard players set @s rp_edge 0
