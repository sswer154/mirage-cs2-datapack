# 回合开始时记录玩家身上已有的道具总数与各类数量，购买上限按“带入 + 本回合已买”计算
function cs2:shop/count_util
scoreboard players operation @s cs2_carry_start = #util_total cs2_counts
scoreboard players operation @s cs2_util_smoke = #util_smoke cs2_counts
scoreboard players operation @s cs2_util_he = #util_he cs2_counts
scoreboard players operation @s cs2_util_flash = #util_flash cs2_counts
scoreboard players operation @s cs2_util_fire = #util_fire cs2_counts
scoreboard players operation @s cs2_util_he_fast = #util_he_fast cs2_counts
scoreboard players operation @s cs2_util_impact = #util_impact cs2_counts
scoreboard players operation @s cs2_util_surgery = #util_surgery cs2_counts
scoreboard players operation @s cs2_util_golden = #util_golden cs2_counts
