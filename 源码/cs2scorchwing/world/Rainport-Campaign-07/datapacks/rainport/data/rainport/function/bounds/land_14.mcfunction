execute if score @s rp_home matches 112 unless loaded 240 107 95 run return run tp @s 240.5 107 95.5
execute if score @s rp_home matches 112 if block 240 107 95 minecraft:air if block 240 108 95 minecraft:air unless block 240 106 95 minecraft:air run return run tp @s 240.5 107 95.5
execute if loaded 240 107 95 if block 240 107 95 minecraft:air if block 240 108 95 minecraft:air unless block 240 106 95 minecraft:air run return run tp @s 240.5 107 95.5
tp @s 34.5 65 283.5
