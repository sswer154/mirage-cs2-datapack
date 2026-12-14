# CS2 Coop Models（`cs2coopmodels`）美术与开发指南

## 一、定位与设计原则
- **独立双端非强制模组**：`0` 新增实体/物品/方块注册表 + NeoForge `optional()` 网络频道 + `displayTest = "IGNORE_ALL_VERSION"`。
  - 服务端安装后，**未安装客户端 `cs2coopmodels.jar` 的玩家仍可正常进入服务器**（打爆破/死斗/逛大厅完全不受影响）；
  - 未来可在 `cs2fairplay` 合作模式入场口调用 `ModAdmission.hasMod(player, "cs2coopmodels")` 仅拦截未装此模组的玩家进入合作局。
- **零耦合 `cs2fairplay`**：自动识别合作模式刷出的全部 10 种敌人，无需修改 `cs2fairplay` 任何渲染代码。
- **TaCZ 命中盒 1:1 对齐**：服务端 `TaCZHitboxMixin` 与客户端调试线框 `CoopHitboxDebugRenderer` 共用 `CoopHitboxResolver` 同一套几何公式，支持自定义身体宽高、体型缩放 `scale`、偏置爆头盒以及随朝向旋转的驼背/前倾爆头盒（`rotateHeadWithBody`）。

---

## 二、内置 10 种敌人 ID 与贴图路径

把贴图放入 `src/main/resources/assets/cs2coopmodels/textures/entity/`，或直接放进任意本地资源包的 `assets/cs2coopmodels/textures/entity/`（支持游戏内 **F3+T 热重载**，画完即看！）：

| 兵种 ID | 对应敌人 | 基础贴图（必填，否则自动回退原版外观） | 发光蒙版（可选，暗处高亮） | 二阶段可选覆写 |
| :--- | :--- | :--- | :--- | :--- |
| `normal` | 常规感染体 | `normal.png` | `normal_glow.png` | — |
| `quick` | 疾行者 | `quick.png` | `quick_glow.png` | — |
| `heavy` | 重装感染体 | `heavy.png` | `heavy_glow.png` | — |
| `elite` | 精英重装感染体 | `elite.png` | `elite_glow.png` | — |
| `boss` | 封锁区守卫（Boss） | `boss.png` | `boss_glow.png` | `boss_phase2.png` / `boss_phase2_glow.png` |
| `shade` | 隐匿者 | `shade.png` | `shade_glow.png` | — |
| `screamer` | 尖啸者 | `screamer.png` | `screamer_glow.png` | — |
| `healer` | 医疗感染体 | `healer.png` | `healer_glow.png` | — |
| `splitter` | 分裂者 | `splitter.png` | `splitter_glow.png` | — |
| `spore` | 荧光孢子体 | `spore.png` | `spore_glow.png` | — |

> **渐进绘制友好**：没放 `<id>.png` 的兵种会自动保持原版僵尸/尸壳渲染，不会出现紫黑方块，你可以一次只画 1 个兵种并进游戏验收。

---

## 三、两种绘制流程

### 流程 1：先出贴图 + 发光层（零 Java 代码，最快上手）
1. 用标准 MC 64×64（或高清等比 128×128）人形皮肤 UV 绘制 `<id>.png`（已启用全套外层 Overlay：帽子、外套、双袖、双裤腿）。
2. 新建同尺寸透明底图层，只画眼睛、孢囊、医疗灯、能量核心等发光像素，导出 `<id>_glow.png`（其余区域保持全透明）。
3. 把两张图放到测试资源包 `assets/cs2coopmodels/textures/entity/`，游戏内按 **F3+T** 立即生效。

### 流程 2：进阶自定义 3D 模型（Blockbench -> 独立骨骼模型）
1. 打开参考模板：[coop_biped_hitbox_reference.bbmodel](templates/coop_biped_hitbox_reference.bbmodel)（内含标准骨骼与默认 TaCZ 身体/爆头参考框，打开 `_TACZ_HITBOX_GUIDE_DO_NOT_EXPORT` 的小眼睛即可对照）。
2. Blockbench 项目格式选 **`Modded Entity`**，导出格式选 **`Mojmaps 1.21.1`** Java 文件。
3. 参考 [ExampleCustomCoopModel.java](src/main/java/com/sandrone/cs2coopmodels/client/model/ExampleCustomCoopModel.java) 实现 `CoopEnemyModel`，并在 [CoopModelRegistry.java](src/main/java/com/sandrone/cs2coopmodels/client/CoopModelRegistry.java) 的 `initBuiltInModels()` 里加一行 `registerCustomModel(...)`。
4. 如果你的 3D 模型改变了体型或头部位置，编辑服务端生成的 `config/cs2/cs2coopmodels-profiles.json`（1 格 = 16 Blockbench 像素），调整对应兵种的 `scale`、`bodyWidth`、`bodyHeight`、`headMinX~headMaxZ` 与 `rotateHeadWithBody`，然后执行 `/cs2coop reload` 即时生效！

---

## 四、游戏内美术预览与 Hitbox 验收命令

| 命令 | 权限 | 用途 |
| :--- | :--- | :--- |
| `/cs2coop dummy <variant> [true\|false]` | OP 2 | 在面前生成指定兵种预览假人（默认静止，`true` 开启 AI 行走），可直接拿 TaCZ 枪测试身体/爆头命中 |
| `/cs2coop state <normal\|casting\|charging\|phase2\|frozen>` | OP 2 | 切换附近预览假人的动画与发光状态（如测试 Boss 二阶段变色、孢子蓄力动作） |
| `/cs2coop reload` | OP 2 | 热重载 `config/cs2/cs2coopmodels-profiles.json` 并刷新所有已追踪实体的缩放与 Hitbox |
| `/cs2coop clear` | OP 2 | 清除附近预览假人 |
| `/cs2coop list` | OP 2 | 查看已加载配置与当前追踪实体数量 |
| `/cs2coopclient hitbox` | 客户端 | 开关实时 TaCZ 命中盒线框（**绿框 = 身体命中盒**，**红框 = 固定爆头盒**，**黄框 = 随朝向旋转爆头盒**） |
| `/cs2coopclient status` | 客户端 | 查看客户端同步到的实体数与自定义 3D 模型注册数 |
