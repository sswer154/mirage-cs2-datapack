scoreboard players reset @s cs2_join_ct
scoreboard players enable @s cs2_join_ct
execute if entity @s[tag=cs2_raid_member] run return run tellraw @s {"text":"请先退出破冰船小队。","color":"red"}
execute if entity @s[tag=cs2_icebreaker] run return run tellraw @s {"text":"请先退出破冰船小队。","color":"red"}
execute if score #state cs2_state matches 1..6 if score #solo cs2_counts matches 1..2 run return run function cs2:practice/join {side:2,suffix:"ct",label:"CT"}
execute unless function cs2:fairplay/join_ct run return fail
execute if score #state cs2_state matches 3..6 run return run function cs2:join/queue_request {side:2,label:"CT"}
execute if score #state cs2_state matches 2 if score #round_replayed cs2_counts matches 1 run return run function cs2:join/queue_request {side:2,label:"CT"}
execute if score #state cs2_state matches 2 if entity @s[team=cs2_ct,scores={cs2_inmatch=1}] run return run tellraw @s {"text":"你已经在 CT 队。","color":"gray"}
execute if score #state cs2_state matches 2 run return run function cs2:join/freeze_ct
execute if score #state cs2_state matches 0..1 run return run function cs2:join/do_ct
execute if score #state cs2_state matches 7 run function cs2:join/do_ct
