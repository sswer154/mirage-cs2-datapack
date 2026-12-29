# 终点站 Boss 机制（Z08 五位 Boss 与护卫小队）

本文档说明 `cs2ai 0.5.34` 新增的终点站 `Z08` 全部五位 Boss（**Killa**、**Tagilla**、**Reshala**、**Sanitar**、**Glukhar**）及其护卫小队的数值参数、配枪、决策逻辑、小队协同与独立试打指令。所有新增角色均独立于破冰船关卡编制，不影响现有破冰船黑狐与 `Wedge` 的行为。

## 角色数值

| 角色 | 枚举 | 生命值 | 护甲等级 | 伤害倍率 | 单次上限 | 穿甲加成 | 视距 / 视锥 | 枪声 / 脚步听距 | 特殊属性 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |
| **Killa** | `BOSS_KILLA` | `110` | `5`（6B13 / Maska-1SCh） | `1.05` | `18` | `+0.20` | `64` / `82°` | `56` / `16` | 无警告直接开火、常驻止痛、余弹 `<= 15` 触发换弹 |
| **Tagilla** | `BOSS_TAGILLA` | `150` | `6`（AVS TE / Gorilla） | `1.08` | `19` | `固定 40%` | `54` / `80°` | `52` / `16` | 大锤近战冲锋、常驻止痛、被动回血 `0.25 HP / 40 tick`、呼叫支援 |
| **Reshala** | `BOSS_RESHALA` | `90` | `0`（无甲） | `0.95` | `15` | `+0.10` | `56` / `80°` | `52` / `16` | 警卫在场且敌距 `> 14m` 时缩掩体保命；无止痛 |
| **Reshala 警卫** | `GUARD_RESHALA` | `52` | `4` | `0.92` | `14` | `+0.10` | `54` / `78°` | `50` / `15` | 4 人护主圈（`16m`）、协同错峰投雷（`70 tick`）、老大阵亡强攻复仇 |
| **Sanitar** | `BOSS_SANITAR` | `155` | `0`（无甲） | `0.98` | `16` | `+0.15` | `58` / `80°` | `54` / `16` | 常驻止痛、回血 `0.30 HP / 40 tick`、兴奋剂共享冷却、救治残血护卫、治疗受击反击 5s |
| **Sanitar 护卫** | `GUARD_SANITAR` | `85` | `5` | `0.95` | `15` | `+0.15` | `56` / `78°` | `52` / `15` | 无警告直接开火、常驻止痛、回血 `0.25 HP / 40 tick`、`<= 52%` 撤回找 Boss 奶血 |
| **Glukhar** | `BOSS_GLUHAR` | `130` | `5` | `1.06` | `19` | `+0.20` | `64` / `82°` | `58` / `16` | 常驻止痛、余弹 `<= 15` 换弹；护卫过半阵亡或敌入 `25m` 切换强攻 |
| **Glukhar 突击** | `GUARD_GLUHAR_ASSAULT` | `65` | `5` | `0.98` | `16` | `+0.15` | `58` / `80°` | `54` / `15` | 侦察/Boss 接敌授权后在 `45m` 内类 Killa 冲锋 |
| **Glukhar 侦察** | `GUARD_GLUHAR_SCOUT` | `48` | `4` | `0.90` | `14` | `+0.10` | `66` / `82°` | `58` / `16` | 长距侦察拉视野并触发 `assault` 授权；`< 14m` 拉开距离防白给 |
| **Glukhar 保镖** | `GUARD_GLUHAR_SECURITY` | `72` | `5` | `1.00` | `17` | `+0.15` | `56` / `80°` | `54` / `15` | 死守 Boss `15m` 保护圈、优先拦截距 Boss 最近敌人、老大阵亡复仇 |

- 以上全部角色均**不属于**黑狐编组（`blackFox() == false`），不免疫催泪弹，也不参与黑狐双人配对。
- Tagilla 枪弹固定按 `40%` 基础穿甲结算（忽略武器自身裸穿甲，独立试打与对局均生效），并在未写入 `damageModifier` 时按 10 颗弹丸回退磨损权重。
- 配枪自动按优先级/随机池解析（由 `RaidWeapons` 统一负责）：
  - Killa：`tacz:rpk`（默认加装三级扩容弹匣 `tacz:extended_mag_3`，弹容 `75` 发；配件缺失时保持原弹容）→ `tacz:m249` → `tacz:ak47`
  - Tagilla：`tacz:aa12` → `tacz:m1014` → `tacz:m870`，近战武器为命名 `Dead Blow 大锤` 的重锤（`minecraft:mace`）
  - Reshala：`[tacz:ak47, tacz:vector45, tacz:uzi]` 随机（回退 `m4a1`）；警卫：`[tacz:ak47, tacz:hk_mp5a5, tacz:m4a1]` 随机
  - Sanitar：`[tacz:sks_tactical, tacz:hk_mp5a5]` 随机（回退 `m870` → `ak47`），默认消音 `tacz:muzzle_silencer_ursus`（选中 `sks_tactical` 时加装 `tacz:extended_mag_2`）；护卫：`[tacz:m1014, tacz:ak47, tacz:sks_tactical]` 随机
  - Glukhar：`tacz:fn_fal`（加装 `tacz:extended_mag_3`）→ `tacz:scar_h` → `tacz:hk_g3` → `tacz:ak47`
  - Glukhar 突击：`[tacz:ak47, tacz:rpk]`；侦察：`[tacz:ak47, tacz:hk_mp5a5, tacz:ump45]`；保镖：`[tacz:scar_h, tacz:m1014, tacz:ak47]`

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

