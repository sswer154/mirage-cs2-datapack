execute unless function cs2:player/save_inventory run return fail
function cs2:join/clear_queue
# 如果身上有炸弹，先转交存活 T 或按掉落处理
execute if score @s cs2_carrier matches 1 run function cs2:bomb/transfer_on_switch
clear @s minecraft:nautilus_shell[minecraft:custom_data={cs2_bomb:1b}]
execute unless entity @s[team=cs2_ct] run team join cs2_ct @s
scoreboard players set @s cs2_team 2
scoreboard players operation @s cs2_side_epoch = #swap cs2_side_epoch
scoreboard players set @s cs2_alive 0
scoreboard players set @s cs2_carrier 0
scoreboard players set @s cs2_kit 0
scoreboard players set @s cs2_money 800
execute if score #transition cs2_formal_epoch matches 1.. run scoreboard players operation @s cs2_formal_epoch = #transition cs2_formal_epoch
scoreboard players set @s cs2_primary 0
scoreboard players set @s cs2_secondary 0
scoreboard players set @s cs2_armor 0
scoreboard players set @s cs2_planter 0
scoreboard players set @s cs2_util_smoke 0
scoreboard players set @s cs2_util_he 0
scoreboard players set @s cs2_util_flash 0
scoreboard players set @s cs2_util_fire 0
scoreboard players set @s cs2_wclass 1
scoreboard players set @s cs2_kills 0
scoreboard players set @s cs2_grenade_kills 0
scoreboard players set @s cs2_melee_kills 0
scoreboard players set @s cs2_headshot_kills 0
scoreboard players reset @s cs2_deaths
scoreboard players set @s cs2_prev_deaths 0
scoreboard players set @s cs2_death_pending 0
scoreboard players set @s cs2_killer_timer 0
scoreboard players set @s cs2_needs_default 1
scoreboard players set @s cs2_was_alive 0
execute if score #state cs2_state matches 1..6 run scoreboard players set @s cs2_inmatch 1
scoreboard players reset @s cs2_ready_team
execute unless score #state cs2_state matches 1..6 run scoreboard players set @s cs2_inmatch 0
execute if score @s cs2_inmatch matches 0 run scoreboard players set @s cs2_ready_team 1
clear @s
execute if score @s cs2_inmatch matches 0 run function cs2:lobby/compass
effect clear @s
execute if score @s cs2_inmatch matches 1 run function cs2:util/speed
function cs2:util/jump_unlock
function cs2:player/tag
gamemode adventure @s
cs2fairplay lobby
tellraw @s {"text":"已加入 CT。","color":"blue"}

# 中途加入/重连：重置本回合购买计数，并按当前背包快照计入上限
scoreboard players set @s cs2_item_count 0
function cs2:shop/snapshot_carry

# 单人测试局：额外发一个测试商店
execute if score #state cs2_state matches 2 if score #solo cs2_counts matches 1..2 run function cs2:util/give_test_shop
return 1
