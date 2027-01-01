execute unless function cs2:player/mode_free run return fail
# 原版 trigger 也能走到这里。死斗的队伍与背包必须由死斗自己返还。
execute if entity @s[team=cs2dm_lobby_t] run return run function cs2:join/reject_dm
execute if entity @s[team=cs2dm_lobby_ct] run return run function cs2:join/reject_dm
execute unless function cs2:player/save_team run return fail
execute if function cs2:player/save_inventory run return 1
# 首次入队未通过背包预检，此时还在原队。转阵营或解说转参赛失败则保留旧记录。
execute unless score @s cs2_inmatch matches 1 unless score @s cs2_queued_team matches 1..2 unless entity @s[team=cs2_t] unless entity @s[team=cs2_ct] unless entity @s[team=cs2_cast] run cs2team restore
return fail
