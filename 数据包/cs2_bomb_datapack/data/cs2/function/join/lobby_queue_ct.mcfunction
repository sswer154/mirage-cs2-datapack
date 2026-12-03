execute unless score #state cs2_state matches 1..6 run return fail
execute unless function cs2:fairplay/join_ct run return fail
return run function cs2:join/queue_request {side:2,label:"CT"}
