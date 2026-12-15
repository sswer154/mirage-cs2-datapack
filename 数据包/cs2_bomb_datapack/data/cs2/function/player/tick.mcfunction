execute if score @s cs2_dm matches 1 run return 0
execute if score @s cs2_pve matches 1 run return 0
# 原版退队不更新 CS2 分数。先处理，再进入重连或回合初始化。
execute if score @s cs2_team matches 1..2 if entity @s[team=!cs2_t] if entity @s[team=!cs2_ct] if function cs2:player/has_saved_inventory run function cs2:join/leave
# 解说没有参赛背包。原版退队后也要释放席位并返还原队。
execute if score @s cs2_team matches 3 unless entity @s[team=cs2_cast] unless entity @s[team=cs2dm_lobby_t] unless entity @s[team=cs2dm_lobby_ct] if entity @s[tag=!cs2_raid_member,tag=!cs2_icebreaker] run function cs2:join/leave
function cs2:player/check_seen
function cs2:player/check_death
function cs2:player/sync_scale
