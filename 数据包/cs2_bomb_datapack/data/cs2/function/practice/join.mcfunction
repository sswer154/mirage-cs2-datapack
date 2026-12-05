# 只初始化发出加入请求的玩家。
execute unless score #state cs2_state matches 1..6 run return fail
execute unless score #solo cs2_counts matches 1..2 run return fail
$execute if score @s cs2_inmatch matches 1 if score @s cs2_team matches $(side) run return run function cs2:practice/already_joined {label:"$(label)"}
$execute unless function cs2:join/do_$(suffix) run return fail
scoreboard players set @s cs2_queued_team 0
function cs2:player/round_reset
execute unless function cs2:player/teleport_round_spawn run cs2fairplay lobby
$function cs2:shop/default_$(suffix)
scoreboard players set @s cs2_needs_default 0
function cs2:util/give_test_shop
execute if score #state cs2_state matches 2 run function cs2:util/freeze_lock
execute if score #state cs2_state matches 3..4 run gamemode survival @s
function cs2:shop/snapshot_carry
cs2roundstate save
cs2inventory sync
return 1
