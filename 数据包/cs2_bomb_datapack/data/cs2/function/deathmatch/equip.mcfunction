function cs2:deathmatch/shop_entry
function cs2:shop/ammo_box_reset
clear @s tacz:modern_kinetic_gun[minecraft:custom_data~{GunId:"claymore:zerotime",cs2_drop_clean:1b}]
item replace entity @s hotbar.1 with tacz:modern_kinetic_gun[minecraft:custom_data={AttachmentEXTENDED_MAG:{components:{"minecraft:custom_data":{AttachmentId:"claymore:soulgem"}},count:1,id:"tacz:attachment"},AttachmentMUZZLE:{components:{"minecraft:custom_data":{AttachmentId:"claymore:heavyblade"}},count:1,id:"tacz:attachment"},GunCurrentAmmoCount:100,GunFireMode:"BURST",GunId:"claymore:zerotime",HasBulletInBarrel:1b,cs2_drop_clean:1b}]
