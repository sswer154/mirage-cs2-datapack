# 满改 M16A4  $2800
execute unless score #state cs2_state matches 2 unless score #state cs2_state matches 8..9 run return 0
execute if score #state cs2_state matches 8 unless score @s cs2_dm matches 1 run return 0
execute if score #state cs2_state matches 8 unless score @s cs2_dm_shop matches 1 run return 0
execute if score #state cs2_state matches 8 unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches 1 run return 0
execute if score #state cs2_state matches 9 unless score @s cs2_pve matches 1 run return 0
execute if score #state cs2_state matches 2 unless score @s cs2_team matches 1..2 run return 0
execute if score #state cs2_state matches 2 unless score @s cs2_team matches 2 run tellraw @s "该武器为CT 专属，你无法购买。"
execute if score #state cs2_state matches 2 unless score @s cs2_team matches 2 run return 0
execute if score #state cs2_state matches 9 run return run cs2shop buy_gun primary 3200 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,AttachmentEXTENDED_MAG:{components:{"minecraft:custom_data":{AttachmentId:"huanmeng:m856a1_556_mag"}},count:1,id:"tacz:attachment"},AttachmentGRIP:{components:{"minecraft:custom_data":{AttachmentId:"tacz:grip_se_5"}},count:1,id:"tacz:attachment"},AttachmentMUZZLE:{components:{"minecraft:custom_data":{AttachmentId:"tacz:muzzle_silencer_ursus"}},count:1,id:"tacz:attachment"},AttachmentSCOPE:{components:{"minecraft:custom_data":{AttachmentId:"tacz:scope_hamr"}},count:1,id:"tacz:attachment"},AttachmentSTOCK:{components:{"minecraft:custom_data":{AttachmentId:"tacz:stock_carbon_bone_c5"}},count:1,id:"tacz:attachment"},GunCurrentAmmoCount:30,GunFireMode:"BURST",GunId:"tacz:m16a4",HasBulletInBarrel:1b}]
execute store result score #shop_purchase cs2_counts run cs2shop buy_gun primary 2800 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,AttachmentEXTENDED_MAG:{components:{"minecraft:custom_data":{AttachmentId:"huanmeng:m856a1_556_mag"}},count:1,id:"tacz:attachment"},AttachmentGRIP:{components:{"minecraft:custom_data":{AttachmentId:"tacz:grip_se_5"}},count:1,id:"tacz:attachment"},AttachmentMUZZLE:{components:{"minecraft:custom_data":{AttachmentId:"tacz:muzzle_silencer_ursus"}},count:1,id:"tacz:attachment"},AttachmentSCOPE:{components:{"minecraft:custom_data":{AttachmentId:"tacz:scope_hamr"}},count:1,id:"tacz:attachment"},AttachmentSTOCK:{components:{"minecraft:custom_data":{AttachmentId:"tacz:stock_carbon_bone_c5"}},count:1,id:"tacz:attachment"},GunCurrentAmmoCount:30,GunFireMode:"BURST",GunId:"tacz:m16a4",HasBulletInBarrel:1b}]
execute unless score #shop_purchase cs2_counts matches 1 run return 0
execute if score #state cs2_state matches 8..9 run return 1
scoreboard players set @s cs2_wclass 3
scoreboard players set @s cs2_primary 1
tellraw @s [{"text":"已购买 ","color":"green"},{"text":"满改 M16A4","color":"yellow"},{"text":"  售价 $2800  余额 $","color":"gray"},{"score":{"name":"@s","objective":"cs2_money"},"color":"gold"}]
