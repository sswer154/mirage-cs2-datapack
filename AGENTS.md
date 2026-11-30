# AGENTS.md — 协作流程（人类与 AI 代理都按此执行）

本仓库用于同步 CS2 数据包、服务端模组与客户端资源包。任何改动都必须先有 Issue，再落实到提交。

## 0. 角色

- 维护者：`sswer154`（决定谁做、合并与最终数值）
- 协作者：`NanamiManatsu`（数据包 / 模组 / 资源包实现）
- 如果后续加入其他人或代理，同样遵循下面的认领规则。

## 1. 发现问题：先建 Issue

- 发现 bug、需求或数值调整，第一步是在本仓库建 Issue，不要在聊天里口头约定后就改代码。
- 标题格式：`[分类] 具体内容`。分类放最前，用方括号包住，后面接一句话描述。

### 1.1 Issue 分类

| 分类 | 含义 | 状态变化 |
| --- | --- | --- |
| `[更新]` | 新增内容，或对旧内容的升级替换 | 完成后直接关闭 |
| `[bug]` | 发现的问题 | 修复后标题改为 `[已修复] ...`，再关闭 |
| `[想法]` | 对内容更新的想法，未必一定实现 | 确定要做改为 `[确定实装] ...`；实装后改为 `[已实装] ...` |
| `[建议]` | 向对方提出的建议，不一定对应本仓库的代码改动 | 对方处理后改为 `[已处理] ...`；明确不采纳改为 `[已驳回] ...` |
| `[更新日志]` | 正式推包后的更新记录，标题 `[更新日志]（YYYY-MM-DD）更新` | 写完即关闭，作为该次推包的详细日志留档 |

- 分类可以随需要扩展；新增分类必须同时在本节登记，并写明它的状态变化规则。
- 改动**正式部署到服务器**且维护者要求更新 `README.md` 时，每次部署开一条 `[更新日志]`。标题用 `[更新日志]（YYYY-MM-DD）更新`，日期取实际部署日，日志写完后关闭。
  - 记录实际部署日期、正式服部署的提交 SHA，以及本次更新的数据包、模组或资源包的文件名或版本。
  - 按数据包 / 模组 / 资源包分组，写清本次上线的改动、关键数值、对应 Issue 和提交。同一批上线的 Issue 记在同一条日志里。
  - 记录实际执行的重载或重启操作，以及部署后的验证结果。
- 新的更新日志创建后立即置顶，并关闭上一份更新日志；保持有且只有一份置顶的更新日志，直到下一份发布。
- `README.md` 只记录**上一次正式更新之后**的新内容，旧功能说明指向 `CHANGELOG.md` 和数据包说明。更新 README 时同步修改标题日期、安装表版本号与文件清单，避免把已过时的功能手册继续留在文档里。
- 标题示例：`[bug] 烟雾弹落地后不放烟`、`[更新] 击杀播报迁移到服务端模组`、`[想法] 增加比赛回放`、`[建议] 补充模组源码`。
- `[建议]` 不要求建 Issue 的人自己实现；写清建议内容与理由即可，由对方决定是否采纳。需要具体到文件或函数，避免“优化一下”这种无法执行的措辞。

- 打回的 Issue 按顺序处理：先在评论区补充打回理由，写清依据或复现结论；再把标题分类改为 `[已驳回]`；然后移除原有标签，按原因改用 `invalid`、`wontfix` 或 `duplicate`；最后把状态设为 Not planned（重复用 Duplicate）并关闭。
- 改标题用 `gh issue edit <编号> --title "..."`，不要关掉重开。
- 正文必须包含：现象或目标、影响的文件或系统（数据包 / 模组 / 资源包）、复现步骤（bug）、期望结果、已知的数值参数（例如引信 tick、初速、伤害）
- 建好后用 `gh issue list` 确认编号，后续所有提交都要引用它。

```bash
gh issue create --title "[bug] 烟雾弹落地后不放烟" --body-file issue.md --label bug
```

### 1.2 GitHub Issue 状态

标题前缀记录事项分类和验收结论。GitHub Issue 的 **Status** 字段记录当前进度，使用仓库原生状态。

