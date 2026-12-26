# 玩家可把无限弹药盒放在副手、快捷栏或背包，补发时保留玩家选择的位置。
execute if items entity @s weapon.offhand tacz:ammo_box[minecraft:custom_data~{AllTypeCreative:1b}] run return 0
execute if items entity @s hotbar.* tacz:ammo_box[minecraft:custom_data~{AllTypeCreative:1b}] run return 0
execute if items entity @s player.cursor tacz:ammo_box[minecraft:custom_data~{AllTypeCreative:1b}] run return 0
execute if items entity @s player.crafting.* tacz:ammo_box[minecraft:custom_data~{AllTypeCreative:1b}] run return 0
execute if items entity @s inventory.* tacz:ammo_box[minecraft:custom_data~{AllTypeCreative:1b}] run return 0
execute unless items entity @s weapon.offhand * run return run function cs2:shop/ammo_box_reset
cs2shop place reserve tacz:ammo_box[minecraft:custom_data={AllTypeCreative:1b,cs2_drop_clean:1b}]
