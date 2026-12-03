scoreboard players set #plant_pay cs2_econ 300
scoreboard players operation #plant_pay cs2_econ *= reward_rate cs2_cfg
scoreboard players operation #plant_pay cs2_econ /= #100 cs2_const
tellraw @s [{"text":"安包奖励 ","color":"green"},{"text":"+$","color":"gold"},{"score":{"name":"#plant_pay","objective":"cs2_econ"},"color":"gold"}]