| 状态 | 何时使用 |
| --- | --- |
| Backlog | 刚收到、待确认优先级、待补复现信息，或明确暂缓但仍需保留。 |
| Todo | 已决定要做，等待开工。可以先指定负责人。 |
| In progress | 已开始排查、实现或验证。尚未满足提审条件时可提交 Draft PR。遇到阻塞时在 Issue 说明缺什么、谁能补齐，暂停排期时移回 Backlog。 |
| In review | 普通 PR 已准备好审查，或改动已合入但仍在等最终验收和关单核对。若审查要求继续修改，转回 In progress。 |
| Done | 完成关单核对后，以 completed 关闭。代码类 Issue 须先合入 `master` 并核对 `CHANGELOG.md`。 |
| Not planned | 维护者明确决定不做时使用，关单前写明原因。后续重新考虑时重开并按实际进展选择开放状态。 |
| Duplicate | 已确认有另一条 Issue 跟踪同一问题。补充本条独有的证据，再选择原 Issue 并以重复关闭。 |

- GitHub 可能在分派负责人或关联 PR 时自动调整状态。每次实际开工、转审、返工或延期后核对状态。已认领但尚未开工的事项放在 Todo。
- 需要在合并后验收或继续跟踪的 Issue，用 `Refs #编号` 在 PR 正文中引用，并在 Issue 留下 PR 链接。GitHub 的关单关键词和 Development 关联都可能在合并默认分支时自动关单。对仍需验收的 Issue，手动设置 In review。
- Done、Not planned、Duplicate 是关闭状态，选择它们会关闭 Issue。待现场复测或修复只覆盖部分情况时，保留开放状态并写明尚未验证的场景。历史 Issue 缺少状态时，在下次实际处理时按进度补上。

