# 邵沙轻机枪  $5500（死斗平衡测试版）
execute unless score #state cs2_state matches 8 run return 0
execute unless score @s cs2_dm matches 1 run return 0
execute unless score @s cs2_dm_shop matches 1 run return 0
execute unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches 5 run return 0
execute store result score #shop_purchase cs2_counts run cs2shop buy_gun primary 5500 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,GunCurrentAmmoCount:20,GunFireMode:"AUTO",GunId:"bf1:chauchat",HasBulletInBarrel:0b}]
execute unless score #shop_purchase cs2_counts matches 1 run return 0
return 1
