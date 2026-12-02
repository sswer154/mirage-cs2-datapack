# 只替换指定地图的这个阵营点。编辑当前地图时立即启用新点。
$kill @e[type=marker,tag=cs2_map_$(map)_$(point)]
$execute at @s run summon marker ~ ~ ~ {Tags:["cs2_map_$(map)_$(point)","cs2_map_marker"]}
$execute at @s run tp @e[type=marker,tag=cs2_map_$(map)_$(point),limit=1] ~ ~ ~ ~ ~
execute at @s run cs2chunks retain ~ ~
$function cs2:setup/map/store {map:"$(map)",point:"$(point)"}
$execute if data storage cs2:map {active:"$(map)"} run tag @e[type=marker,tag=cs2_map_$(map)_$(point)] add cs2_$(point)
$tellraw @s {"text":"地图 $(map) 的 $(label) 大厅已保存。","color":"green"}
