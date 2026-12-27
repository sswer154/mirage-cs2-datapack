execute if score #state cs2_state matches 9 run return run cs2challenge stop
execute if score #state cs2_state matches 8 run return run cs2dm stop
execute if score #solo cs2_counts matches 1..2 run return run function cs2:match/stop
# 比赛结束：按比分决定胜者（含平局），参赛者离队但不强制清包/传送
function cs2:practice/cleanup
cs2audit_lifecycle finish
cs2cover finish
scoreboard players set #state cs2_state 7
function cs2:panel/reset
gamerule keepInventory true
function cs2:pvp/on
bossbar set cs2:round visible false
execute if score #boom_armed cs2_counts matches 1.. run stopsound @a player cs2:c4.explosion
function cs2:bomb/clear
scoreboard players set #c4_sfx cs2_sfx 0
kill @e[type=item,tag=cs2_util_projectile]
kill @e[type=item,tag=cs2_match_loot]
kill @e[type=marker,tag=cs2_smoke]
kill @e[type=marker,tag=cs2_fire]

# 结束比赛：不再清空背包/效果，也不再自动传送；只解除队伍
execute as @a[scores={cs2_inmatch=1}] run function cs2:util/clear_match_state

execute if score #t cs2_score_t > #ct cs2_score_ct run scoreboard players set #winner cs2_counts 1
execute if score #ct cs2_score_ct > #t cs2_score_t run scoreboard players set #winner cs2_counts 2
execute if score #t cs2_score_t = #ct cs2_score_ct run scoreboard players set #winner cs2_counts 0

execute if score #winner cs2_counts matches 1 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"T 获胜","color":"red","bold":true}
execute if score #winner cs2_counts matches 2 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"CT 获胜","color":"blue","bold":true}
execute if score #winner cs2_counts matches 0 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"平局","color":"gray","bold":true}
title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"比赛结束","color":"gray"}
tellraw @a[scores={cs2_inmatch=1}] [{"text":"比赛结束  最终比分  T ","color":"gold"},{"score":{"name":"#t","objective":"cs2_score_t"}},{"text":" : ","color":"white"},{"score":{"name":"#ct","objective":"cs2_score_ct"}},{"text":" CT","color":"gold"}]
execute as @a[predicate=cs2:match_audio] at @s run playsound minecraft:ui.toast.challenge_complete master @s

# 结束前再发一次本场 K/D 与击杀王
function cs2:stats/match_end

# 解说和参赛者回大厅，解说保留原身份与背包
cs2fairplay return_cast
execute as @a[scores={cs2_inmatch=1}] run cs2fairplay lobby
# 在大厅位置播放结算音乐，再清除参赛身份。
function cs2:music/play
execute as @a[scores={cs2_inmatch=1}] run function cs2:join/to_lobby
function cs2:join/end_queue
# 计分板仍保存离线参赛者的分数，比赛结束后也要撤销。
scoreboard players set * cs2_inmatch 0

kill @e[type=item,tag=cs2_defuse_kit_drop]
