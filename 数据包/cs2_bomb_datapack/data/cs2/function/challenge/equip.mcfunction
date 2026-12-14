# ChallengeMode.enter 已清空背包。give 的拾取动画会触发 onToss，把物品再放回背包一次。
execute if items entity @s hotbar.0 * run return 0
execute if items entity @s hotbar.1 * run return 0
item replace entity @s hotbar.0 with tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:17,GunFireMode:"SEMI",GunId:"tacz:glock_17",HasBulletInBarrel:1b}]
item replace entity @s hotbar.1 with tacz:ammo_box[minecraft:custom_data={AmmoId:"tacz:9mm",AmmoCount:51,Level:2}]
