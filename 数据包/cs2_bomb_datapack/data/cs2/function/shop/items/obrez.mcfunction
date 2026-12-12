# 截断莫辛纳甘  $800
execute unless score #state cs2_state matches 2 unless score #state cs2_state matches 8..9 run return 0
execute if score #state cs2_state matches 8 unless score @s cs2_dm matches 1 run return 0
execute if score #state cs2_state matches 8 unless score @s cs2_dm_shop matches 1 run return 0
execute if score #state cs2_state matches 8 unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches 6 run return 0
execute if score #state cs2_state matches 9 unless score @s cs2_pve matches 1 run return 0
execute if score #state cs2_state matches 2 unless score @s cs2_team matches 1..2 run return 0
execute if score #state cs2_state matches 9 run return run cs2shop buy_gun secondary 800 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:4,GunFireMode:"SEMI",GunId:"bf1:obrez",HasBulletInBarrel:0b}]
execute store result score #shop_purchase cs2_counts run cs2shop buy_gun secondary 800 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:4,GunFireMode:"SEMI",GunId:"bf1:obrez",HasBulletInBarrel:1b}]
execute unless score #shop_purchase cs2_counts matches 1 run return 0
execute if score #state cs2_state matches 8..9 run return 1
scoreboard players set @s cs2_wclass 1
scoreboard players set @s cs2_secondary 1
tellraw @s [{"text":"已购买 ","color":"green"},{"text":"截断莫辛纳甘","color":"yellow"},{"text":"  售价 $800  余额 $","color":"gray"},{"score":{"name":"@s","objective":"cs2_money"},"color":"gold"}]
