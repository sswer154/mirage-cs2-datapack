scoreboard players reset @s cs2_leave
scoreboard players enable @s cs2_leave
execute unless function cs2:player/mode_free run return 0
cs2lobby clear_seat
execute if entity @s[team=cs2dm_lobby_t] run return run cs2dm leave
execute if entity @s[team=cs2dm_lobby_ct] run return run cs2dm leave
execute if score @s cs2_dm matches 1 run return run cs2dm leave
execute if score @s cs2_pve matches 1 run return run cs2challenge leave
execute unless entity @s[team=cs2_cast] unless score @s cs2_team matches 1..3 unless score @s cs2_inmatch matches 1 unless function cs2:player/has_saved_inventory run return 0
# 解说可能没有参赛背包。解除附身后，使用比赛结算所用的当前地图大厅。
execute if entity @s[team=cs2_cast] run cs2fairplay detach_cast
execute if entity @s[team=cs2_cast] run cs2fairplay lobby
execute if score @s cs2_inmatch matches 1 run cs2history leave
execute if score @s cs2_carrier matches 1 run function cs2:bomb/carrier_lost
clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
cs2roundstate discard
function cs2:music/stop
execute if score @s cs2_team matches 1..2 run cs2fairplay lobby
function cs2:join/to_lobby
tellraw @s {"text":"已离开队伍。","color":"gray"}
