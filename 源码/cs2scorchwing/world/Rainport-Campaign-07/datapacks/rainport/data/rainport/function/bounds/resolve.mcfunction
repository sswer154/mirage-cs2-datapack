scoreboard players set @s rp_home 0
scoreboard players set @s rp_best 2147483647
execute store result score @s rp_x run data get entity @s Pos[0] 2
execute if score @s rp_x matches 12001.. run scoreboard players set @s rp_x 12000
execute if score @s rp_x matches ..-12001 run scoreboard players set @s rp_x -12000
execute store result score @s rp_y run data get entity @s Pos[1] 2
execute if score @s rp_y matches 12001.. run scoreboard players set @s rp_y 12000
execute if score @s rp_y matches ..-12001 run scoreboard players set @s rp_y -12000
execute store result score @s rp_z run data get entity @s Pos[2] 2
execute if score @s rp_z matches 12001.. run scoreboard players set @s rp_z 12000
execute if score @s rp_z matches ..-12001 run scoreboard players set @s rp_z -12000
execute if score @s rp_last matches 1 run function rainport:bounds/pick_1
execute if score @s rp_last matches 2 run function rainport:bounds/pick_2
execute if score @s rp_last matches 3 run function rainport:bounds/pick_3
execute if score @s rp_last matches 4 run function rainport:bounds/pick_4
execute if score @s rp_last matches 5 run function rainport:bounds/pick_5
execute if score @s rp_last matches 6 run function rainport:bounds/pick_6
execute if score @s rp_last matches 7 run function rainport:bounds/pick_7
execute if score @s rp_last matches 8 run function rainport:bounds/pick_8
execute if score @s rp_last matches 9 run function rainport:bounds/pick_9
execute if score @s rp_last matches 10 run function rainport:bounds/pick_10
execute if score @s rp_last matches 11 run function rainport:bounds/pick_11
execute if score @s rp_last matches 12 run function rainport:bounds/pick_12
execute if score @s rp_last matches 13 run function rainport:bounds/pick_13
execute if score @s rp_last matches 14 run function rainport:bounds/pick_14
execute if score @s rp_last matches 15 run function rainport:bounds/pick_15
