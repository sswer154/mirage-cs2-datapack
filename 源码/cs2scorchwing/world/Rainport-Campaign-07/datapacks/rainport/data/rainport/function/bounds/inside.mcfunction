execute if score @s rp_edge matches 1.. run title @s actionbar {"text": "已返回作战区域", "color": "aqua"}
scoreboard players set @s rp_edge 0
scoreboard players operation @s rp_last = @s rp_in
