"""Generate a translated, unrotated Icebreaker V3-Doors override datapack (Python 3.9+, stdlib only).

Usage:
    python relocate_icebreaker.py X Y Z [--patch-datapack path/to/cs2_bomb_datapack.zip]

Arguments:
    X Y Z   New WorldEdit paste anchor in minecraft:overworld (original anchor is 0 55 0).
            Stand at (X, Y, Z) in-game and run:
                //schem load Icebreaker-V3-Doors-Sea   (or Icebreaker-V3-Doors)
                //paste
            IMPORTANT: Never rotate the schematic (no //rotate), and never use -a (air must be pasted).
"""
from __future__ import annotations

import argparse
import copy
import json
import math
import zipfile
from pathlib import Path

ORIG_X, ORIG_Y, ORIG_Z = 0, 55, 0
# Hull horizontal bounds in original coordinates: X=[-32..31], Z=[-144..143]
HULL_MIN_X, HULL_MAX_X = -32, 31
HULL_MIN_Z, HULL_MAX_Z = -144, 143
# Vertical span of full sea schematic relative to anchor (0, 55, 0): Y in [36..159] -> [-19..+104]
SEA_REL_MIN_Y, SEA_REL_MAX_Y = -19, 104


def find_source_raid(script_dir: Path, explicit: str | None) -> Path:
    if explicit:
        p = Path(explicit)
        if not p.is_file():
            raise SystemExit(f"找不到指定的 raid_v3.json: {p}")
        return p
    candidates = [
        script_dir / "raid_v3.json",
        script_dir.parent / "数据包" / "cs2_bomb_datapack" / "data" / "cs2" / "icebreaker" / "raid_v3.json",
        script_dir / "数据包" / "cs2_bomb_datapack" / "data" / "cs2" / "icebreaker" / "raid_v3.json",
    ]
    for p in candidates:
        if p.is_file():
            return p
    raise SystemExit("同目录或仓库数据包目录未找到 raid_v3.json，请用 --source 指定路径。")


def shift_vec(v: list, dx: int, dy: int, dz: int) -> list:
    if len(v) != 3:
        raise ValueError(f"Expected 3-element coordinate, got {v}")
    return [v[0] + dx, v[1] + dy, v[2] + dz]


def shift_box(box: dict, dx: int, dy: int, dz: int) -> None:
    box["min"] = shift_vec(box["min"], dx, dy, dz)
    box["max"] = shift_vec(box["max"], dx, dy, dz)


