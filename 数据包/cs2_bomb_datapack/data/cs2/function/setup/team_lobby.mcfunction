# 命名地图上的快捷设置也要随该地图保存。
$data modify storage cs2:setup lobby set value {point:"$(point)",label:"$(label)"}
data modify storage cs2:setup lobby.map set from storage cs2:map active
execute if data storage cs2:setup lobby.map unless data storage cs2:map {active:"未选择"} run return run function cs2:setup/map/team_lobby with storage cs2:setup lobby
$kill @e[type=marker,tag=cs2_$(point)]
$execute at @s run summon marker ~ ~ ~ {Tags:["cs2_$(point)"]}
$execute at @s run tp @e[type=marker,tag=cs2_$(point),limit=1] ~ ~ ~ ~ ~
execute at @s run cs2chunks retain ~ ~
$tellraw @s {"text":"$(label) 大厅已设置。","color":"green"}
