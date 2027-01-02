execute unless score #state cs2_state matches 4 run return 0
execute unless score #bomb cs2_bomb_state matches 3 run return 0
# 计时归零后仅推进已经锁定的引爆，不再接受拆包。
execute if score #boom_armed cs2_counts matches 1.. run return run function cs2:bomb/boom
# 保留最后 1 tick 给服务端模组在 ServerTickEvent.Post 结算拆包。
# 老模组没有回调时，下一 tick 仍是 -1 就直接引爆，不能反复延长。
execute if score #bomb_timer cs2_bomb_timer matches 1 if score #boom_armed cs2_counts matches -1 run return run function cs2:bomb/boom
execute if score #bomb_timer cs2_bomb_timer matches 1 run scoreboard players set #boom_armed cs2_counts -1
execute if score #bomb_timer cs2_bomb_timer matches 2.. run scoreboard players remove #bomb_timer cs2_bomb_timer 1
execute if score #bomb_timer cs2_bomb_timer matches ..200 run function cs2:bomb/blink
function cs2:bomb/bossbar
