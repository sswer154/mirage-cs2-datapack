# 野战手术包  $300
execute unless score #state cs2_state matches 2 run return 0
execute unless score @s cs2_team matches 1..2 run return 0
function cs2:shop/count_util
execute if score grenade_limit cs2_cfg matches 1 if score @s cs2_util_surgery matches 1.. run tellraw @s "本回合已携带或购买过野战手术包，无法再次购买。"
execute if score grenade_limit cs2_cfg matches 1 if score @s cs2_util_surgery matches 1.. run return 0
execute if score grenade_limit cs2_cfg matches 1 if score #util_surgery cs2_counts matches 1.. run tellraw @s "你身上已经有野战手术包了。"
execute if score grenade_limit cs2_cfg matches 1 if score #util_surgery cs2_counts matches 1.. run return 0
scoreboard players operation #util_used cs2_counts = @s cs2_carry_start
scoreboard players operation #util_used cs2_counts += @s cs2_item_count
execute if score grenade_limit cs2_cfg matches 1 if score #util_used cs2_counts matches 5.. run tellraw @s "本回合道具已达上限（带入 + 已购共 5 份）。"
execute if score grenade_limit cs2_cfg matches 1 if score #util_used cs2_counts matches 5.. run return 0
execute if score grenade_limit cs2_cfg matches 1 if score #util_total cs2_counts matches 5.. run tellraw @s "身上道具已达 5 份上限。"
execute if score grenade_limit cs2_cfg matches 1 if score #util_total cs2_counts matches 5.. run return 0
execute if score @s cs2_money matches ..299 run tellraw @s "资金不足：野战手术包需要 $300。"
execute if score @s cs2_money matches ..299 run return 0
scoreboard players remove @s cs2_money 300
function cs2:util/give_surgery_kit
tellraw @s [{"text":"已购买 ","color":"green"},{"text":"野战手术包","color":"yellow"},{"text":"  -$300  余额 $","color":"gray"},{"score":{"name":"@s","objective":"cs2_money"},"color":"gold"}]
scoreboard players set @s cs2_util_surgery 1
scoreboard players add @s cs2_item_count 1
