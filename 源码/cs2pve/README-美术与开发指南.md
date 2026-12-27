# CS2 Coop Models 0.2.0 · 美术与开发指南

## 安装与回退

把 `cs2coopmodels-0.2.0.jar` 放到双端 `mods`，重启后进入合作挑战。此模组不注册新实体、物品或方块。双方均可选择不装。仅一端安装、对端没有 v2 可选频道或某兵种缺少主皮肤时，该客户端使用原版外观。没有配套外观也能进入游戏。服务端安装后仍按服务端配置决定体型、碰撞与命中盒。旧版客户端应与服务端一起更新才能看到新效果。

与 Fair Play 没有模组依赖。服务端通过实体标记跟踪挑战敌人，按状态变化同步。0.7.0 提供真实阶段、保护结束 tick、冻结、施法以及治疗或召援成功窗口。缺少新版阶段标记时按剩余生命比例推断。只读取挑战实体或预览假人。玩家 HUD 由 Fair Play 单独提供。

## 十种外观与比例

| ID | 倍率 | 可见特征 |
| --- | --- | --- |
| normal | 1.00 | 常规感染体，胸前有独立指示灯 |
| quick | 0.88 | 红黑警示条纹、护臂，前倾疾跑 |
| shade | 0.98 | 幽影轮廓和暗红双目，隐身期间遵从可见性 |
| screamer | 1.02 | 膨胀声囊、仰头姿态，成功召援后扩散红环 |
| healer | 1.02 | 背部生化箱、发光十字，治疗成功后扩散绿环 |
| spore | 1.04 | 青色菌伞与孢囊，蓄力时青光收拢 |
| splitter | 1.08 | 斜向鼓胀的黄绿双核囊体 |
| heavy | 1.18 | 防护面罩、厚肩甲、背甲 |
| elite | 1.32 | 目镜、分层肩甲与识别灯 |
| boss | 1.60 | 封锁区守卫，双肩甲柱、面罩、反应堆 |

自定义绘制代替原版装备外观。抗性 I、II、III 依次出现银、金、紫金光效，冻结为冰蓝覆盖。首领按正常、≤70%、≤40%、≤15% 四个阶段切换发光，在转阶段的 20 tick 保护窗口显示能量壳。阶段由服务端记录，避免回血后错误退阶。

## 替换贴图

将资源包内同名文件放在 `assets/cs2coopmodels/textures/entity/`。用 F3+T 重新加载。服务端命令 `/cs2coop reload` 只更新命中盒配置。主图使用经典四像素手臂的 64×64 UV。

| 文件 | 内容 |
| --- | --- |
| `<id>.png`、`<id>_glow.png` | 人形主皮肤和透明底发光层 |
| `<id>_parts.png`、`<id>_parts_glow.png` | 部件的基础色和发光层 |
| `boss_phase1_glow.png`、`boss_phase2_glow.png`、`boss_phase3_glow.png` | 一转、二转和狂暴 |
| `effects.png` | 状态特效共用贴图 |

部件图按原版立方体 UV 展开。下表给出纹理起点和原始像素尺寸。部件绘制时按用途缩放，跟随头、躯干或手臂旋转。

| 部件 | U, V | 宽 × 高 × 深 |
| --- | --- | --- |
| 核心或背箱 | 0, 0 | 8 × 8 × 4 |
| 护肩 | 24, 0 | 6 × 5 × 6 |
| 胸甲 | 0, 16 | 10 × 10 × 6 |
| 面罩 | 32, 16 | 8 × 4 × 2 |
| 囊体 | 0, 32 | 4 × 4 × 4 |
| 灯点 | 16, 32 | 2 × 2 × 2 |
| 护板 | 24, 32 | 6 × 2 × 6 |

在本模组目录执行 `node tools/create-skins.cjs 预览目录 色板.png` 可用 Node 标准库重新生成 44 张贴图与正面色板。省略目标目录会覆盖源码中的生成图，请先保留手绘版本。色板仅展示基础纹理。离线依赖就绪后用 JDK 21、Gradle 8.14 执行 `gradle --offline build`，其中包括 `CoopModelsRegression`。编译不能代替客户端验证。

## 命中盒与自定义模型

默认人形高 2 格，头部纵向范围 1.50–2.00 格，中心 1.75 格。所有数值统一乘兵种倍率。服务端 TaCZ 和客户端调试框共用 `CoopHitboxResolver`。装饰物不会增加判定区域。0.1.0 配置中完全未改过的条目按新默认值在内存迁移，自定义参数保留，原文件不重写。

1. 打开参考模板：[coop_biped_hitbox_reference.bbmodel](templates/coop_biped_hitbox_reference.bbmodel)（内含标准骨骼与默认 TaCZ 身体/爆头参考框，打开 `_TACZ_HITBOX_GUIDE_DO_NOT_EXPORT` 的小眼睛即可对照）。
2. Blockbench 项目格式选 **`Modded Entity`**，导出格式选 **`Mojmaps 1.21.1`** Java 文件。
3. 参考 [ExampleCustomCoopModel.java](src/main/java/com/sandrone/cs2coopmodels/client/model/ExampleCustomCoopModel.java) 实现 `CoopEnemyModel`，并在 [CoopModelRegistry.java](src/main/java/com/sandrone/cs2coopmodels/client/CoopModelRegistry.java) 的 `initBuiltInModels()` 里加一行 `registerCustomModel(...)`。
4. 如果你的 3D 模型改变了体型或头部位置，编辑服务端生成的 `config/cs2/cs2coopmodels-profiles.json`（1 格 = 16 Blockbench 像素），调整对应兵种的 `scale`、`bodyWidth`、`bodyHeight`、`headMinX~headMaxZ` 与 `rotateHeadWithBody`，然后执行 `/cs2coop reload` 即时生效！

---

## 游戏内预览与验收

| 命令 | 权限 | 用途 |
| :--- | :--- | :--- |
| `/cs2coop dummy <variant> [true\|false]` | OP 2 | 在面前生成指定兵种预览假人（默认静止，`true` 开启 AI 行走），可直接核对身体与头部线框 |
| `/cs2coop state <状态>` | OP 2 | 切换附近预览假人的动画与发光状态（如测试 Boss 二阶段变色、孢子蓄力动作） |
| `/cs2coop reload` | OP 2 | 热重载 `config/cs2/cs2coopmodels-profiles.json` 并刷新所有已追踪实体的缩放与 Hitbox |
| `/cs2coop clear` | OP 2 | 清除附近预览假人 |
| `/cs2coop list` | OP 2 | 查看已加载配置与当前追踪实体数量 |
| `/cs2coopclient hitbox` | 客户端 | 开关实时 TaCZ 命中盒线框（**绿框 = 身体命中盒**，**红框 = 固定爆头盒**，**黄框 = 随朝向旋转爆头盒**） |
| `/cs2coopclient status` | 客户端 | 查看客户端同步到的实体数与自定义 3D 模型注册数 |


状态可选 `normal`、`casting`、`charging`、`phase1`、`phase2`、`phase3`、`shield`、`pulse`、`resistance1`、`resistance2`、`resistance3`、`frozen`。在隔离客户端切换昼夜和不同距离，逐一检查十种外观、线框、状态叠加与遮挡。再用无外观客户端连入同服，确认原版回退。预览假人的状态切换不能替代实际技能触发和双端显示验收。
