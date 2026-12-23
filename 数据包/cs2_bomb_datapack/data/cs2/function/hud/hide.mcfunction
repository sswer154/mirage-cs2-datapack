# 只关闭该玩家自己的动作栏/回合标题；不影响队友
scoreboard players set @s cs2_hud 0
title @s actionbar ""
tellraw @s {"text":"HUD 已隐藏，/trigger cs2_hud_toggle 恢复。","color":"gray"}