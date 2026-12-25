"""Generate a manual V3-Doors repair pack for one unrotated WorldEdit paste.

Use Python 3.9+ with the adjacent icebreaker_copper.json. X Y Z are the
coordinates of the pasted schematic origin, originally (0, 55, 0). Only
translations are supported. Back up the world first. As an operator in
the overworld run /function ice_copper:check, then ice_copper:apply.
Use ice_copper:undo to revert the groups recorded by that installation.
"""
import argparse
import hashlib
import io
import json
import re
from itertools import product
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

NS = "ice_copper"
PLAN = Path(__file__).with_name("icebreaker_copper.json")
# Validate the data before interpolating it into commands. Independent of line endings.
PLAN_HASH = "6a173f21f1ade3540581bceec8bc931b450344a2e3a53b3777ecb1bdccbfbccb"
LABELS = {
    "d092": "D092 轮机房西上门", "d093": "D093 轮机房东上门",
    "d167": "D167 二号密码西门", "d168": "D168 二号密码东门",
    "captain_west": "船长室", "return_east": "返程东门", "return_west": "返程西门",
    "code_1_east": "一号密码东门", "code_1_west": "一号密码西门",
    "stairs_east": "原二号密码门东梯", "stairs_west": "原二号密码门西梯",
}


def read_plan():
    plan = json.loads(PLAN.read_text(encoding="utf-8-sig"))
    digest = hashlib.sha256(json.dumps(plan, sort_keys=True).encode()).hexdigest()
    if digest != PLAN_HASH:
        raise ValueError("原图门位数据不符。请使用随脚本提供的 icebreaker_copper.json。")

    def blocks(rows, state="state"):
        return {tuple(row["offset"]): row[state] for row in rows}

    groups = {}
    for key, group in plan["groups"].items():
        cells = group["changes"]
        groups[key] = (blocks(cells, "before"), blocks(cells, "after"), blocks(group["support"]))
    return blocks(plan["anchors"]), groups


def flat(pos):
    return " ".join(map(str, pos))


def say(text, color="yellow"):
    payload = {"text": "[破冰船] " + text, "color": color}
    return "tellraw @s " + json.dumps(payload, ensure_ascii=False, separators=(",", ":"))


def door(face, hinge, half, opened):
    return (f"minecraft:waxed_copper_door[facing={face},half={half},"
            f"hinge={hinge},open={str(opened).lower()},powered=false]")


