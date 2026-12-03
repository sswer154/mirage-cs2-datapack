# CT 获胜：连败奖励 -1000，最低 1400
scoreboard players operation #loss_cut cs2_econ = loss_cut_rate cs2_cfg
scoreboard players operation #loss_cut cs2_econ *= #10 cs2_const
scoreboard players operation #loss_ct cs2_econ -= #loss_cut cs2_econ
execute if score #loss_ct cs2_econ matches ..1399 run scoreboard players set #loss_ct cs2_econ 1400
