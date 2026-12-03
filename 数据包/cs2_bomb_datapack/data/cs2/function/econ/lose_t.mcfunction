# T 失败：获得当前连败奖励；时间耗尽失败不增加连败数
cs2econ team 1 from "#loss_t"
execute unless score #reason cs2_counts matches 5 run scoreboard players operation #loss_gain cs2_econ = loss_gain_rate cs2_cfg
scoreboard players operation #loss_gain cs2_econ *= #5 cs2_const
scoreboard players operation #loss_t cs2_econ += #loss_gain cs2_econ
execute if score #loss_t cs2_econ matches 3401.. run scoreboard players set #loss_t cs2_econ 3400
