execute unless score #state cs2_state matches 3 run execute unless score #state cs2_state matches 4 run return 0
execute if score #solo cs2_counts matches 1..2 run return run function cs2:practice/end_round
scoreboard players add #ct cs2_score_ct 1
scoreboard players set #winner cs2_counts 2
function cs2:round/end
