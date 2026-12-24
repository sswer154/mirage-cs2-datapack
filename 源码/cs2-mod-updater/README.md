# CS2 模组更新器（cs2-mod-updater）

独立零依赖 Windows 客户端模组与资源包更新器（C# WinForms，目标 `.NET Framework 4.x`，Win10 / Win11 系统自带，无需安装 Git / Python / .NET 8）。

## 功能特点

- 直接读取 `sswer154/mirage-cs2-datapack`（`master` 分支）的 `模组/mods/客户端模组` 与 `资源包`（可选）
- 打开时异步拉取并排版显示仓库根目录 `更新公告.md`（走当前所选镜像线路，支持手动刷新）
- 支持更新器自更新：启动及点击右上角「检查更新器」时拉取 `更新器/updater-version.json` 比对校验，下载新版并校验 PE 头、SHA-256 与 Git Blob SHA-1 后自动替换并重启
- 基于 Git Blob SHA-1 进行真增量同步：未变动文件直接跳过
- 先下载至 `.downloading` 临时文件并校验字节数与哈希，再原子替换
- 保留 `.sync-manifest.txt` / `.sync-manifest-rp.txt`，绝不误删玩家第三方模组或资源包
- 首次运行时自动读取 `META-INF/neoforge.mods.toml` 的 `modId`，清理同 `modId` 的旧版冲突 JAR
- 支持 GitHub 直连、`ghfast.top`、`gh-proxy.com` 与自定义镜像前缀，自动继承系统代理

## 编译方式

在 Windows PowerShell 中运行：

```powershell
.\build.ps1
```

输出文件：`bin\CS2模组更新器.exe`。

## 命令行调试参数

- `--self-test`：运行离线自测（SHA-1、镜像 URL、TOML 解析、目录识别、冲突清理）
- `--check "<游戏版本目录>"`：无界面只读检查远端与本地差异
