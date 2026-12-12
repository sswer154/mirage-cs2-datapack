execute unless score #state cs2_state matches 9 run return 0
execute unless score @s cs2_pve matches 1 run return 0
return run cs2shop buy_gun secondary 400 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:7,GunFireMode:"SEMI",GunId:"tacz:m1911",HasBulletInBarrel:1b}]
