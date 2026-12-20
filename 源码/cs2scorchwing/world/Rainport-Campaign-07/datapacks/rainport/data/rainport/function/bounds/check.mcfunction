scoreboard players set @s rp_in 0
execute if predicate rainport:bounds/zone_1 run scoreboard players set @s rp_in 1
execute if predicate rainport:bounds/zone_2 run scoreboard players set @s rp_in 2
execute if predicate rainport:bounds/zone_3 run scoreboard players set @s rp_in 3
execute if predicate rainport:bounds/zone_4 run scoreboard players set @s rp_in 4
execute if predicate rainport:bounds/zone_5 run scoreboard players set @s rp_in 5
execute if predicate rainport:bounds/zone_6 run scoreboard players set @s rp_in 6
execute if predicate rainport:bounds/zone_7 run scoreboard players set @s rp_in 7
execute if predicate rainport:bounds/zone_8 run scoreboard players set @s rp_in 8
execute if predicate rainport:bounds/zone_9 run scoreboard players set @s rp_in 9
execute if predicate rainport:bounds/zone_10 run scoreboard players set @s rp_in 10
execute if predicate rainport:bounds/zone_11 run scoreboard players set @s rp_in 11
execute if predicate rainport:bounds/zone_12 run scoreboard players set @s rp_in 12
execute if predicate rainport:bounds/zone_13 run scoreboard players set @s rp_in 13
execute if predicate rainport:bounds/zone_14 run scoreboard players set @s rp_in 14
execute if predicate rainport:bounds/zone_15 run scoreboard players set @s rp_in 15
execute if score @s rp_in matches 1.. run function rainport:bounds/inside
execute if score @s rp_in matches 0 run function rainport:bounds/outside
