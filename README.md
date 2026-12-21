# CS2 更新包（2026-12-15）

本次更新汇总自上一次正式更新（2026-12-10，`9b7ebbe`，见[#967](https://github.com/sswer154/mirage-cs2-datapack/issues/967)）之后合入 `master` 的全部内容，仓库对应 `ef7b04f`。较早功能见 [CHANGELOG.md](CHANGELOG.md) 和[数据包说明](数据包/cs2_bomb_datapack/README.md)，本次完整更新报告见[更新日志 #1099](https://github.com/sswer154/mirage-cs2-datapack/issues/1099)。

## 破冰船 · 黑狐突袭模式（V3-Doors）

- 新增 1–4 人高难合作突袭模式：`/cs2raid join` 打开战前预算商店（1–4 人预算 `5200 / 4500 / 4200 / 4000`），`/cs2raid ready` 出击，完整覆盖七阶段门禁推进、20 秒倒地救援（2 分钟超时转观战）、50 分钟限时与 H 区 15 秒撤离，局后自动零残余复原地图门禁、门叶与物资桶。
- 对接 `V3-Doors` 地图：支持普通配对双门短按开关（开 16t / 关 12t，切槽中断归零）与 Bot 单向推门、10 扇锁定刷卡铁门、7 组主线门禁、防当面刷怪预刷机制（阶段 2 预刷停机坪，阶段 3 预刷 U 型弯与锁链门）及 U 型弯纵深安全刷点。
- 重构黑狐 AI 与投掷物：0.25–0.4 秒四级瞄准递增、精锐与 Wedge 4 格水平 360° 感知、Wedge 四级闪身与击倒后撤、AI 躲雷与投掷；新增催泪弹（黑暗视野，防毒面具免疫）、碰炸手雷与破冰船高伤窄范围手雷。
- 实装动态穿甲护甲损耗与维修系统：全身四件套按剩余耐久动态折算有效护甲等级并同步放大穿透，商店与补给箱新增 10 秒维修套件，轮机房出口 2F 机库提供每人每局 1 次免费检修台；黑狐阵亡掉落 27 格尸体搜刮箱（含残耐久护甲与投掷物）。
- 内置 5 兵种 64×64 专属战术皮肤与原生 3D 战术挂件层（肉鸽、骑士立体骷髅面甲、黑狐双滤罐防毒面具、精锐 GPNVG-18 四目夜视仪、Wedge 兜底外观）；Wedge 接入 YSM 2.6.5 渲染代理自动同步服务器自定义模型 `黑色酒狐.ysm`，并配备 20 组黑狐/Wedge/骑士语音事件接口（客户端另配本地 `Icebreaker-Voice-Pack.zip`）。

## CS2 风格 PvP 圆形小地图

- `CS2 Team Radar 2.1.0` 重写为左上角圆形 CS2 风格战术雷达（不开大地图、无缩放键、无烟雾圆圈），**仅服务 PvP（爆破与死斗）**，彻底排除潮汐合作与破冰船等 PvE 模式。
- 视角跟随平滑旋转 + 半透明 FOV 视野锥 + 楼层自适应高对比平面图（楼梯/上坡与门洞清晰识别，墙体锐利描边）。
- 爆破模式显示 `A` / `B` 包点字母、C4 携带者高亮 / 掉包标记（T 实时见，CT 目击共享）/ 已下包脉冲；服务端按真实视线、烟雾与闪光遮挡计算己方共享敌人红点与脱离视野后 2.5 秒淡出问号 `?`，队友支持 5 色朝向尖角、楼层高低差 `▲/▼` 与阵亡 `×` 标记。
- `CS2 Fair Play 0.7.3` 在 `ModAdmission` 官方白名单中同步放行新版 `nearbyradar 2.1.0`（过渡期兼容 `2.0.1`），篡改或第三方小地图仍严格拦截。

## 合作挑战 · 潮汐实验室

- 合作挑战 0.7.x 加入可配置波次成长、16 项含 TaCZ 双端加成的可抽选强化与四条流派羁绊、倒地救援、全员准备 3 秒开波（普通/强化休整 25/35 秒）、无尽/每周分榜、通用动态区域封锁七桥同步终端门禁及 `CS2 Coop Models 0.2.0` 十种特殊敌人外观与预警。
- 潮汐补给站重排 14 件商品并支持七折换购与赠弹；开局改发 TaCZ 有限钻石弹药盒并软兼容 `InventoryFree` 锁格，竞技模式保留原无限盒与副手盾牌。

## 爆破、死斗、Bot 与音效

- 爆破商店同步 #395 的 45 款枪械与道具定价；爆破 C4 改为 20 HP 距离衰减、上下包点隔离与客户端动态冲击波效果。
- 死斗击杀将玩家与 AI 分开统计并接入反作弊审核与模组准入审查；Bot 升级局部感知、听觉分发、分叉推进与卡角脱困。
- `CS2 Footsteps 0.3.6` 强化室内早期反射、空间尺度混响并支持运行中热切换输出音频设备。

## 安装产物

| 安装位置 | 文件 | 生效方式 |
| --- | --- | --- |
| 服务端数据包目录 | [cs2_bomb_datapack.zip](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%95%B0%E6%8D%AE%E5%8C%85/cs2_bomb_datapack.zip) | 替换后执行 `/reload`，或随模组更新重启服务端 |
| 服务端模组目录 | [CS2 AI 0.5.1](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2ai-0.5.1.jar)、[CS2 Fair Play 0.7.3](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2fairplay-0.7.3.jar)、[CS2 Grenade 0.3.0](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2grenade-0.3.0.jar)、[CS2 Shop 0.4.8](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2shop-0.4.8.jar)、[CS2 Coop Models 0.2.0](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2coopmodels-0.2.0.jar)、[CS2 Team Radar 2.1.0](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2-team-radar-1.21.1-neoforge-2.1.0.jar)、[CS2 TaCZ Compat 0.1.2](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E6%9C%8D%E5%8A%A1%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2taczcompat-0.1.2.jar) | 删除旧版 JAR 替换后重启服务端 |
| 客户端模组目录 | [CS2 AI 0.5.1](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2ai-0.5.1.jar)、[CS2 Fair Play 0.7.3](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2fairplay-0.7.3.jar)、[CS2 Footsteps 0.3.6](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2footsteps-0.3.6.jar)、[CS2 Coop Models 0.2.0](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2coopmodels-0.2.0.jar)、[CS2 Team Radar 2.1.0](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E6%A8%A1%E7%BB%84/mods/%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%A8%A1%E7%BB%84/cs2-team-radar-1.21.1-neoforge-2.1.0.jar) | 删除旧版 JAR 替换后重启客户端 |
| 客户端资源包目录 | [cs2_bomb_resourcepack.zip](https://github.com/sswer154/mirage-cs2-datapack/raw/ef7b04f03d771dd681ab566bd570f896ed8865c5/%E8%B5%84%E6%BA%90%E5%8C%85/cs2_bomb_resourcepack.zip) | 替换并启用后按 `F3+T` 重载（破冰船另配本地 `Icebreaker-Voice-Pack.zip`） |

`CS2 Fair Play`、`CS2 AI`、`CS2 Coop Models` 与 `CS2 Team Radar` 的客户端与服务端版本应保持一致；`CS2 Footsteps` 仅安装在客户端，`CS2 Grenade`、`CS2 Shop` 与 `CS2 TaCZ Compat` 仅安装在服务端。

## 构建

使用 Minecraft 1.21.1、NeoForge 21.1.250 和 JDK 21。在 `源码/` 对应模组目录执行：

```bash
gradle build --no-daemon
```
