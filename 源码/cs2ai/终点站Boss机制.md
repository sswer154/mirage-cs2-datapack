# 终点站首批 Boss 机制（Killa 与 Tagilla）

本文档说明 `cs2ai 0.5.34` 新增的终点站首批 Boss 角色、数值参数、决策逻辑与独立试打指令。两者独立于破冰船关卡编制，不会影响现有破冰船黑狐与 `Wedge` 的行为。

## 角色数值

| 角色 | 枚举 | 生命值 | 护甲等级 | 伤害倍率 | 单次上限 | 穿甲加成 | 视距 / 视锥 | 枪声 / 脚步听距 | 特殊属性 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |
| **Killa** | `BOSS_KILLA` | `110` | `5`（6B13 / Maska-1SCh） | `1.05` | `18` | `+0.20` | `64` / `82°` | `56` / `16` | 无警告直接开火、常驻止痛、余弹 `<= 15` 触发换弹 |
| **Tagilla** | `BOSS_TAGILLA` | `150` | `6`（AVS TE / Gorilla） | `1.08` | `19` | `固定 40%` | `54` / `80°` | `52` / `16` | 大锤近战冲锋、常驻止痛、被动回血 `0.25 HP / 40 tick`、呼叫支援 |

- 两者均**不属于**黑狐编组（`blackFox() == false`），不免疫催泪弹，也不参与黑狐双人配对。
- Tagilla 枪弹固定按 `40%` 基础穿甲结算（忽略武器自身裸穿甲，独立试打与对局均生效），并在未写入 `damageModifier` 时按 10 颗弹丸回退磨损权重。
- 配枪自动按优先级回退（由 `RaidWeapons` 统一解析）：
  - Killa：`tacz:rpk`（默认加装三级扩容弹匣 `tacz:extended_mag_3`，弹容 `75` 发；配件缺失时保持原弹容）→ `tacz:m249` → `tacz:ak47`
  - Tagilla：`tacz:aa12` → `tacz:m1014` → `tacz:m870`，近战武器为命名 `Dead Blow 大锤` 的重锤（`minecraft:mace`）

## 核心战术状态机（`TerminalBossAi`）

### Killa（`BossKillaLayer` / `BossKillaAgroFightLayerClose`）
- **人数与距离驱动攻防切换**：统计 `45m` 内且高差 `<= 5m` 的已知敌人数；仅当敌人数 `>= 3` 且无人近于 `30m` 时切入 `DEFENCE`（掩体架点），否则保持 `ASSAULT` 压制。
- **距离分段**：`<= 8m` 进入 `DOGFIGHT` 贴脸横移压制；`8–22m` 遭遇受击（`100 tick` 窗）时以每 `14 tick` 交替左右偏移执行 `ZIGZAG_ADVANCE`；中远距主动前压或移动射击。
- **烟雾穿射与投雷压制**：目标被烟雾遮挡时仅依据记忆中 `lastSeen` 位置向烟幕方向散射（余弹超过换弹阈值时才打）；投雷后维持 `40 tick`（2 秒）压制窗口；闪光致盲触发 `100 tick`（5 秒）震荡窗（降低转向速度）。
- **无警告与失联搜索**：首次确认视野即通过 `AimEscalation.skipWarning` 跳过警告空枪直接瞄准肢体；失联后最长保持 `800 tick`（40 秒）搜索记忆。

### Tagilla（`BossTagillaMainLayer` / `BossTagillaHelpsKillaLayer` / `BotMeleeAssaultData`）
- **大锤近战切态**：近距（`30m`）敌人数 `<= 2` 且高差 `<= 3.5m` 时，满足以下任一条件切出大锤冲锋：
  1. 距离 `<= 7m`
  2. 距离 `<= 15m` 且目标处于可见脆弱态（换弹、使用物品、打开容器），按 `75%` 概率触发
  3. 距离 `<= 12m` 且主枪空仓
- **近战中止与击打**：贴近 `2.6m` 且视线畅通时挥锤造成 `14.0` 点近战伤害、击退并施加 `30 tick` 缓慢（冷却 `18 tick`）。近距敌人 `>= 3`、距离 `> 18m`、高差 `> 3.5m` 或单次追击超过 `160 tick` 时立即收锤切回主枪。
- **呼叫支援与伏击雷**：交战时每 `300 tick`（15 秒）招呼同战区 `36m` 内最多 `3` 名空闲 `ROGUE` 增援；目标在 `7–26m` 内遮挡或脆弱时尝试投掷 `HE` / `Flash`（冷却 `140 tick`）。
- **兄弟协同**：`duo` 模式下，Killa 存活且受击、`HP <= 70%` 或 Tagilla 空闲而 Killa 有威胁时，Tagilla 进入 `BROTHER_SUPPORT`（优先保护或反冲威胁者）；Killa 阵亡后立即回归独立逻辑。

## 外观、语音与掉落
- 皮肤纹理：`assets/cs2ai/textures/entity/raid/boss_killa.png`、`boss_tagilla.png`（64×64 RGBA），配合 `RaidGearLayer` 原生 3D 护甲/面罩模型（Maska-1SCh 三条纹盔与 Gorilla 电焊面罩）。
- 语音事件键：独立 `voice.killa.*` 与 `voice.tagilla.*` 路由（未安装对应音频包时静默忽略，不报缺失警告）。
- 掉落配置：仅掉落常规战术消耗品、护甲与受上限约束的散弹，不掉落暂存主枪或大锤实体。

## 试打指令（权限 2）

- `/cs2ai boss spawn killa <pos> [zone]`：生成独立试打 Killa
- `/cs2ai boss spawn tagilla <pos> [zone]`：生成独立试打 Tagilla
- `/cs2ai boss spawn duo <pos> [zone]`：生成互绑兄弟协同的 Killa + Tagilla
- `/cs2ai boss clear [zone]`：仅清除带试打标记的 Boss，不影响破冰船对局

## 验证

- 离线回归：`gradle check` 中注册 `terminalBossRegression`，并同步覆盖 `raidRegression`、`raidZonesRegression`、`lootVoiceRegression`、`botAppearanceRegression`、`raidTacticsRegression`、`navigationRegression`。
- 待实机验证：双端加载、`duo` 兄弟协同切态、TaCZ 实际武器开火/换弹与烟雾穿射弹道、大锤命中手感及语音资源包联调。
