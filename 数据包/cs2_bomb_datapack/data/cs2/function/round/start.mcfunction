# 回合开始：冻结阶段
scoreboard players set #state cs2_state 2
function cs2:pvp/off
# 自然换局和投票重开都清除上一回合的 C4。
execute if score #boom_armed cs2_counts matches 1.. run stopsound @a player cs2:c4.explosion
function cs2:bomb/clear
scoreboard players set #c4_sfx cs2_sfx 0
scoreboard players set #site cs2_site 0
scoreboard players set #plant_disadvantage cs2_counts 0
tag @a remove cs2_last_defuser
function cs2:map/doors/reset
function cs2:panel/reset_votes

scoreboard players add #epoch cs2_health_round 1
execute unless score #round_restarting cs2_counts matches 1 run scoreboard players operation #checkpoint cs2_health_round = #epoch cs2_health_round
scoreboard players set #round_replayed cs2_counts 0
execute if score #round_restarting cs2_counts matches 1 run scoreboard players set #round_replayed cs2_counts 1
execute unless score #round_restarting cs2_counts matches 1 as @a[scores={cs2_queued_team=1..2}] run function cs2:join/apply_queue
function cs2:econ/round_start
function cs2:player/round_all
# 阵营和回合状态结算后，只发送一次出生点传送。
execute as @a[scores={cs2_inmatch=1}] run function cs2:player/teleport_round_spawn
function cs2:round/freeze
execute if score #round_replayed cs2_counts matches 1 as @a[scores={cs2_inmatch=1,cs2_team=1..2}] run function cs2:round/restore_checkpoint
execute as @a[scores={cs2_inmatch=1,cs2_team=1..2}] run cs2roundstate save
# 默认装备、商店与重开背包都结算后，再同步客户端显示。
execute as @a[scores={cs2_inmatch=1,cs2_team=1..2}] run cs2inventory sync
scoreboard players set #round_restarting cs2_counts 0
