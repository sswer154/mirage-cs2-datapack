# CS2 模组安装与配置

替换模组时，先停止服务器，再把服务端对应的 JAR 放入 `mods/`，移除同名旧版。客户端按服务器的模组清单替换本地所需 JAR。启动后可在日志中查看配置迁移或备份结果。

| 模组 | `config/cs2/` 下的配置文件 |
| --- | --- |
| CS2 AI | `cs2ai-common.toml` |
| CS2 Fair Play | `cs2fairplay-common.toml`、`cs2fairplay-footsteps.json`、`cs2fairplay-lag-compensation.json`、`cs2fairplay-match-review.json`、`cs2fairplay-visibility.json`、`cs2fairplay-mod-admission.json` |
| CS2 Shop | `cs2shop-common.toml`、`cs2map-whitelist.json` |
| CS2 Grenade | `cs2grenade-common.toml`、`cs2grenade-audio.json` |
| CS2 TaCZ Compat | `cs2taczcompat-network.json` |

从旧版升级时，启动程序会把旧配置移入 `config/cs2/`。若两处已有同名文件，优先加载子目录中的版本，并在 `config/` 保留旧版的 `<原文件名>.legacy.bak`。遇到重名备份时自动加序号。已有备份和存档中的 `serverconfig/cs2/maps.json` 继续使用原位置。

新装可在首次启动前把现有配置放进 `config/cs2/`。回滚到旧版时，停止服务器，把需要沿用的配置复制回 `config/` 原路径，然后再启动旧版模组。

地图编辑白名单改完后可执行 `/cs2map whitelist reload`。[手雷音效配置和重载命令](cs2grenade/AUDIO-CONFIG.md)

## 开发构建与发布校验

使用 Python 3.11 或以上版本，在仓库根目录执行下列命令。工作区检查要保留仓库的原始行尾，Windows 新检出时建议使用 `core.autocrlf=false`。按提交复核时直接读取 Git 对象，不受本机行尾和未提交修改影响。

```powershell
python -X utf8 工具/release_manifest.py
python -X utf8 工具/test_release_manifest.py
python -X utf8 工具/check_challenge_shop.py --artifacts
python -X utf8 工具/release_manifest.py --ref HEAD --check-readme --manifest ../mirage-release.json
```

最后一条命令把目标提交的双端安装路径、版本、大小、SHA-256 和固定下载链接输出到仓库外。正式发布时将 `HEAD` 换成实际部署提交，随更新日志归档清单。检查器对照目标提交中各模组的 Gradle 与 NeoForge 元数据，检查安装端、重复 JAR、双端一致性和数据包逐文件内容，并校验资源包可读取。

`--check-readme` 单独按首页链接中的正式部署提交验证安装表。浅克隆需事先取得那个提交的本地 Git 对象。开发分支前进时首页继续使用正式基线，正式推包时再以新部署清单生成链接。脚本只读取本地文件和提交，不发布或部署。`sync.ps1` 在暂存前自动检查工作区安装文件，校验失败时保留同步结果供排查。

`cs2fairplay`、`cs2ai` 和 `cs2shop` 的本次版本需要一起替换。死斗、爆破、合作挑战与破冰船在首次改动物品前检查快照。恢复失败应保留记录，检查游戏版本和依赖后重试。旧记录缺少的光标、合成栏或隐藏格信息无法事后补录。