参见 [GitHub Issue 状态](https://docs.github.com/en/issues/tracking-your-work-with-issues/learning-about-issues/about-issue-statuses) 和 [GitHub PR 关联与自动关单](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/linking-a-pull-request-to-an-issue)。

### 1.3 GitHub Issue 标签

创建 Issue 时从仓库已有的 Labels 里选符合内容的标签。标签用于筛选，标题前缀和 Status 仍按第 1.1、1.2 节填写。

| 标签 | 何时使用 |
| --- | --- |
| `bug` | 已观察到异常行为，仍可继续补充复现信息。 |
| `enhancement` | 新功能、游戏规则调整或对已有功能的改进。 |
| `documentation` | 修改 README、工作守则或其他文档。 |
| `question` | 主要目的是询问用法或确认规则。 |
| `accessibility` | 涉及无障碍使用，例如阅读、听觉或操作障碍。 |
| `good first issue` | 范围明确、适合新协作者上手。 |
| `help wanted` | 需要协作者提供额外帮助。 |
| `invalid` | 经核实，报告的前提有误或事项不适用。 |
| `duplicate` | 已确认与另一条 Issue 重复。 |
| `wontfix` | 维护者明确决定不修复或不采纳。 |

- 按内容选择主标签，确有需要时可以加其他适用标签。确认重复时关联原 Issue。决定不再计划处理时写明原因。两种情况均按第 1.2 节设置关闭状态。
- 网页建单时检查模板预填的 Labels。命令行建单时用 `--label <标签>`，补标签用 `gh issue edit <编号> --add-label <标签>`。建单后用 `gh issue list --json number,title,labels` 核对编号和标签。

## 2. 认领：明确谁做

- 谁决定做，就在 Issue 里 `@` 自己并留下认领评论，然后把自己设为 assignee。
- 命令：

```bash
gh issue comment <编号> --body "认领，我来做。预计改动：数据包 smoke.json / GrenadeManager"
gh issue edit <编号> --add-assignee <github账号>
```

- 一个 Issue 同时只由一个人做。需要别人接手时，在 Issue 里说明并改 assignee，不要两个人同时改同一个文件。
- 维护者可以指定负责人；被指定的人在 Issue 里回复确认后再动手。开工后确认状态为 In progress。

## 3. 开发与本地验证

- 从 `master` 拉分支：`git switch -c fix/<issue编号>-<短描述>`
- 数据包在测试服用 `/reload` 检查，模组用 `gradle build` 构建并在测试服加载，资源包用客户端 F3+T 验证。按 Issue 的复现步骤验证行为，记录测试环境、结果和未覆盖场景。
- 在 Issue 或 PR 中分别记录构建、加载和实机回归的结果。涉及联动的数据包、JAR 或资源包，注明一起更新的文件及重载或重启步骤。
- 正式服部署由维护者安排。合并与测试服验证的结果应分别记录，正式服部署完成后再记录部署结果。
- 验证结果（通过 / 失败原因）写回 Issue，不要只在本地口头确认。

## 4. 推送前：先检查仓库是否已同步

用 Git 发布工作分支前按下面的顺序同步：

```bash
git fetch origin
git log --oneline HEAD..origin/master     # 远端有没有新提交
git rebase origin/master                  # 有就先变基
```

- 如果出现冲突，停下来在 Issue 里说明冲突文件，不要强推。
- 变基后再跑一次 `git diff --stat origin/master` 确认只包含本次 Issue 相关的文件。
- Git 传输不可用时，可以用 GitHub API 读取当前 `master` 的提交，核对工作分支的基线，并基于该提交发布只含本 Issue 改动的工作分支。合并前再次核对远端基线和 PR 内容，合并后核对远端文件与验证版本。基线变化时先更新并重新核对差异。
- 工作分支通过 PR 合入 `master`，由维护者合并或明确授权合并。禁止直接推送或强推 `master`。

## 5. 推送：提交信息引用 Issue

- 提交标题：`[分类] <描述> (refs #<编号>)`，分类与 Issue 一致
- 正文写清：改了哪些文件、关键数值、验证方式
- 推送后开 PR，按第 1.2 节在正文引用 Issue，并在对应 Issue 回一条变更说明。Draft PR 保持 In progress，准备好审查时转为 In review。

## 6. 推送后：发布本次修改内容

在对应 Issue 下回复，至少包含：

1. 提交哈希与分支
2. 变更文件清单（分组：数据包 / 模组 / 资源包）
3. 关键参数变化（如引信 50→30 tick、初速 1.85→2.0）
4. 已完成的构建、加载与实机验证，及未验证场景
5. 待执行的部署步骤，包括需要一起更新的文件及重载或重启方式

模板：

```markdown
已推送 `<hash>`。
- 数据包：`grenade/flash.json`（fuse 50→30）
- 模组：无
- 资源包：无
验证：本地服务器 /reload 后扔闪光，1.5 秒爆炸。
需要你做：服务器拉取数据包并 /reload。
```

## 7. 文件归属，避免冲突

- 数据包参数（`data/cs2/grenade/*.json`、`shop/*.json`）与模组代码（`cs2grenade`、`cs2shop` 的 java 源码）尽量由不同人负责同一时间只改一处。
- 同一文件中不要两人并行修改；需要并行时先拆 Issue。
- 第三方模组 jar 不纳入仓库，只保留本仓库维护的 `cs2grenade`、`cs2shop`、`cs2footsteps` 与 `cs2fairplay` JAR。

## 7.1 数据包目录与 zip

- `数据包/cs2_bomb_datapack/` 目录是唯一源；`数据包/cs2_bomb_datapack.zip` 只是打包产物，不单独维护
- 改动目录时，必须同一次提交里重新打包 zip，保证两者内容一致
- 只提交 zip、不提交目录的改动视为无效，需要补回目录
- 合并前可解压 zip 与目录比对，没有差异才算对齐

## 8. 同步方向

- 以本仓库 `master` 为准。服务器上的运行版本应与 `master` 一致；不一致时先确认以哪边为准，再执行同步。
- 仓库自带 `sync.ps1`（Windows）用于把服务器上的数据包 / jar / 资源包复制进仓库并提交。请在工作分支执行，默认只提交，使用 `-Push` 时会推送当前分支：

```powershell
.\sync.ps1 -Title "sync: ..." -Body "数据包：...；模组：..."        # 只提交
.\sync.ps1 -Title "sync: ..." -Push                              # 提交并推送
```

## 9. AI 代理必须遵守的硬性约束

- 没有 Issue 不开工；没有认领不改文件。
- 发布与合并前按第 4 节核对远端基线和改动范围，并在回复中报告结果。
- 推送后必须按第 6 节发布变更内容。
- 不确定谁负责、或涉及覆盖他人改动时，停下来询问，不要自行决定。

## 10. 同步检查清单

每次拉取或合并前后，按下面顺序过一遍，别只看 open issue：

```bash
git fetch origin
git log --oneline HEAD..origin/master          # 远端有没有新提交
gh issue list --state open --limit 30          # 待办
gh issue list --state closed --limit 10        # 最近关掉的，确认自己没漏看结论
git log --oneline -20 --format='%h %s'         # 最近提交，和 CHANGELOG 对得上
```

- 完成关单前，在关闭评论中记录关联 PR、验证结果和未覆盖场景。仍有未覆盖场景时，由维护者确认是否可以关闭。完成核对后按第 1.1 节更新标题，再以 completed 关闭为 Done。
- 每条 Issue 的变更随 PR 合入 `master` 时，在 `CHANGELOG.md` 按合并日期登记一次，格式为 `- YYYY-MM-DD <类型> <一句话> (refs #N)`。关闭 Issue 时核对已有条目。
- 同步时先读 `CHANGELOG.md` 最新几行，能快速知道上一轮改了什么，不依赖 issue 是否还开着
