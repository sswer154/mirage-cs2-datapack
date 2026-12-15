# ChallengeMode.enter 已清空背包。give 的拾取动画会触发 onToss，把物品再放回背包一次。
execute if items entity @s hotbar.0 * run return 0
execute if items entity @s hotbar.1 * run return 0
item replace entity @s hotbar.0 with tacz:modern_kinetic_gun[minecraft:custom_data={cs2_secondary_gun:1b,GunCurrentAmmoCount:17,GunFireMode:"SEMI",GunId:"tacz:glock_17",HasBulletInBarrel:1b}]
item replace entity @s hotbar.1 with tacz:ammo_box[minecraft:custom_data={AmmoId:"tacz:9mm",AmmoCount:51,Level:2}]
execute if items entity @s hotbar.8 * run return 0
item replace entity @s hotbar.8 with minecraft:diamond[minecraft:custom_data={cs2_shop_item:1b,cs2_shop_id:"challenge/main"},minecraft:item_name='{"text":"补给商店","color":"aqua","bold":true}',minecraft:lore=['{"text":"波间休整时右键打开补给商店","color":"gray","italic":false}'],minecraft:enchantment_glint_override=true,minecraft:max_stack_size=1]
