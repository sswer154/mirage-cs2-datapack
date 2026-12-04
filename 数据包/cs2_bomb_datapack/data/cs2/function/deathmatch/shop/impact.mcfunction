execute unless score #state cs2_state matches 8 run return 0
execute unless score @s cs2_dm matches 1 run return 0
execute unless score @s cs2_dm_shop matches 1 run return 0
function cs2:shop/count_util
execute if score #state cs2_dm_grenades matches 1 if score #util_impact cs2_counts matches 1.. run return 0
return run function cs2:util/give_he_impact_proto
