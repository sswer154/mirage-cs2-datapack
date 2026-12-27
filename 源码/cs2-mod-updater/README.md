# CS2 模组更新器（cs2-mod-updater）

独立零依赖 Windows 客户端模组与资源包更新器（C# WinForms，目标 `.NET Framework 4.x`，Win10 / Win11 系统自带，无需安装 Git / Python / .NET 8）。

## 功能特点

- 直接读取 `sswer154/mirage-cs2-datapack`（`master` 分支）的 `模组/mods/客户端模组` 与 `资源包`（可选）
- 打开时异步拉取并排版显示仓库根目录 `更新公告.md`（走当前所选镜像线路，支持手动刷新）
- 支持更新器自更新：启动及点击右上角「检查更新器」时拉取 `更新器/updater-version.json` 比对校验，下载新版并校验 PE 头、SHA-256 与 Git Blob SHA-1 后自动替换并重启
- 基于 Git Blob SHA-1 进行真增量同步：未变动文件直接跳过
- 逐目录暂存并校验所有下载，替换失败时回退。成功替换的旧文件保存在该目录的 `.cs2-backup-*`，后缀为 `.bak`
- 保留 `.sync-manifest.txt` / `.sync-manifest-rp.txt`，模组清理要求全部 ID 属于受管范围，遇到混合包会提示冲突并停止
- 首次运行时自动读取 `META-INF/neoforge.mods.toml` 的 `modId`，清理同 `modId` 的旧版冲突 JAR
- 支持 GitHub 直连、`ghfast.top`、`gh-proxy.com` 与自定义镜像前缀，自动继承系统代理

## 1.3.1 分阶段发布

1. 在正式分支单独发布本目录源码、`更新器/` 下的 EXE、版本清单、使用说明及根目录升级公告。保持现有客户端模组目录与文件不变。确认旧客户端能自更新且新版可同步旧清单。
2. 玩家先升级到 1.3.1，再同步合包。旧版无法远程强制升级，若跳过这一步可能遇到重复模组。确认服务器部署后再切换模组。保留 `模组/mods/客户端模组` 路径。
3. 双端移出独立 `cs2-team-radar`、`cs2coopmodels`、`cs2scorchwing` 及旧版同名模组，客户端安装 FairPlay、AI、PvE 和 Footsteps。服务端另用 cs2server 替代独立 cs2shop、cs2grenade、cs2taczcompat，不装 Footsteps。混合包须人工拆分或移出后再同步。
4. 回退时先关闭游戏，移出本次新增的 JAR，再恢复对应备份并去掉 `.bak` 后缀。不要同时保留两套模组。

## 编译方式

在 Windows PowerShell 中运行：

```powershell
.\build.ps1
```

输出文件：`bin\CS2模组更新器.exe`。

## 命令行调试参数

- `--self-test`：运行离线自测（SHA-1、镜像 URL、TOML 解析、目录识别、冲突清理）
- `--check "<游戏版本目录>"`：无界面只读检查远端与本地差异
