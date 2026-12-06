# 发放入口前清理同款，避免重复执行时堆出多个入口。
clear @s minecraft:emerald[minecraft:custom_data~{cs2_shop_id:"cs2:deathmatch/main"}]
item replace entity @s hotbar.0 with minecraft:emerald[minecraft:custom_data={cs2_shop_item:1b,cs2_shop_id:"cs2:deathmatch/main"},minecraft:item_name='{"text":"死斗商店","color":"green"}',minecraft:lore=['{"text":"右键免费选购，移动后关闭","color":"gray"}'],minecraft:max_stack_size=1] 1
function cs2:shop/ammo_box_reset
clear @s tacz:modern_kinetic_gun[minecraft:custom_data~{GunId:"claymore:zerotime",cs2_drop_clean:1b}]
item replace entity @s hotbar.1 with tacz:modern_kinetic_gun[minecraft:custom_data={AttachmentEXTENDED_MAG:{components:{"minecraft:custom_data":{AttachmentId:"claymore:soulgem"}},count:1,id:"tacz:attachment"},AttachmentMUZZLE:{components:{"minecraft:custom_data":{AttachmentId:"claymore:heavyblade"}},count:1,id:"tacz:attachment"},GunCurrentAmmoCount:100,GunFireMode:"BURST",GunId:"claymore:zerotime",HasBulletInBarrel:1b,cs2_drop_clean:1b}]
