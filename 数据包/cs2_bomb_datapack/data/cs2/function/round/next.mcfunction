execute unless score #state cs2_state matches 5 run return 0

execute if score #solo cs2_counts matches 1..2 run return run function cs2:round/start

# 先判断是否达到目标分
execute if score #t cs2_score_t >= #target cs2_score_t run function cs2:match/end
execute if score #state cs2_state matches 7 run return 0
execute if score #ct cs2_score_ct >= #target cs2_score_t run function cs2:match/end
execute if score #state cs2_state matches 7 run return 0

# 常规赛半程换边
execute if score #round cs2_round = reg_half cs2_cfg if score #half cs2_bomb_state matches 0 run function cs2:round/halftime
execute if score #state cs2_state matches 6 run return 0

# 常规赛最后一回合：平局进入加时或直接平局
execute if score #round cs2_round = reg_rounds cs2_cfg if score #t cs2_score_t = #ct cs2_score_ct if score overtime cs2_cfg matches 0 run function cs2:match/end
execute if score #state cs2_state matches 7 run return 0
execute if score #round cs2_round = reg_rounds cs2_cfg if score #t cs2_score_t = #ct cs2_score_ct if score overtime cs2_cfg matches 1 run function cs2:round/overtime_start
execute if score #state cs2_state matches 6 run return 0

# 每组加时进行 3 回合后换边；打成 3:3 时开始下一组。
execute if score #ot cs2_bomb_state matches 1 run function cs2:round/overtime_next
execute if score #state cs2_state matches 6 run return 0

# 下一回合
scoreboard players add #round cs2_round 1
function cs2:round/start