### 小队型 Boss（`TerminalBossSquad`）
- **共享机制**：共享威胁线索（`160 tick`）、协同投雷节流（Reshala 警卫 `70 tick` 错峰，其余 `120 tick`）、Boss 阵亡自动触发全部残存护卫切换 `REVENGE` 强攻。
- **Reshala（`1 + 4`）**：无甲本体在警卫存活且敌距 `> 14m` 时退入掩体架枪保命；4 名 4 级甲警卫在 `16m` 保护圈内高频错峰投雷护主，老大倒下后全员复仇。
- **Sanitar（`1 + 2`）**：全队共享 **10 秒（`200 tick`）兴奋剂冷却**（`USE_STIM` 赋予再生、速度与抗性及绿色粒子）；护卫血量 `<= 52%` 撤回找 Boss 请求奶血（`SEEK_BOSS_HEAL` / `HEAL_ALLY`，每次回复 `28 HP`）；治疗期间受击触发 `5 秒（100 tick）` 立即还击。
- **Glukhar（`1 + 2 + 2 + 2`）**：侦察或 Boss 目击敌人后开启 `200 tick` 突击授权，突击组在 `45m` 内前压冲锋；保镖死守 Boss `15m` 圈并优先打击距 Boss 最近的敌人；当护卫阵亡达半数或敌入 `25m` 时，Glukhar 由掩体指挥转为强攻。
- **Z08 五选一池**：`TerminalBossSquad.Z08_POOL` 含 `KILLA`、`TAGILLA`、`RESHALA`、`SANITAR`、`GLUHAR` 五项（各 `20%`）。

## 外观、语音与掉落
- 皮肤纹理：`assets/cs2ai/textures/entity/raid/` 下 10 张新增 Boss/护卫 64×64 RGBA PNG（`boss_killa`、`boss_tagilla`、`boss_reshala`、`guard_reshala`、`boss_sanitar`、`guard_sanitar`、`boss_gluhar`、`guard_gluhar_assault`、`guard_gluhar_scout`、`guard_gluhar_security`），配合 `RaidGearLayer` 原生 3D 护具模型。
- 语音事件键：独立 `voice.killa.*`、`voice.tagilla.*`、`voice.reshala.*`、`voice.sanitar.*`（含 `sanitar.stim`）与 `voice.gluhar.*`（含 `gluhar.assault`）路由（未安装对应音频包时静默忽略，不报缺失警告）。
- 掉落配置：仅掉落常规战术消耗品、护甲与受上限约束的散弹，不掉落暂存主枪或大锤实体。

## 试打指令（权限 2）

- `/cs2ai boss spawn killa <pos> [zone]`：生成独立试打 Killa
- `/cs2ai boss spawn tagilla <pos> [zone]`：生成独立试打 Tagilla
- `/cs2ai boss spawn duo <pos> [zone]`：生成互绑兄弟协同的 Killa + Tagilla
- `/cs2ai boss spawn reshala <pos> [zone]`：生成 Reshala 小队（1 + 4）
- `/cs2ai boss spawn sanitar <pos> [zone]`：生成 Sanitar 小队（1 + 2）
- `/cs2ai boss spawn gluhar <pos> [zone]`：生成 Glukhar 小队（1 + 2 突击 + 2 侦察 + 2 保镖）
- `/cs2ai boss spawn random <pos> [zone]`：从 Z08 五选一池中随机生成一组 Boss 遭遇
- `/cs2ai boss clear [zone]`：仅清除带试打标记的 Boss 与护卫，不影响破冰船对局

## 验证

- 离线回归：`gradle check` 中注册 `terminalBossRegression`，并同步覆盖 `raidRegression`、`raidZonesRegression`、`lootVoiceRegression`、`botAppearanceRegression`、`raidTacticsRegression`、`navigationRegression`。
- 待实机验证：双端加载、`duo` 兄弟协同、`reshala/sanitar/gluhar` 小队 AI 与兴奋剂/奶血粒子效果、`random` 五选一池、TaCZ 实际武器开火/换弹与烟雾穿射弹道、大锤命中手感及语音资源包联调。
