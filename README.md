# Mirage CS2 更新包 · 2027 年 1 月 2 日

**终点站 2.2 已上线。** 雨夜出发，穿过军械库和海运楼，恢复泵站供电，最后从 T9 登船。进服前请关闭游戏，用 [CS2 模组更新器 1.4.3](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%9B%B4%E6%96%B0%E5%99%A8/CS2%E6%A8%A1%E7%BB%84%E6%9B%B4%E6%96%B0%E5%99%A8.exe) 同步四个客户端模组和两个资源包。

[玩家公告](更新公告.md) · [终点站路线图](地图/终点站/Terminal-导览.png) · [本次更新日志](https://github.com/sswer154/mirage-cs2-datapack/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%E6%9B%B4%E6%96%B0%E6%97%A5%E5%BF%97%5D%EF%BC%882027-01-02%EF%BC%89%E6%9B%B4%E6%96%B0%22) · [安装文件](#安装文件)

本页汇总[上次正式更新 #1099](https://github.com/sswer154/mirage-cs2-datapack/issues/1099) 之后的变化。下载固定在[本次部署提交 c2bda957](https://github.com/sswer154/mirage-cs2-datapack/commit/c2bda957fe3ea13f9e063c65a7c516c4c399a160)。此前功能见[历史变更](CHANGELOG.md)和[数据包说明](数据包/cs2_bomb_datapack/README.md)。

## 终点站的两条取卡路线

从 **当前模式 → 合作 PvE → 战术撤离 → 终点站** 进入，或输入 `/cs2terminal lobby`。1–3 人单命出击，每人消耗一张港口通行证。把破冰船船长室的当局通行证带出后，成功撤离的队员各得一张。也能用 1,500 点可用收藏品积分兑换一张，每人最多持有五张。

1. **先领急救，再去领装。** 战前有 36 格免费配装。全局限时 45 分钟，开局整备室的 15 秒也计时。领装前可在灯笼旁的桌上领取急救品，每人每局一次。到军械库后搜自己的装备柜。
2. **在军械库留意门禁卡。** 每局有 25% 的机会由一名非领队黑狐携卡。搜到卡就能直奔 D3。没拿到则去海运楼 ATM 上的武器箱取卡。两条路线都要在 D3 刷卡。
3. **过油库，查泵站。** SZ-1 引爆后只打开行人门。取炸药前也能靠力量效果或两人配合推开整门。从 EP01–05 中抽取故障点，单人或双人修一处，三人修两处。读线路图和修电箱分开操作。
4. **先集合再检票。** 首次开门后改为 180 秒倒计时，重开门不会重置。跳板通向甲板，计时结束时所有幸存者都要站在 T9 的绿色集合区内。

十个区域重新校正了道路、室内陈设、门禁、楼梯和掩体。前三区每局计划安排 28–58 名游荡者，实际到场人数随路线和交火变化。军械库两组黑狐分走 A、C 两路，海运楼守军在小队接近时出动。全图任务单位同时最多 26 人，每 10 刻最多进场 8 人，各防区黑狐和首领编队有预留名额。

## 破冰船与其他合作玩法

- **破冰船** 新增夜视仪，默认按 J 切换，和防毒面具各需 300 分，二选一。实际出击队员锁定第一人称，禁用副手切换、调试组合键和 Xaero 大地图。黑狐会分路查点，精锐与 Wedge 跨区接敌后能继续跟踪目标。顶层搜索组可沿楼梯上下，留守组守住本层。
- **烟幕与静步** 默认按住左 Alt 静步，站立速度为正常的 54%，不能疾跑。两张撤离图的黑狐会绕开烟幕，被烟笼罩时尝试撤出。一名队员遭到穿烟射击后，同组成员均可向威胁方向压制。
- **0 号封锁线** 在合作 PvE 的推进战役与猎场分类中开放。1–4 人从三种专精中选择，穿过五幕 16 段地铁关卡。修复双子首领重复复活、贴身射击漏判和解说视野问题。
- **雨夜临港与波次挑战** 增加灼翼天台终战，合并猎场与临港的同刻粒子消息。挑战手雷按投掷者结算伤害和赏金。跨模式入队与断线返回时先核对背包，避免任务物品带出或原装备被覆盖。

## 对战和观战

死斗 Bot 停用狙击枪，各难度选定目标时使用相同的头部瞄准偏好。复活减少了跨图跳转和同步加载。爆破在拆除与爆炸同刻完成时优先结算拆除，换边清理旧雷包。投掷物左键高抛、双键中抛、右键低抛。观战会跟随目标切换夜视，修复了切枪与近战时双手上举、室内手雷声重复播放等问题。

## 安装文件

适用于 Minecraft Java 1.21.1 和 NeoForge 21.1.250。玩家用更新器同步后，确认两个资源包都已启用。手动安装按下表分端选择。

| 安装位置 | 固定版本下载 |
| --- | --- |
| 客户端 `mods` | [cs2ai-0.6.8.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2ai-0.6.8.jar) |
| 客户端 `mods` | [cs2fairplay-0.8.14.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2fairplay-0.8.14.jar) |
| 客户端 `mods` | [cs2footsteps-0.3.12.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2footsteps-0.3.12.jar) |
| 客户端 `mods` | [cs2pve-1.1.15.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2pve-1.1.15.jar) |
| 客户端 `resourcepacks` | [Icebreaker-Voice-Pack.zip](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E8%B5%84%E6%BA%90%E5%8C%85/Icebreaker-Voice-Pack.zip) |
| 客户端 `resourcepacks` | [cs2_bomb_resourcepack.zip](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E8%B5%84%E6%BA%90%E5%8C%85/cs2_bomb_resourcepack.zip) |
| 服务端 `mods` | [cs2ai-0.6.8.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2ai-0.6.8.jar) |
| 服务端 `mods` | [cs2fairplay-0.8.14.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2fairplay-0.8.14.jar) |
| 服务端 `mods` | [cs2pve-1.1.15.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2pve-1.1.15.jar) |
| 服务端 `mods` | [cs2server-1.0.13.jar](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2server-1.0.13.jar) |
| 服务端 主世界 `datapacks` | [cs2_bomb_datapack.zip](https://github.com/sswer154/mirage-cs2-datapack/raw/c2bda957fe3ea13f9e063c65a7c516c4c399a160/%E6%95%B0%E6%8D%AE%E5%8C%85/cs2_bomb_datapack.zip) |

原有九个项目模组已合并为五个。`cs2ai`、`cs2fairplay` 和 `cs2pve` 两端版本须一致。`cs2footsteps` 仅装客户端，`cs2server` 仅装服务端。停服备份后将被替代的旧版项目 JAR 移出 `mods`，保留第三方依赖，更新后完整重启。

**旧地图升级要同时核对地形和坐标包。** 主数据包不会更新世界里的方块。按[终点站地图说明](地图/终点站/README.md)选择与入口匹配的方案，保留其他地图的平移包。开服后检查 `/datapack list enabled` 与 `/cs2terminal admin check`。

构建使用 JDK 21，在 `源码/` 下对应的模组目录执行 `gradle build --no-daemon`。分发清单和客户端版本可用 `python 工具/release_manifest.py --ref HEAD --check-client --check-readme` 核对。
