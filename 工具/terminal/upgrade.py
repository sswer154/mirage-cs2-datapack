"""Verified WorldEdit replacement selections for unmodified Terminal 2.1 terrain."""

import hashlib

import numpy as np
from build import read_schem
from upgrade_boxes import BASE, BOXES
from world import ANCHOR, D, HIGH, LOW, W


def slices(box):
    x, y, z, u, v, w = box
    return np.s_[y - LOW:v - LOW + 1, z:w + 1, x:u + 1]


def verify_selections(signs):
    # A changed sign can keep its block state. The 2.1 schematic has no
    # text, so verify the labels outside the selections separately.
    remaining = dict(signs)
    for i, box in enumerate(BOXES):
        x, y, z, u, v, w = box
        if not (0 <= x <= u < W and LOW <= y <= v <= HIGH and 0 <= z <= w < D):
            raise ValueError(("升级选区越界", box))
        if (u - x + 1) * (v - y + 1) * (w - z + 1) > 55_000:
            raise ValueError(("请拆分升级选区", box))
        for other in BOXES[:i]:
            if all(max(box[j], other[j]) <= min(box[j + 3], other[j + 3]) for j in range(3)):
                raise ValueError(("升级选区重叠", other, box))
        for p in signs:
            if all(box[j] <= p[j] <= box[j + 3] for j in range(3)):
                remaining.pop(p)
    outside = {(500, 67, 228): "EP02",
               (742, 67, 398): "EP09", (875, 67, 398): "EP10"}
    if remaining != {p: ["", label, "配电箱", ""] for p, label in outside.items()}:
        raise ValueError("升级选区外的标牌发生变化，请重新测量")


def replacements(previous, volume, palette, offset, signs):
    verify_selections(signs)
    if hashlib.sha256(previous.read_bytes()).hexdigest() != BASE:
        raise ValueError("需要原版终点站 2.1 整图。不能用其他版本或分片作为升级基线")
    prior, states, anchor = read_schem(previous)
    if prior.shape != volume.shape or anchor != offset:
        raise ValueError("旧版地图尺寸或锚点不符")
    ids = {name: i for i, name in enumerate(palette)}
    convert = np.array([ids.get(s, len(palette)) for s in states], np.uint16)
    changed = np.empty(volume.shape, dtype=bool)
    for y in range(len(volume)):
        changed[y] = convert[prior[y]] != volume[y]
    different = int(changed.sum())
    for box in BOXES:
        region = slices(box)
        if not changed[region].any():
            raise ValueError(("请复核升级选区", box))
        changed[region] = False
    if changed.any():
        raise ValueError(f"升级选区遗漏 {int(changed.sum())} 格，请重新测量")
    print(f"2.1 至 2.2 · 实际变化 {different:,} 格")
    return BOXES


def instructions(boxes, anchor):
    x, y, z = anchor
    delta = tuple(a - b for a, b in zip(anchor, ANCHOR))

    def position(ijk):
        return " ".join(str(a + b) for a, b in zip(ijk, delta))

    lines = [
        "终点站 · 原版 2.1 升级到 2.2",
        "仅用于入口未变的完整 2.1 地形。空白区域、其他版本与自建改图均不可直接使用。",
        "收局并停服，备份完整存档与模组。在备份副本施工，保留原有地图坐标和维度。",
        "下列选区含未变化的格子和空气。先确认没有需要保留的建筑、物品或容器。",
        "将全部 tp21to22_*.schem 放进 WorldEdit 的 schematics。不要混用整图或 tp22 分片。",
        f"/execute in minecraft:overworld run tp @s {x + .5} {y} {z + .5} 90 0",
        "保持创造飞行和同一脚位。先预览并核对两角，再粘贴。不要旋转、镜像、忽略空气或使用 -o。",
        "逐片操作。等服务器响应恢复后再处理下一片，禁止把整份清单一次粘贴进控制台。",
    ]
    for n, box in enumerate(boxes, 1):
        lines.extend([
            "", f"{n:02d}/{len(boxes)}　{position(box[:3])} 至 {position(box[3:])}",
            f"//schem load tp21to22_{n:02d}", "//paste -n", "//size", "//paste",
        ])
    lines.extend([
        "", "/save-all flush",
        "等保存完成并停服。跨区块粘贴可能留下旧光照。保留备份，以下两行为系统命令。",
        "在仓库的 工具 目录或独立升级包的 tools 目录打开终端。需要 Python 3.10 或更新版本。",
        "将示例路径换成实际路径。先检查，通过后再生成完整副本。输出目录须不存在，且在源世界之外。",
        f'python -B terminal/relight.py "D:/Mirage/world" --anchor {x} {y} {z}',
        f'python -B terminal/relight.py "D:/Mirage/world" --anchor {x} {y} {z} --out "D:/Mirage/world-2.2"',
        "只在新副本中换入 2.2 地形配套的主包和终点站坐标包，同步更新双端模组。",
        "确认 level-name 指向新副本，重启测试服。区块载入时重算光照。检查以下两项及军械库照明。",
        "/datapack list enabled", "/cs2terminal admin check",
    ])
    return "\n".join(lines) + "\n"
