execute if score #state cs2_state matches 9 run return run cs2challenge stop
execute if score #state cs2_state matches 8 run return run cs2dm stop
# 停止比赛：仅让参赛者回大厅，不影响无关人员
gamerule keepInventory true
function cs2:practice/cleanup
cs2audit_lifecycle finish
cs2history abort
cs2stats abort
execute if score #boom_armed cs2_counts matches 1.. run stopsound @a player cs2:c4.explosion
function cs2:match/reset
function cs2:bomb/clear
scoreboard players set #c4_sfx cs2_sfx 0
kill @e[type=item,tag=cs2_util_projectile]
kill @e[type=marker,tag=cs2_smoke]
kill @e[type=marker,tag=cs2_fire]
function cs2:pvp/on

# 先向参赛者播报，再把他们转回大厅；无关人员保持原状态
title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"比赛已停止","color":"yellow"}
tellraw @a[scores={cs2_inmatch=1}] {"text":"比赛已停止，参赛者已离开队伍。","color":"yellow"}
playsound minecraft:block.note_block.bass master @a[scores={cs2_inmatch=1}]
execute as @a[scores={cs2_inmatch=1}] run function cs2:music/stop
execute as @a[scores={cs2_inmatch=1}] run cs2fairplay lobby
execute as @a[scores={cs2_inmatch=1}] run function cs2:join/to_lobby
cs2fairplay return_cast
function cs2:join/end_queue
# 计分板仍保存离线参赛者的分数，比赛结束后也要撤销。
scoreboard players set * cs2_inmatch 0

kill @e[type=item,tag=cs2_defuse_kit_drop]