def translate_raid(base: dict, new_x: int, new_y: int, new_z: int) -> dict:
    dx, dy, dz = new_x - ORIG_X, new_y - ORIG_Y, new_z - ORIG_Z
    if new_y + SEA_REL_MIN_Y < -64 or new_y + SEA_REL_MAX_Y > 319:
        raise SystemExit(
            f"目标 Y={new_y} 会导致船体/海域超出主世界高度 [-64..319]（建议 Y 取值 -40 .. 210，原版海面为 55）。"
        )
    if max(abs(new_x), abs(new_z)) > 29_990_000:
        raise SystemExit("目标水平坐标超出 Minecraft 世界边界。")

    data = copy.deepcopy(base)

    # 1. Spawn
    sp = data["spawn"]
    sp["feet"] = shift_vec(sp["feet"], dx, dy, dz)
    sp["pos"] = shift_vec(sp["pos"], dx, dy, dz)
    sp["party"] = [shift_vec(p, dx, dy, dz) for p in sp["party"]]

    # 2. Interactions
    for station in data["interactions"].values():
        if "block" in station:
            station["block"] = shift_vec(station["block"], dx, dy, dz)
        if "blocks" in station:
            station["blocks"] = [shift_vec(b, dx, dy, dz) for b in station["blocks"]]

    # 3. Bot zones & all spawns
    all_xs = [HULL_MIN_X + dx, HULL_MAX_X + dx]
    all_zs = [HULL_MIN_Z + dz, HULL_MAX_Z + dz]
    for zone in data["botZones"]:
        shift_box(zone["aabb"], dx, dy, dz)
        all_xs.extend([zone["aabb"]["min"][0], zone["aabb"]["max"][0]])
        all_zs.extend([zone["aabb"]["min"][2], zone["aabb"]["max"][2]])
        for s in zone["spawns"]:
            s["feet"] = shift_vec(s["feet"], dx, dy, dz)
            s["pos"] = shift_vec(s["pos"], dx, dy, dz)
        if "patrolPoints" in zone:
            zone["patrolPoints"] = [shift_vec(p, dx, dy, dz) for p in zone["patrolPoints"]]

    # 4. Loot caches
    for cache in data["loot"]:
        cache["feet"] = shift_vec(cache["feet"], dx, dy, dz)
        cache["block"] = shift_vec(cache["block"], dx, dy, dz)

    # 5. Extraction pad
    ex = data["extraction"]
    shift_box(ex["aabb"], dx, dy, dz)
    ex["center"] = shift_vec(ex["center"], dx, dy, dz)
    all_xs.extend([ex["aabb"]["min"][0], ex["aabb"]["max"][0]])
    all_zs.extend([ex["aabb"]["min"][2], ex["aabb"]["max"][2]])

    # 6. Checkpoints
    for cp in data["checkpoints"].values():
        cp["feet"] = shift_vec(cp["feet"], dx, dy, dz)

    # 7. Gates (faces, single face, buttons, dynamic blocks, optional approachBox)
    for gate in data["gates"]:
        if "face" in gate:
            shift_box(gate["face"], dx, dy, dz)
        if "faces" in gate:
            for face in gate["faces"]:
                shift_box(face, dx, dy, dz)
        if "interactBlock" in gate:
            gate["interactBlock"] = shift_vec(gate["interactBlock"], dx, dy, dz)
        if "interactBlocks" in gate:
            gate["interactBlocks"] = [shift_vec(b, dx, dy, dz) for b in gate["interactBlocks"]]
        if "approachBox" in gate:
            shift_box(gate["approachBox"], dx, dy, dz)
        for cell in gate["blocks"]:
            cell["block"] = shift_vec(cell["block"], dx, dy, dz)
            all_xs.append(cell["block"][0])
            all_zs.append(cell["block"][2])

    # 8. Recompute chunkTickets from exact shifted bounds (works even for non-multiple-of-16 offsets)
    data["chunkTickets"] = {
        "minChunkX": math.floor(min(all_xs) / 16),
        "maxChunkX": math.floor(max(all_xs) / 16),
        "minChunkZ": math.floor(min(all_zs) / 16),
        "maxChunkZ": math.floor(max(all_zs) / 16),
    }

    return data


def engine_door(shifted: dict) -> list:
    gate = next(g for g in shifted["gates"] if g["id"] == "engine")
    if gate.get("faces"):
        x, y, z = gate["faces"][0]["min"]
        return [x, y + 1, z]
    return gate["interactBlock"]


def build_override_pack(out_zip: Path, shifted: dict, x: int, y: int, z: int) -> None:
    mcmeta = {
        "pack": {
            "pack_format": 48,
            "description": f"Icebreaker V3-Doors relocated to ({x}, {y}, {z})",
        }
    }
    sp = shifted["spawn"]["pos"]
    hp = shifted["extraction"]["center"]
    eng = engine_door(shifted)
    wedge = next(z["spawns"][0]["pos"] for z in shifted["botZones"] if z["zoneId"] == "BotZoneWedge")

    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("pack.mcmeta", json.dumps(mcmeta, ensure_ascii=False, indent=2) + "\n")
        zf.writestr(
            "data/cs2/icebreaker/raid_v3.json",
            json.dumps(shifted, ensure_ascii=False, indent=2) + "\n",
        )
        zf.writestr(
            "data/ice_relocated/function/go/start.mcfunction",
            f"tp @s {sp[0]} {sp[1]} {sp[2]} 180 0\n",
        )
        zf.writestr(
            "data/ice_relocated/function/go/helipad.mcfunction",
            f"tp @s {hp[0]} {hp[1]} {hp[2]} 0 0\n",
        )
        zf.writestr(
            "data/ice_relocated/function/go/engine_door.mcfunction",
            f"tp @s {eng[0] + 0.5} {eng[1] - 1} {eng[2] + 2.5} 180 0\n",
        )
        zf.writestr(
            "data/ice_relocated/function/go/wedge.mcfunction",
            f"tp @s {wedge[0]} {wedge[1]} {wedge[2]} 0 0\n",
        )


