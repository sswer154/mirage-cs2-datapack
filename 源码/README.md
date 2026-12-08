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
