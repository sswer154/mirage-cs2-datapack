# 春田 1873  $2050
execute unless score #state cs2_state matches 2 unless score #state cs2_state matches 8..9 run return 0
execute if score #state cs2_state matches 8 unless score @s cs2_dm matches 1 run return 0
execute if score #state cs2_state matches 8 unless score @s cs2_dm_shop matches 1 run return 0
execute if score #state cs2_state matches 8 unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches 3 run return 0
execute if score #state cs2_state matches 9 unless score @s cs2_pve matches 1 run return 0
execute if score #state cs2_state matches 2 unless score @s cs2_team matches 1..2 run return 0
execute store result score #shop_purchase cs2_counts run cs2shop buy_gun primary 2050 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,AttachmentSCOPE:{components:{"cmagic:item_volume":0.2f,"minecraft:custom_data":{AttachmentId:"tacz:scope_1873_6x"}},count:1,id:"tacz:attachment"},GunCurrentAmmoCount:1,GunFireMode:"SEMI",GunId:"tacz:springfield1873",HasBulletInBarrel:1b}]
execute unless score #shop_purchase cs2_counts matches 1 run return 0
execute if score #state cs2_state matches 8..9 run return 1
scoreboard players set @s cs2_wclass 7
scoreboard players set @s cs2_primary 1
tellraw @s [{"text":"已购买 ","color":"green"},{"text":"春田 1873","color":"yellow"},{"text":"  售价 $2050  余额 $","color":"gray"},{"score":{"name":"@s","objective":"cs2_money"},"color":"gold"}]
