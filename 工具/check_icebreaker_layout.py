"""Check ship-local landmarks and stage ownership, including the original, unconverted V3 hull."""
import argparse
from collections import Counter
import json
from pathlib import Path

from check_icebreaker_gates import read_schematic, lookup

ROOT = Path(__file__).resolve().parents[1] / "数据包/cs2_bomb_datapack/data/cs2/icebreaker"


def read(name):
    return json.loads((ROOT / (name + ".json")).read_text(encoding="utf-8-sig"))


def check(doc):
    layout = read("stage_layout")
    data = read("raid_v3")
    events = read("encounters")
    anchors = {tuple(a["at"]): a["block"].removeprefix("minecraft:") for a in layout["anchors"]}
    actual = lookup(doc, (0, 55, 0), set(anchors))
    for pos, block in anchors.items():
        found = actual[pos].split("[")[0].removeprefix("minecraft:")
        if found != block:
            raise ValueError(f"地标 {pos} 需要 {block}，现场为 {found}")
    sites = {}

    def add(pos, group):
        p = tuple(pos)
        x, y, z = p
        if p in sites or p in anchors:
            raise ValueError(f"{group} 重复登记 {p}")
        if not (-32 <= x < 32 and 55 <= y <= 111 and -144 <= z < 144):
            raise ValueError(f"{group} 越出船体 {p}")
        if z == 7 and 68 <= y <= 70 and x in (-17, -16, 16, 17):
            raise ValueError(f"{group} 与取消的 B1 外门重叠 {p}")
        sites[p] = group

    for g in data["gates"]:
        styles = layout["gates"][g["id"]]
        faces = g.get("faces") or [g["face"]]
        if len(styles) != len(faces):
            raise ValueError(g["id"] + " 门面数量不符")
        for entry in g["blocks"]:
            add(entry["block"], "门禁")
    for x in (10, 11):
        for y in (80, 81):
            add((x, y, 36), "D117")
    for key, station in data["interactions"].items():
        blocks = station.get("blocks") or [station["block"]]
        if len(blocks) != len(layout["stations"][key]):
            raise ValueError(key + " 设施数量不符")
        for pos in blocks:
            add(pos, "主线设施")
    if layout["eventFixtures"] and events["enabled"] and events["events"]:
        for pos in [events["relay"], *events["breakers"]]:
            add(pos, "支线设施")
    for cache in data["loot"]:
        add(cache["block"], "物资桶")
    if any(tuple(p) in sites for p in events["lamps"]):
        raise ValueError("停电灯与布置重叠")
    print("通过", len(anchors), "处地标", dict(Counter(sites.values())), "共", len(sites), "格")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("schematic", type=Path)
    args = parser.parse_args()
    check(read_schematic(args.schematic))
