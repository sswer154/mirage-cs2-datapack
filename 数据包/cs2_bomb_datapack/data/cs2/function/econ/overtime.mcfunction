# 进入新一组加时：记录本组加时重置代次，清空此前离线待领奖励，并将双方经济重置为 9000。
scoreboard players operation #ot_reset cs2_side_epoch = #swap cs2_side_epoch
scoreboard players reset * cs2_pending_pay
scoreboard players set #ot_money_reset cs2_counts 1
execute if score ot_money cs2_cfg matches 0.. run scoreboard players operation @a[scores={cs2_inmatch=1,cs2_team=1..2}] cs2_money = ot_money cs2_cfg
