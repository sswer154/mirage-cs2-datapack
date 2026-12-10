# 3 号左轮手枪  $600（死斗平衡测试版）
execute unless score #state cs2_state matches 8 run return 0
execute unless score @s cs2_dm matches 1 run return 0
execute unless score @s cs2_dm_shop matches 1 run return 0
execute unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches 6 run return 0
execute store result score #shop_purchase cs2_counts run cs2shop buy_gun secondary 600 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:6,GunFireMode:"SEMI",GunId:"bf1:sw_model3",HasBulletInBarrel:1b}]
execute unless score #shop_purchase cs2_counts matches 1 run return 0
return 1
