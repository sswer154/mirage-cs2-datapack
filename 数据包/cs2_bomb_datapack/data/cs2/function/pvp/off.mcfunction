# 比赛期间也保留队伍友伤；跨队/同队都由 server.properties 的 pvp=true 控制；friendly > 0 表示按倍率开启友伤
execute if score friendly cs2_cfg matches 1.. run team modify cs2_t friendlyFire true
execute unless score friendly cs2_cfg matches 1.. run team modify cs2_t friendlyFire false
execute if score friendly cs2_cfg matches 1.. run team modify cs2_ct friendlyFire true
execute unless score friendly cs2_cfg matches 1.. run team modify cs2_ct friendlyFire false
