tellraw @s [{"text":"本局 K/D：","color":"gold"},{"score":{"name":"@s","objective":"cs2_kills"},"color":"green"},{"text":" / ","color":"gray"},{"score":{"name":"@s","objective":"cs2_deaths"},"color":"red"}]
tellraw @s {"text":"[查看个人战绩]","color":"aqua","clickEvent":{"action":"run_command","value":"/cs2history"}}