def build_patched_datapack(src_zip: Path, out_zip: Path, shifted: dict) -> None:
    payload = (json.dumps(shifted, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    replaced = False
    with zipfile.ZipFile(src_zip, "r") as zin, zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            if item.filename == "data/cs2/icebreaker/raid_v3.json":
                zout.writestr(item.filename, payload)
                replaced = True
            else:
                zout.writestr(item, zin.read(item.filename))
        if not replaced:
            zout.writestr("data/cs2/icebreaker/raid_v3.json", payload)


def main() -> None:
    parser = argparse.ArgumentParser(description="平移破冰船 V3-Doors 全部玩法坐标（无需改模组）")
    parser.add_argument("x", type=int, help="新粘贴原点 X（原版为 0）")
    parser.add_argument("y", type=int, help="新粘贴原点 Y（原版海面基准为 55）")
    parser.add_argument("z", type=int, help="新粘贴原点 Z（原版为 0）")
    parser.add_argument("--source", default=None, help="可选：手动指定源 raid_v3.json 路径")
    parser.add_argument("--patch-datapack", default=None, help="可选：直接把新坐标写入指定 cs2_bomb_datapack.zip 副本")
    parser.add_argument("--out-dir", default=None, help="可选：输出目录（默认输出到脚本所在目录）")
    args = parser.parse_args()

    script_dir = Path(__file__).resolve().parent
    src_raid = find_source_raid(script_dir, args.source)
    base = json.loads(src_raid.read_text("utf-8-sig"))
    shifted = translate_raid(base, args.x, args.y, args.z)

    out_dir = Path(args.out_dir) if args.out_dir else script_dir
    out_dir.mkdir(parents=True, exist_ok=True)
    tag = f"{args.x}_{args.y}_{args.z}"

    override_zip = out_dir / f"icebreaker_points_{tag}.zip"
    build_override_pack(override_zip, shifted, args.x, args.y, args.z)
    print(f"[OK] 已生成破冰船平移覆盖包: {override_zip}")

    if args.patch_datapack:
        src_dp = Path(args.patch_datapack)
        if not src_dp.is_file():
            raise SystemExit(f"找不到指定的 cs2_bomb_datapack.zip: {src_dp}")
        patched_zip = out_dir / f"cs2_bomb_datapack_icebreaker_{tag}.zip"
        build_patched_datapack(src_dp, patched_zip, shifted)
        print(f"[OK] 已生成内置新坐标的主数据包: {patched_zip}")

    ct = shifted["chunkTickets"]
    sp = shifted["spawn"]["feet"]
    hp = shifted["checkpoints"]["helipad"]["feet"]
    eng = engine_door(shifted)
    bench = shifted["interactions"]["repair_bench"]["blocks"][0]
    dx, dy, dz = args.x - ORIG_X, args.y - ORIG_Y, args.z - ORIG_Z

    print("\n=== 部署核对信息 ===")
    print(f"平移偏移量 : dx={dx:+d}, dy={dy:+d}, dz={dz:+d}")
    print(f"区块票据   : X=[{ct['minChunkX']}..{ct['maxChunkX']}], Z=[{ct['minChunkZ']}..{ct['maxChunkZ']}]")
    print(f"出生甲板   : {tuple(sp)}   (核对命令: /function ice_relocated:go/start)")
    print(f"停机坪 H区 : {tuple(hp)}   (核对命令: /function ice_relocated:go/helipad)")
    print(f"轮机舱外门 : {tuple(eng)}   (核对命令: /function ice_relocated:go/engine_door)")
    for gate in shifted["gates"]:
        if gate["id"] == "locker":
            print("更衣室门禁 : " + "、".join(str(tuple(p)) for p in gate["interactBlocks"]))
    print(f"机库检修台 : {tuple(bench)}")
    print("\n=== 服务端游戏内执行步骤 ===")
    print(f"1. 站到新原点并带空气原方向粘贴（不要旋转，不要加 -a）：")
    print(f"   /tp @s {args.x} {args.y} {args.z}")
    print("   //schem load Icebreaker-V3-Doors-Sea   (纯船体则用 Icebreaker-V3-Doors)")
    print("   //paste")
    print(f"2. 把 {override_zip.name} 放进 world/datapacks/ 后执行（确保排在主数据包之后生效）：")
    print(f'   /datapack enable "file/{override_zip.name}" last')
    print("   /reload")
    print("3. 飞去 /function ice_relocated:go/start 和 /function ice_relocated:go/helipad 核对点位无误，即可 /cs2raid join 开局！")


if __name__ == "__main__":
    main()
