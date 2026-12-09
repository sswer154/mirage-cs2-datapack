# 邵沙轻机枪  $5500
scoreboard players set @s cs2_wclass 6
tag @s add cs2_shop_buying
scoreboard players set @s cs2_primary 0
function cs2:shop/clear_primary
give @s tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,GunCurrentAmmoCount:20,GunFireMode:"AUTO",GunId:"bf1:chauchat",HasBulletInBarrel:0b}]
scoreboard players set @s cs2_primary 1
tag @s remove cs2_shop_buying
