function cs2:join/clear_queue
scoreboard players set @s cs2_queued_team 0
$tellraw @s {"text":"你已经在 $(label) 队。","color":"gray"}
return 1
