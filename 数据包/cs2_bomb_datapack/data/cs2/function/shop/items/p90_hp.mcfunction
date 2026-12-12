execute unless score #state cs2_state matches 9 run return 0
execute unless score @s cs2_pve matches 1 run return 0
return run cs2shop buy_gun primary 1300 tacz:modern_kinetic_gun[minecraft:custom_data={cs2_primary_gun:1b,AttachmentLASER:{components:{"minecraft:custom_data":{AttachmentId:"huanmeng:ss197sr_57_laser"}},count:1,id:"tacz:attachment"},GunCurrentAmmoCount:50,GunFireMode:"AUTO",GunId:"tacz:p90",HasBulletInBarrel:1b}]
