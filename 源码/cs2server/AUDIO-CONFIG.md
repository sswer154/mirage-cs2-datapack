# 投掷物音效配置

服务端启动时生成 `config/cs2/cs2grenade-audio.json`。修改后由管理员或控制台执行 `/cs2grenade audio reload`。配置模板随 CS2 Grenade JAR 分发。

`profiles` 定义全局音频参数。`types` 按数据包投掷物 ID 覆盖同名音效。下面的配置将高爆传播距离设为 100 格，并为碰炸手雷设置单独的分档。

```json
{
  "profiles": {
    "he": { "range": 100 },
    "smoke_hiss": { "range": 18, "gain": 0.8 },
    "flash_ring": { "enabled": false }
  },
  "types": {
    "cs2:he_impact": { "impact": { "range": 64, "near": 16, "far": 36, "transition": 6 } }
  }
}
```

| 字段 | 含义 |
| --- | --- |
| `range` | 最大传播距离，单位为格，范围 1–512 |
| `near` 和 `far` | 室外两段交叉淡化的中心。室内素材使用近、中两档，只使用第一段 |
| `transition` | 同时设置两段交叉淡化的宽度。也可用 `near_transition` 和 `far_transition` 分别覆盖。宽度设为 0 时按边界直接切档 |
| `gain` | 独立音量倍率，默认 1，范围 0–2 |
| `enabled` | 启用该类音效，默认开启 |

`he`、`impact` 和 `flash` 有距离层素材。`fire`、`bounce_light`、`bounce_heavy`、`smoke_hiss`、`smoke_end`、`draw`、`pin` 和 `fuse` 使用各自单一素材或现有随机差分，并按配置衰减。`flash_ring` 是被闪玩家独享的耳鸣，使用 `gain` 和 `enabled`。烟雾续播在声音配置变化后按新参数重建。

原版 `grenadeBlendOptions` 的两段交叉淡化区间是 10–30 和 60–200。按对应音库的 Rolloff（高爆 `grenadeBank` 1000、碰炸参考 `grenadeBank_v40` 600、闪光 `zarya` 300）等比缩放到配置的最大距离。高爆默认最大距离为 200 格，淡化区间为 2–6 和 12–40 格。已存在的配置文件会保留原值。无效配置使用默认值，服务端日志会记录对应字段或段落。配置只进入音频路径，闪光遮罩、伤害、烟雾覆盖和 AI 感知继续读取原有玩法参数。

更新 CS2 Footsteps 客户端可使用服务端下发的声音范围和混音边界。旧客户端可继续接收普通声音封包，其最终听距仍受资源包音效定义限制。
