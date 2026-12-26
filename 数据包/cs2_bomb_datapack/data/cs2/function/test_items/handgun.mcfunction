# 购买前先核对副武器分数：枪已经丢了就不该拦购买
function cs2:shop/reconcile_secondary
# 手枪  $100
execute store result score #shop_delivery cs2_counts run cs2shop place practice_secondary tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:10,GunFireMode:"SEMI",GunId:"bf1:handgun",HasBulletInBarrel:1b}]
execute unless score #shop_delivery cs2_counts matches 1 run return 0
scoreboard players set @s cs2_wclass 1
scoreboard players set @s cs2_secondary 1
