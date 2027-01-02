scoreboard players set #state cs2_state 5
# 回滚：死亡不掉落模式
gamerule keepInventory true
# 回合结束展示期间关闭 PvP，下一回合 live 再恢复
function cs2:pvp/round_end
scoreboard players operation #timer cs2_timer = round_end cs2_cfg
scoreboard players operation #timer cs2_timer *= #20 cs2_const
bossbar set cs2:round visible false
execute unless score #bomb cs2_bomb_state matches 3 run bossbar set cs2:bomb visible false

# 经济结算必须早于 #bomb 清零，结算里要用 #bomb=3 判断“安包后输”
function cs2:econ/round_end
function cs2:stats/round_highlights
cs2history round_end
cs2stats round_end
# 统计和经济读取安包状态之后才清除已安放的 C4，保留结算期补安包。
execute if score #bomb cs2_bomb_state matches 3 run function cs2:bomb/clear

# 只切换存活玩家；阵亡玩家保持观战，直到下一回合初始化。
gamemode adventure @a[scores={cs2_inmatch=1,cs2_team=1..2,cs2_alive=1}]
effect clear @a[scores={cs2_inmatch=1,cs2_team=1}] minecraft:slowness
effect clear @a[scores={cs2_inmatch=1,cs2_team=1}] minecraft:resistance
effect clear @a[scores={cs2_inmatch=1,cs2_team=2}] minecraft:slowness
effect clear @a[scores={cs2_inmatch=1,cs2_team=2}] minecraft:resistance

title @a[scores={cs2_inmatch=1}] times 10 60 10
execute if score #winner cs2_counts matches 1 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"T 获胜","color":"red","bold":true}
execute if score #winner cs2_counts matches 2 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"CT 获胜","color":"blue","bold":true}
execute if score #winner cs2_counts matches 0 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] title {"text":"回合结束","color":"gray","bold":true}

execute if score #reason cs2_counts matches 1 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"T 被全部消灭","color":"gray"}
execute if score #reason cs2_counts matches 2 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"CT 被全部消灭","color":"gray"}
execute if score #reason cs2_counts matches 3 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"炸弹爆炸","color":"red"}
execute if score #reason cs2_counts matches 4 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"炸弹被拆除","color":"aqua"}
execute if score #reason cs2_counts matches 5 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"时间耗尽","color":"gray"}
execute if score #reason cs2_counts matches 6 run title @a[scores={cs2_inmatch=1,cs2_hud=1}] subtitle {"text":"炸弹安放后 CT 被全部消灭","color":"gray"}

tellraw @a[scores={cs2_inmatch=1}] [{"text":"回合结束  比分  T ","color":"gold"},{"score":{"name":"#t","objective":"cs2_score_t"}},{"text":" : ","color":"white"},{"score":{"name":"#ct","objective":"cs2_score_ct"}},{"text":" CT","color":"gold"}]
execute if score #winner cs2_counts matches 1 as @a[predicate=cs2:match_audio] at @s run playsound cs2:round.t_win player @s
execute if score #winner cs2_counts matches 1 as @a[team=cs2_cast,tag=!cs2_pve_casting] unless predicate cs2:match_audio at @s run playsound cs2:round.t_win player @s
# 拆弹成功先播拆弹提示；展现阶段至少保留到 40 tick 后的胜利语音播出。
execute if score #winner cs2_counts matches 2 if score #reason cs2_counts matches 4 if score #timer cs2_timer matches ..40 run scoreboard players set #timer cs2_timer 41
execute if score #winner cs2_counts matches 2 if score #reason cs2_counts matches 4 run schedule function cs2:round/play_ct_win 40t replace
execute if score #winner cs2_counts matches 2 unless score #reason cs2_counts matches 4 run function cs2:round/play_ct_win
execute if score #winner cs2_counts matches 0 as @a[predicate=cs2:match_audio] at @s run playsound minecraft:ui.toast.challenge_complete master @s

# 每回合结束音乐盒接口
function cs2:music/play
