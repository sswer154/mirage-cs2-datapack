# 初始副武器与弹药盒。后续主副武器由死斗商店替换。
give @s tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:17,GunFireMode:"SEMI",GunId:"tacz:glock_17",HasBulletInBarrel:1b}]
function cs2:shop/ensure_ammo_box

execute if score infinite_dm cs2_cfg matches 1 run function cs2:util/give_test_infinite_he
