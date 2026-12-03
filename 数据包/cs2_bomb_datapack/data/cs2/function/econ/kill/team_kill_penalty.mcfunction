scoreboard players operation @s cs2_money -= tk_penalty cs2_cfg
tellraw @s [{"text":"击杀队友罚款 ","color":"red"},{"text":"-$","color":"gold"},{"score":{"name":"tk_penalty","objective":"cs2_cfg"},"color":"gold"}]
