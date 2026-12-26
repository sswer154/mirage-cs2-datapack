# 碰炸手雷  $500
execute unless score #state cs2_state matches 2 run return 0
execute unless score @s cs2_team matches 1..2 run return 0
function cs2:shop/count_util
execute if score grenade_limit cs2_cfg matches 1 if score @s cs2_util_impact matches 1.. run tellraw @s "本回合已携带或购买过碰炸手雷，无法再次购买。"
execute if score grenade_limit cs2_cfg matches 1 if score @s cs2_util_impact matches 1.. run return 0
execute if score grenade_limit cs2_cfg matches 1 if score #util_impact cs2_counts matches 1.. run tellraw @s "你身上已经有碰炸手雷了。"
execute if score grenade_limit cs2_cfg matches 1 if score #util_impact cs2_counts matches 1.. run return 0
scoreboard players operation #util_used cs2_counts = @s cs2_carry_start
scoreboard players operation #util_used cs2_counts += @s cs2_item_count
execute if score grenade_limit cs2_cfg matches 1 if score #util_used cs2_counts matches 5.. run tellraw @s "本回合道具已达上限（带入 + 已购共 5 份）。"
execute if score grenade_limit cs2_cfg matches 1 if score #util_used cs2_counts matches 5.. run return 0
execute if score grenade_limit cs2_cfg matches 1 if score #util_total cs2_counts matches 5.. run tellraw @s "身上道具已达 5 份上限。"
execute if score grenade_limit cs2_cfg matches 1 if score #util_total cs2_counts matches 5.. run return 0
execute if score @s cs2_money matches ..499 run tellraw @s "资金不足：碰炸手雷需要 $500。"
execute if score @s cs2_money matches ..499 run return 0
execute unless function cs2:util/give_he_impact_proto run return 0
scoreboard players remove @s cs2_money 500
tellraw @s [{"text":"已购买 ","color":"green"},{"text":"碰炸手雷","color":"yellow"},{"text":"  -$500  余额 $","color":"gray"},{"score":{"name":"@s","objective":"cs2_money"},"color":"gold"}]
scoreboard players set @s cs2_util_impact 1
scoreboard players add @s cs2_item_count 1
