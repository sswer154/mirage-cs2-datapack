scoreboard players set @s rp_d 0
scoreboard players set @s rp_sq 481
scoreboard players operation @s rp_sq -= @s rp_x
scoreboard players operation @s rp_sq *= @s rp_sq
scoreboard players operation @s rp_d += @s rp_sq
scoreboard players set @s rp_sq 214
scoreboard players operation @s rp_sq -= @s rp_y
scoreboard players operation @s rp_sq *= @s rp_sq
scoreboard players operation @s rp_d += @s rp_sq
scoreboard players set @s rp_sq 191
scoreboard players operation @s rp_sq -= @s rp_z
scoreboard players operation @s rp_sq *= @s rp_sq
scoreboard players operation @s rp_d += @s rp_sq
execute if score @s rp_d < @s rp_best run scoreboard players set @s rp_home 112
scoreboard players operation @s rp_best < @s rp_d
