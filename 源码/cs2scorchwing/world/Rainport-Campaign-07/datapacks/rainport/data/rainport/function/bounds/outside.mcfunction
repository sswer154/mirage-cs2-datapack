scoreboard players add @s rp_edge 1
execute unless score @s rp_last matches 1..15 run scoreboard players set @s rp_last 1
execute if score @s rp_edge matches 1 run function rainport:bounds/resolve
execute if predicate rainport:bounds/sea run scoreboard players set @s rp_edge 100
execute if score @s rp_last matches 14..15 if predicate rainport:bounds/drop run scoreboard players set @s rp_edge 100
execute if score @s rp_last matches 11..13 if predicate rainport:bounds/quay run scoreboard players set @s rp_edge 100
execute if score @s rp_edge matches 1 run title @s actionbar {"text": "正在离开作战区域，请返回警戒线内", "color": "yellow"}
execute if score @s rp_edge matches 34 run title @s actionbar {"text": "请返回警戒线内", "color": "yellow"}
execute if score @s rp_edge matches 60 run title @s actionbar {"text": "越过警戒线  ·  2 秒后返回", "color": "red"}
execute if score @s rp_edge matches 80 run title @s actionbar {"text": "越过警戒线  ·  1 秒后返回", "color": "red"}
execute if score @s rp_edge matches 100.. run function rainport:bounds/rescue
