# M2火焰喷射器  $4500（死斗平衡测试版）
execute unless score #state cs2_state matches 8 run return 0
execute unless score @s cs2_dm matches 1 run return 0
execute unless score @s cs2_dm_shop matches 1 run return 0
execute unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches 4 run return 0
execute store result score #shop_purchase cs2_counts run cs2shop buy_gun primary 4500 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,GunCurrentAmmoCount:240,GunFireMode:"AUTO",GunId:"bf1:m2_2",HasBulletInBarrel:1b,HeatAmount:0.0f}]
execute unless score #shop_purchase cs2_counts matches 1 run return 0
return 1