def compile_pack(anchor):
    if len(anchor) != 3 or any(type(v) is not int for v in anchor):
        raise ValueError("须提供粘贴原点的三个整坐标 X Y Z。")
    x, y, z = anchor
    # Bounds include the complete Sea schematic, not only its door positions.
    if y - 19 < -64 or y + 104 > 319 or max(abs(x), abs(z)) > 29999000:
        raise ValueError("该原点超出完整船体在主世界的可用范围。")
    anchors, groups = read_plan()
    funcs = {}
    chunks = {}
    loc = hashlib.sha256(str(tuple(anchor)).encode()).hexdigest()[:10]
    db = f"{NS}:v3_{loc}"

    def at(p):
        return tuple(a + b for a, b in zip(p, anchor))

    def xyz(p):
        return flat(at(p))

    def write(key, rows):
        if key in funcs:
            raise ValueError(f"重复函数 {key}")
        funcs[key] = "\n".join(rows) + "\n"

    def err(key, detail):
        write("error/" + key, [say(detail, "red"), "return fail"])
        return f"return run function {NS}:error/{key}"

    def match(cells):
        return " ".join(f"if block {xyz(p)} {s}" for p, s in cells.items())

    def probe(key, cells):
        write(key, ["execute " + match(cells) + " run return 1", "return 0"])

    def need(points):
        for p in points:
            a, b, c = at(p)
            chunks[a // 16, c // 16] = (a, b, c)

    def validate(name):
        return f"execute unless function {NS}:{name} run return fail"

    ready = [
        "execute unless entity @s[type=minecraft:player] run return fail",
        "execute unless dimension minecraft:overworld run " + err("dimension", "请在主世界执行。"),
        "execute if entity @a[tag=cs2_icebreaker] run " + err("active", "破冰船对局尚未结束。请先结算、确认所有队员完成恢复。"),
        "execute if entity @a[tag=cs2_raid_member] run " + err("lobby", "破冰船小队仍有成员。请先离队。"),
    ]
    need(anchors)
    conditions, eligible, final, reverse_check, restored = [], [], [], [], []
    for key, (old, new, support) in groups.items():
        need(old)
        need(support)
        p0 = min(old)
        detail = f"{LABELS[key]} ({xyz(p0)})"
        conflict = err("block_" + key, detail + " 与原图和目标状态均不符。请检查门、门楣或地面，先不要覆盖。")
        reverse = err("undo_" + key, detail + " 在更新后已改变。为保护现场，本次不回退，请先复核门扇或从备份恢复。")
        failed = err("verify_" + key, detail + " 写入后校验未通过。记录已保留，请先检查现场和备份。")
        probe("support/" + key, support)
        probe("old/" + key, old)
        probe("new/" + key, new)
        branch = [f"execute if function {NS}:old/{key} run return 1",
                  f"execute if function {NS}:new/{key} run return 1"]
        if key in ("d092", "d093"):
            # Manual engine doors may have another hinge, opening state or facing.
            # Require two intact leaves, both halves of each in agreement.
            for j, (a, b, c) in enumerate(p for p in new if p[1] == p0[1]):
                options = []
                for face, hinge, opened in product(("north", "south"), ("left", "right"), (False, True)):
                    pair = {(a, b+i, c): door(face, hinge, h, opened)
                            for i, h in enumerate(("lower", "upper"))}
                    options.append("execute " + match(pair) + " run return 1")
                write(f"custom/{key}_{j}", options + ["return 0"])
            branch.append(f"execute if function {NS}:custom/{key}_0 if function {NS}:custom/{key}_1 run return 1")
        write("supported/" + key, branch + ["return 0"])
        conditions.append(f"execute unless function {NS}:support/{key} run " + conflict)
        eligible.append(f"execute unless function {NS}:supported/{key} run " + conflict)

        # Do not close a door on an entity during installation or rollback.
        corner = tuple(min(p[i] for p in old) for i in range(3))
        u, v, w = (max(p[i] for p in old) - corner[i] for i in range(3))
        a, b, c = at(corner)
        occupied = err("occupied_" + key, detail + " 被实体占用，移开后再试。")
        conditions.append(f"execute if entity @e[x={a},y={b},z={c},dx={u},dy={v},dz={w}] run " + occupied)
        mark = f"execute if data storage {db} journal.{key}"
        reverse_check.append(f"{mark} unless function {NS}:new/{key} unless function {NS}:old/{key} run " + reverse)
        final.append(f"{mark} unless function {NS}:new/{key} run " + failed)
        restored.append(f"{mark} unless function {NS}:old/{key} run " + failed)

    for (cx, cz), p in sorted(chunks.items()):
        error = err(f"chunk_{cx}_{cz}", f"区块 ({cx}, {cz}) 未加载。请靠近船中部、等区块加载后再检查。")
        ready.append(f"execute unless loaded {flat(p)} run " + error)
    for i, (p, s) in enumerate(anchors.items()):
        error = err(f"anchor_{i}", f"定位点不符，请确认粘贴原点 {flat(anchor)} 及未旋转的原图，再检查 {xyz(p)}。")
        ready.append(f"execute unless block {xyz(p)} {s} run " + error)
    write("ready", ready + conditions + ["return 1"])
    checked = say(f"定位与各门位检查通过。原点 {flat(anchor)}。检查不会改动方块。", "green")
    write("check", [validate("ready")] + eligible + [checked, "return 1"])

    def setblocks(key, undo):
        old, new, _ = groups[key]
        before, after = (new, old) if undo else (old, new)
        prefix = f"execute if data storage {db} journal.{key}"
        rows = []
        # Detach native pairs before swapping door types. Minecraft merges
        # the state of an existing opposite half when placing a door.
        for p, s in before.items():
            if "_door[" in s and "half=lower" in s and "_door[" in after[p]:
                a, b, c = p
                for h in (0, 1):
                    pos = xyz((a, b + h, c))
                    rows.append(f"{prefix} unless block {pos} minecraft:air run setblock {pos} minecraft:air replace")
        for p, s in after.items():
            pos = xyz(p)
            rows.append(f"{prefix} unless block {pos} {s} run setblock {pos} {s} replace")
        return rows

    # Journal only groups still in their old state, before the first block write.
    exists = err("exists", "已有改门记录。请先核对现场，重复执行不会覆盖原记录。")
    apply = [validate("check"), f"execute if data storage {db} journal run " + exists,
             f"data remove storage {db} pending"]
    for key in groups:
        apply.append(f"execute if function {NS}:old/{key} run data modify storage {db} pending.{key} set value 1b")
    write("done", [say("已符合目标，未更改方块。", "green"), "return 1"])
    apply.extend([
        f"execute unless data storage {db} pending run return run function {NS}:done",
        f"data modify storage {db} journal set from storage {db} pending",
        f"execute unless data storage {db} journal run " + err("journal", "写入改门记录失败，未更改地图。"),
        f"data remove storage {db} pending",
    ])
    for key in groups:
        apply.extend(setblocks(key, False))
    done = say("门位更新并复核完成。仅回退本次改过的门请执行 /function ice_copper:undo。", "green")
    write("apply", apply + final + [done, "return 1"])

    missing = err("none", "没有本定位点的改门记录，未更改方块。")
    undo = [validate("ready"), f"execute unless data storage {db} journal run " + missing] + reverse_check
    for key in reversed(groups):
        undo.extend(setblocks(key, True))
    done = say("本次改过的门位已复原，原已装好的门保持不变。", "green")
    write("undo", undo + restored + [f"data remove storage {db} journal", done, "return 1"])

    for key, text in funcs.items():
        if "setblock " in text and key not in ("apply", "undo"):
            raise ValueError(f"只读函数发生写入 {key}")
        for target in re.findall("function " + NS + r":([a-z0-9_./-]+)", text):
            if target not in funcs:
                raise ValueError(f"函数 {key} 缺少依赖 {target}")
    return funcs


def generate(anchor, output):
    output = Path(output)
    if output.suffix.lower() != ".zip":
        raise ValueError("--output 需要 .zip 文件名。")
    funcs = compile_pack(anchor)
    meta = {"pack": {"pack_format": 48, "description": f"破冰船 · 原点 {flat(anchor)} · 仅手动改门"}}
    data = io.BytesIO()
    with ZipFile(data, "w") as pack:
        pack.writestr(ZipInfo("pack.mcmeta"), json.dumps(meta, ensure_ascii=False), ZIP_DEFLATED)
        for key, text in sorted(funcs.items()):
            info = ZipInfo(f"data/{NS}/function/{key}.mcfunction")
            pack.writestr(info, text, ZIP_DEFLATED)
    # Use exclusive creation even if another process starts at the same time.
    with output.open("xb") as target:
        target.write(data.getbuffer())
    return len(funcs)


def main():
    parser = argparse.ArgumentParser(description="为未旋转的破冰船 V3-Doors 粘贴副本生成手动改门数据包。")
    for axis in "xyz":
        parser.add_argument(axis, type=int, help=f"粘贴原点的 {axis.upper()} 坐标")
    parser.add_argument("--output", type=Path, default=Path("Icebreaker-Door-Patch.zip"),
                        help="输出 ZIP 路径，禁止覆盖已有文件。")
    args = parser.parse_args()
    try:
        count = generate((args.x, args.y, args.z), args.output)
    except FileExistsError:
        parser.error(f"{args.output} 已存在，请用 --output 指定新文件名。")
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    print(f"{args.output} 已生成，包含 {count} 个函数。先备份，再在主世界执行 /function ice_copper:check。")


if __name__ == "__main__":
    main()
