execute unless score #state cs2_state matches 8 run return 0
execute unless score @s cs2_dm_shop matches 1 run return 0
execute unless score #state cs2_dm_armor matches 0 unless score #state cs2_dm_armor matches 2 run return 0
item replace entity @s armor.legs with minecraft:air
item replace entity @s armor.feet with minecraft:air
return run function cs2:test_items/armor_half
