execute unless score #state cs2_state matches 2 run return 0
execute unless score @s cs2_team matches 1..2 run return 0
execute unless score @s cs2_inmatch matches 1 run return 0
execute if items entity @s inventory.* minecraft:blaze_rod[minecraft:custom_data~{cs2_taser:1b}] run return 0
execute if items entity @s hotbar.* minecraft:blaze_rod[minecraft:custom_data~{cs2_taser:1b}] run return 0
execute if items entity @s weapon.offhand minecraft:blaze_rod[minecraft:custom_data~{cs2_taser:1b}] run return 0
execute unless score @s cs2_money matches 200.. run return 0
scoreboard players remove @s cs2_money 200
give @s minecraft:blaze_rod[minecraft:custom_data={cs2_taser:1b,cs2_drop_clean:1b},minecraft:item_name='{"text":"电击枪","color":"aqua"}',minecraft:lore=['{"text":"主手右键 · 射程 4 格","color":"gray"}','{"text":"30 点无视护甲伤害 · 30 秒充能","color":"gray"}'],minecraft:max_stack_size=1] 1
tellraw @s {"text":"已购买电击枪 · $200","color":"green"}
