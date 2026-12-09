# 测试商店领取电击枪：不检查阵营、对局状态与金额
execute unless score #testshop cs2_testshop matches 1 run return 0
execute if items entity @s inventory.* *[minecraft:custom_data~{cs2_taser:1b}] run return 0
execute if items entity @s hotbar.* *[minecraft:custom_data~{cs2_taser:1b}] run return 0
execute if items entity @s weapon.offhand *[minecraft:custom_data~{cs2_taser:1b}] run return 0
give @s minecraft:iron_ingot[minecraft:custom_model_data=725001,minecraft:custom_data={cs2_taser:1b,cs2_drop_clean:1b},minecraft:item_name='{"text":"电击枪","color":"aqua"}',minecraft:lore=['{"text":"主手右键 · 射程 4 格","color":"gray"}','{"text":"30 点无视护甲伤害 · 30 秒充能","color":"gray"}'],minecraft:max_stack_size=1] 1
tellraw @s {"text":"已领取电击枪（测试）","color":"green"}
