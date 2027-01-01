execute unless function cs2:player/mode_free run return run tellraw @s {"text":"请先退出当前模式并完成背包返还。","color":"red"}
execute unless score #state cs2_state matches 1..6 run return fail
execute if score #state cs2_state matches 1..6 if score #solo cs2_counts matches 1..2 run return run function cs2:practice/join {side:2,suffix:"ct",label:"CT"}
execute unless function cs2:fairplay/join_ct run return fail
return run function cs2:join/queue_request {side:2,label:"CT"}
