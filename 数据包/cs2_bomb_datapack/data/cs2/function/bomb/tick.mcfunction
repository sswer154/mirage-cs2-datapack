execute if score #bomb_timer cs2_bomb_timer matches 1.. run scoreboard players remove #bomb_timer cs2_bomb_timer 1
execute if score #bomb_timer cs2_bomb_timer matches ..0 run function cs2:bomb/boom
execute if score #bomb cs2_bomb_state matches 3 if score #bomb_timer cs2_bomb_timer matches ..200 run function cs2:bomb/blink
execute if score #bomb cs2_bomb_state matches 3 run function cs2:bomb/bossbar
