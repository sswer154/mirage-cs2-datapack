"""Rebuild the Metro Zero schematic and audit the committed campaign in isolation."""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
from campaign import make, pretty
from layout import plan
from metro_schem import read_schem

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MAP = ROOT / "地图/0号封锁线"
HUNT = ROOT / "数据包/cs2_bomb_datapack/data/cs2/hunt/maps"
SCHEM = "MetroZero-1.21.1.schem"
POINTS = "MetroZero-施工坐标.json"


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def rebuild(output, verify):
    def run(script, *args):
        subprocess.run([sys.executable, "-B", HERE / script, *args], cwd=output, check=True)

    (output / POINTS).write_text(
        json.dumps(plan, ensure_ascii=False, indent=2) + "\n", encoding="utf8", newline="\n"
    )
    campaign = make(read(HUNT / "whitebox_test.json"))
    (output / "metro_zero.json").write_text(pretty(campaign), encoding="utf8", newline="\n")
    run("metro_blocks.py", "--detail")
    target = output / SCHEM
    (output / "metro03.schem").replace(target)
    if verify:
        if read(MAP / POINTS) != plan:
            raise ValueError("点位表与地图源码不一致")
        if campaign != read(HUNT / "metro_zero.json"):
            raise ValueError("战役数据与地图源码不一致")
        before, pal, offset = read_schem(MAP / SCHEM)
        rebuilt, expected, off = read_schem(target)
        if list(pal) != list(expected) or tuple(offset) != tuple(off) or not np.array_equal(before, rebuilt):
            raise ValueError("投影内容、原点或方块表有差异")
        target = MAP / SCHEM
    run("make_plan.py", POINTS, "--out", "checks.json")
    run("walkcheck.py", "metro03.npz", "checks.json", "--schem", target, "--out", "walk.json")
    run("trace_guides.py", "metro03.npz", POINTS, "--schem", target, "--out", "guides.json")
    run("route_geometry.py", HUNT / "metro_zero.json" if verify else output / "metro_zero.json")
    r = read(output / "walk.json")
    if r["passed"] != r["total"] or r["failures"] or read(output / "light.json")["dark"]:
        raise ValueError("路线或照明检查失败")
    print("Metro Zero OK", r["passed"], "navigation checks,", len(campaign["stages"]), "stages.")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--out", type=Path, help="在新目录中保留生成物和验收记录")
    cli.add_argument("--generate", action="store_true", help="仅验收新输出，不与仓库成品比较")
    a = cli.parse_args()
    if not __debug__:
        cli.error("检查工具需要启用断言，请移除 -O")
    if a.generate and not a.out:
        cli.error("--generate 需要指定 --out")
    if a.out:
        a.out.mkdir(parents=True, exist_ok=False)
        rebuild(a.out.resolve(), not a.generate)
    else:
        with tempfile.TemporaryDirectory(prefix="metro_zero_") as path:
            rebuild(Path(path), True)


if __name__ == "__main__":
    main()
