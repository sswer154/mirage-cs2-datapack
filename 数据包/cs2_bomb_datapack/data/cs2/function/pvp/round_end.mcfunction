# 回合结束阶段：关闭队伍友伤，防止结算/展示期间继续造成伤害
execute if score end_friendly cs2_cfg matches 1 run team modify cs2_t friendlyFire true
execute unless score end_friendly cs2_cfg matches 1 run team modify cs2_t friendlyFire false
execute if score end_friendly cs2_cfg matches 1 run team modify cs2_ct friendlyFire true
execute unless score end_friendly cs2_cfg matches 1 run team modify cs2_ct friendlyFire false
