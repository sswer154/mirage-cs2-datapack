#!/usr/bin/env python3
"""重新生成终点站 2.2 预设，Python 3.10+，无第三方依赖。只写新目录，不连接服务器。"""

import argparse
import hashlib
import json
import re
import struct
import sys
import zlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, BadZipFile, ZipFile, ZipInfo

TOOLS = Path(__file__).resolve().parent
SOURCE = TOOLS / "source.dat"
DEFAULT = (3982, 65, -2697)
ORIGINAL = (910, 65, 375)
PACK = "terminal_relocated.zip"


def check(cond, note):
    if not cond:
        raise ValueError(note)


def pos(xyz):
    return " ".join(map(str, xyz))


def digest(data):
    return hashlib.sha256(data).hexdigest()


def dump(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("xb") as f:
        f.write(data if isinstance(data, bytes) else data.encode("utf-8"))


def writepack(file, entries):
    with ZipFile(file, "x") as z:
        for n, s in sorted(entries.items()):
            z.writestr(
                ZipInfo(n, (2026, 12, 30, 0, 0, 0)),
                s,
                compress_type=ZIP_DEFLATED,
                compresslevel=6,
            )
    with ZipFile(file) as z:
        check(
            z.testzip() is None and len(entries) == len(z.namelist()), "数据包校验失败"
        )


EXPECTED = {
    "points.json": "1bcd6b6876530f537b6ba9d79796971898fb206424bb0522963280a2afd89c61",
    "r.0.0.mca": "24e9f3d96a26918cf43a6d233f3010fea0a67810c7f9d7ba6d5be7cb2c2ac897",
    "r.0.1.mca": "fa02c7cb789457b1f6da891176633b1fd227be53783afe8380b9f890d98aea0e",
    "r.1.0.mca": "607ed8b90e1a4a17fdf2f7bf4168eb32f839d3e05337098cfebb16202b4af9fc",
    "r.1.1.mca": "87ad81ccbee0afac40493e15e7d6d63628059a8eef46bffc632231266c9de4e3",
    "r.2.0.mca": "c1a570e32260ad70622cfc29b7c85a9868b1e673b0ae77a34604a5d667c3c591",
    "r.2.1.mca": "a0d13092df02372ad4daf03685383e5a558c43a288092a7da48ca3060de998d8",
}


def source_points(checkout):
    folder = checkout / "地图/终点站"
    doc = json.loads((folder / "Terminal-施工坐标.json").read_text(encoding="utf-8-sig"))
    campaign = json.loads(
        (checkout / "数据包/cs2_bomb_datapack/data/cs2/terminal/campaign.json").read_text(encoding="utf-8-sig")
    )
    check(
        campaign["layout"] == "terminal-2.2"
        and doc["format"] == "terminal-layout-v2.2"
        and campaign["anchor"] == doc["schematic"]["anchor"] == list(ORIGINAL)
        and campaign["gates"] == doc["gates"]
        and campaign["pool"] == doc["pump"]["volume"]
        and digest((folder / "Terminal-1.21.1.schem").read_bytes()) == doc["schematic"]["sha256"],
        "正式战役、投影和施工坐标不匹配",
    )
    # Retain the standalone route for tools that inspect the original save.
    # Both the fixed body and the three spare key locations differ in a raid.
    doc["campaign"] = {k: campaign[k] for k in ("points", "approaches", "fixtures", "wire")}
    return json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()


def pack_source(checkout, source):
    """从 2.2 地图工作树打包原始地形和战役点位。排除试玩函数和存档元数据。"""
    folder = checkout / "地图/终点站"
    entries = {"points.json": source_points(checkout)}
    with ZipFile(folder / "Terminal-1.21.1-world.zip") as world:
        for name in EXPECTED:
            if name.endswith(".mca"):
                entries[name] = world.read("Terminal-1.21.1-v2.2/region/" + name)
    check(
        {k: digest(v) for k, v in entries.items()} == EXPECTED,
        "需使用终点站 2.2 原始地图及其坐标表",
    )
    source.parent.mkdir(exist_ok=True, parents=True)
    writepack(source, entries)


def site_data(anchor):
    return {
        "pack.mcmeta": dump(
            {"pack": {"pack_format": 48, "description": "终点站 · 主世界部署坐标"}}
        ),
        "data/cs2/terminal/site.json": dump(
            {
                "layout": "terminal-2.2",
                "dimension": "minecraft:overworld",
                "anchor": anchor,
            }
        ),
    }


def layout(doc, delta):
    dx, dy, dz = delta

    def pt(p):
        return [p[0] + dx, p[1] + dy, p[2] + dz, *p[3:]]

    def xz(p):
        return [v + (dx if i % 2 == 0 else dz) for i, v in enumerate(p)]

    def move(rows, fn=pt):
        return [fn(x) for x in rows]

    s = doc["schematic"]
    for key in ("minimum", "maximum", "anchor"):
        s[key] = pt(s[key])
    s["translation"] = list(delta)
    a = doc["axes"]
    a["spawnFeet"] = pt(a["spawnFeet"])
    a["lowerPier"]["boundsXZ"] = xz(a["lowerPier"]["boundsXZ"])
    a["lowerPier"]["deckBlockY"] += dy
    a["deckBlockY"] += dy
    a["seaBlockY"] += dy
    doc["survey"]["pumpDatum"] = pt(doc["survey"]["pumpDatum"])
    doc["survey"]["pumpShellCenterXZ"] = xz(doc["survey"]["pumpShellCenterXZ"])
    for k in ["points", "approaches", "berths", "gates"]:
        for label, p in doc[k].items():
            doc[k][label] = {"berths": xz, "gates": move}.get(k, pt)(p)
    raid = doc["campaign"]
    for k in ("points", "approaches"):
        raid[k] = {name: pt(v) for name, v in raid[k].items()}
        check(raid[k]["spawn"] == s["anchor"], "战役出生点平移不一致")
    for parts in raid["fixtures"].values():
        for part in parts:
            part["at"] = pt(part["at"])
    for flight in raid["wire"]:
        for k in ("start", "end"):
            flight[k] = pt(flight[k])
    for k in ["doors", "oneWayDoors"]:
        doc[k] = move(doc[k])
    for k, keys in {
        "buildings": ["min", "max"],
        "cranes": ["center"],
        "tanks": ["center"],
        "signs": ["position"],
        "staircases": ["start", "end"],
        "lightSamples": ["eye"],
    }.items():
        for obj in doc[k]:
            for key in keys:
                obj[key] = pt(obj[key])
    for r in doc["ships"]:
        for k in ["bow", "stern"]:
            r[k] = xz(r[k])
    for r in doc["cranes"]:
        r["top"] += dy
        r["bodyXZ"] = xz(r["bodyXZ"])
    for r in doc["tanks"]:
        r["roof"] += dy
    for r in doc["zones"]:
        r["levels"] = [v + dy for v in r["levels"]]
        r["rectanglesXZ"] = move(r["rectanglesXZ"], xz)
    f = doc["freight"]
    for k in ("containers", "railcars", "loadersXYZ"):
        f[k] = move(f[k])
    f["trackPolylinesXZ"] = {k: move(v, xz) for k, v in f["trackPolylinesXZ"].items()}
    p = doc["pump"]
    for k in ("volume", "access"):
        p[k] = move(p[k])
    p["drivesXZ"] = move(p["drivesXZ"], xz)
    p["drainLayers"] = [v + dy for v in p["drainLayers"]]
    p["wetGrates"] = {"y": 62 + dy, "blocks": p.pop("wetGratesY62")}
    sec = doc["security"]
    sec["outlineXZ"] = move(sec["outlineXZ"], xz)
    sec["seaGateCurtains"] = [move(pair) for pair in sec["seaGateCurtains"]]
    sec["sallyGrillesXYZ"] = move(sec["sallyGrillesXYZ"])
    sec["slotHeight"] = [v + dy for v in sec["slotHeight"]]
    ref = doc["referenceOnly"]
    for key in ("garrison", "civilian", "scav"):
        ref[key] = move(ref[key], xz)
    for p in ref["fox"]:
        for k, v in zip("xyz", delta):
            p[k] += v
    for key in ("anchor", "standingPosition"):
        ref["boss"][key] = pt(ref["boss"][key])
    check(
        s["anchor"]
        == doc["points"]["spawn"]
        == doc["approaches"]["spawn"]
        == a["spawnFeet"],
        "锚点不一致",
    )
    return doc


def transform(raw, cx, cz, delta):
    """源文件有固定校验值。仅修补根坐标、段号、告示牌和桶的位置。"""
    dx, dy, dz = delta
    b = bytearray(raw)
    for name, old, new in [(b"xPos", cx, cx + dx // 16), (b"zPos", cz, cz + dz // 16)]:
        key = b"\x03\x00\x04" + name
        start = b.index(key) + len(key)
        check(
            start < 80 and struct.unpack_from(">i", b, start)[0] == old, "源区块头错误"
        )
        struct.pack_into(">i", b, start, new)
    ys = list(re.finditer(rb"\x01\x00\x01Y(.)\x0a\x00\x06biomes", raw, re.DOTALL))
    check([m[1][0] for m in ys] == list(range(3, 10)), "地形段数量错误")
    for m in ys:
        struct.pack_into(">b", b, m.start(1), m[1][0] + dy // 16)
    mark = b"\x09\x00\x0eblock_entities\x0a"
    start = raw.index(mark) + len(mark)
    count = struct.unpack_from(">i", raw, start)[0]
    xyz = list(
        re.compile(
            rb"\x03\x00\x01x(.{4})\x03\x00\x01y(.{4})\x03\x00\x01z(.{4})", re.DOTALL
        ).finditer(raw, start)
    )
    check(len(xyz) == count, "方块实体数量错误")
    for m in xyz:
        x, y, z = [struct.unpack(">i", v)[0] for v in m.groups()]
        check(x // 16 == cx and z // 16 == cz and 52 <= y <= 145, "方块实体越界")
        for i, n in enumerate((x + dx, y + dy, z + dz), 1):
            struct.pack_into(">i", b, m.start(i), n)
    return bytes(b), count


def regions(bundle, out, delta, expected_entities):
    dx, _dy, dz = delta
    check(all(v % 16 == 0 for v in delta), "区域文件需要 16 格对齐")
    pending = {}
    total = entities = 0
    for name in sorted(bundle.namelist()):
        m = re.fullmatch(r"r\.(\d+)\.(\d+)\.mca", name)
        if not m:
            continue
        rx, rz = map(int, m.groups())
        region = bundle.read(name)
        for i in range(1024):
            ix = struct.unpack_from(">I", region, 4 * i)[0]
            if not ix:
                continue
            start = (ix >> 8) * 4096
            size, kind = struct.unpack_from(">IB", region, start)
            check(kind == 2 and size + 4 <= (ix & 255) * 4096, "区域压缩信息异常")
            cx = 32 * rx + i % 32
            cz = 32 * rz + i // 32
            raw = zlib.decompress(region[start + 5 : start + 4 + size])
            data, amount = transform(raw, cx, cz, delta)
            entities += amount
            total += 1
            x, z = cx + dx // 16, cz + dz // 16
            key = f"r.{x // 32}.{z // 32}.mca"
            if key not in pending:
                pending[key] = bytearray(8192)
            archive = pending[key]
            slot = 4 * ((x % 32) + 32 * (z % 32))
            check(archive[slot : slot + 4] == bytes(4), "区块位置重复")
            body = zlib.compress(data, 6)
            used = (len(body) + 5 + 4095) // 4096
            struct.pack_into(">I", archive, slot, ((len(archive) // 4096) << 8) + used)
            archive.extend(struct.pack(">IB", len(body) + 1, 2) + body)
            archive.extend(bytes(-len(archive) % 4096))
    check(total == 3036 and entities == expected_entities, "区块导出不完整")
    files = {}
    for name, data in pending.items():
        save(out / "region" / name, bytes(data))
        files[name] = digest(data)
    return {"chunks": total, "blockEntities": entities, "files": files}


def generate(anchor, out, rain, source=SOURCE):
    x, y, z = anchor
    offset = (x - 910, y - 65, z - 375)
    dx, dy, dz = offset
    aligned = all(v % 16 == 0 for v in offset)
    check(-64 <= 52 + dy and 145 + dy <= 319, "高度越界，锚点 Y 需在 -51 到 239 之间")
    check(max(abs(dx), abs(dz)) <= 29998000, "超出主世界外沿")
    rx, _, rz = rain
    estimates = [
        ("破冰船", 868, -3120, 1187, -2705),
        ("潮汐实验室", 1050, -2613, 1321, -2422),
        ("雨夜临港", rx - 66, rz - 315, rx + 365, rz + 52),
        ("0号封锁线", 2032, -2637, 2431, -2398),
    ]
    for name, a, b, c, d in estimates:
        check(
            dx + 1055 < a or dx > c or dz + 735 < b or dz > d, f"与{name}的预设范围相交"
        )
    check(not out.exists(), "输出目录已存在，请改用新的 --out 目录")
    with ZipFile(source) as bundle:
        check(
            len(bundle.namelist()) == len(EXPECTED)
            and set(bundle.namelist()) == set(EXPECTED)
            and all(digest(bundle.read(n)) == v for n, v in EXPECTED.items()),
            "地图源文件校验失败",
        )
        doc = layout(json.loads(bundle.read("points.json")), offset)
        data = site_data(doc["points"]["spawn"])
        out.mkdir(parents=True, exist_ok=False)
        writepack(out / PACK, data)
        save(out / "points.json", json.dumps(doc, ensure_ascii=False, indent=2) + "\n")
        info = regions(bundle, out, offset, doc["blockEntityCount"]) if aligned else None
    low, high = map(pos, (doc["schematic"]["minimum"], doc["schematic"]["maximum"]))
    coord = {
        "anchor": list(anchor),
        "translation": list(offset),
        "minimum": doc["schematic"]["minimum"],
        "maximum": doc["schematic"]["maximum"],
        "zip": digest((out / PACK).read_bytes()),
        "regions": info,
    }
    save(out / "preset.json", json.dumps(coord, indent=2) + "\n")
    details = [
        "终点站 2.2 · 主世界",
        f"脚位 {x} {y} {z}，投影范围 {low} 到 {high}。",
        "按旧图预设避让。正式服新增建筑与自定义边界须现场确认。",
        *[f"{name}　X {a}..{c}，Z {b}..{d}" for name, a, b, c, d in estimates],
        "",
        "空白区域可在停服检查通过后导入 region。已有内容时不要覆盖区域文件。"
        if aligned
        else "此锚点无法整区块导入，仅适用 WorldEdit。请检查编辑上限和备份。",
        "配套使用同一目录生成的 terminal_relocated.zip，保留主包和原有地图点位包。",
        "",
        "已导入 region 请跳过全部 WorldEdit 操作。原版 2.1 原地升级请单独生成 worldedit-upgrade.txt，按其清单使用配套分片。",
        "空白区域若需投影，worldedit-36.txt 仅供离线副本测试，逐片操作仍可能触发看门狗。以下整图不带标牌文字，超过 7300 万格。",
        "将 Terminal-1.21.1.schem 放到 WorldEdit 的 schematics，使用创造飞行。",
        f"/execute in minecraft:overworld run tp @s {x + 0.5} {y} {z + 0.5} 90 0",
        "//schem load Terminal-1.21.1",
        "//paste -n",
        "//size",
        "确认选区两角、容量和备份后执行下一行。保留空气，不旋转，不加 -a 或 -o。",
        "//paste",
        "",
        "地图导入完毕，重启后由管理员在游戏中逐行执行",
        "/datapack list enabled",
        "/cs2terminal admin check",
        "地图和枪械检查通过后，进入大厅选择 PvE → 终点站，或使用 /cs2terminal lobby。",
        "本预设只绑定坐标。必须同时使用正式战役版主数据包和配套模组。",
        "",
        "正式战役参考脚位。接近后请对准目标交互，脚位与目标方块可能相邻。",
        "机器可读坐标见 points.json 的 campaign。顶层 points、approaches 和 route 用于独立试玩。",
    ]
    raid = doc["campaign"]["approaches"]
    for title, names in (
        ("整备间、口粮、急救包、放行门", ["spawn", "rations", "aid", "start"]),
        ("固定遗体与三处备用钥匙候选", ["body", "key1", "key2", "key3"]),
        ("军械库 B 门与 Alpha-1", ["armory_lock", "alpha1"]),
        ("装备柜 01–10", [f"locker{i}" for i in range(1, 11)]),
        ("海运楼保底箱、D3 面板、双门、第二安全室", ["card", "reader", "d3", "second"]),
        ("围栏门、油库重门", ["mesh", "heavy"]),
        ("SZ-1 候选 01–06", [f"sz{i}" for i in range(1, 7)]),
        ("三处工具包", ["kit", "kit2", "kit3"]),
        ("电箱 EP01–05（单人、双人抽一处，三人抽两处）", [f"ep{i}" for i in range(1, 6)]),
        ("电箱 EP06–10（本模式正常供电）", [f"ep{i}" for i in range(6, 11)]),
        ("泵站图纸与通知、排水控制台、码头钥匙", ["diagram", "workshop", "drain", "pier_key"]),
        ("叉车、检票、跳板、绿色集合区中心", ["fork", "evac", "ramp", "exit"]),
        ("四张便条", [f"note{i}" for i in range(1, 5)]),
    ):
        details.extend(("", title, *[f"  {key}  {pos(raid[key])}" for key in names]))
    save(out / "commands.txt", "\ufeff" + "\n".join(details) + "\n")

    segments = [
        "终点站 2.2 · WorldEdit 全量分片，仅供空白存档副本测试",
        "已用停服导入方案或原整图时，不要再粘贴分片。保留空气，禁用旋转、镜像、-a 和 -o。",
        "单片至多 231 万格。实测连续粘贴可触发看门狗，禁止在运行服上施工。原版 2.1 请另按 worldedit-upgrade.txt 的清单升级。",
        "先备份，再将 36 片放入副本的 WorldEdit schematics 目录。共用同一脚位，检查空白区域前不要传送，以免提前生成区块。",
        f"/execute in minecraft:overworld run tp @s {x + 0.5} {y} {z + 0.5} 90 0",
        "保持创造飞行且脚位不变。每片核对 //size 的选区边界后才粘贴，等写入完成后再继续。",
        "面积较大，优先在存档副本施工。编辑区域预览不代表服务器内存一定足够。",
    ]
    index = 0
    for w in range(0, 736, 192):
        for u in range(0, 1056, 128):
            index += 1
            mini = (dx + u, 52 + dy, dz + w)
            maxi = (dx + min(u + 127, 1055), 145 + dy, dz + min(w + 191, 735))
            segments.extend(
                [
                    "",
                    f"{index:02d}/36　{pos(mini)} 至 {pos(maxi)}",
                    f"//schem load tp22_{index:02d}",
                    "//paste -n",
                    "//size",
                    "//paste",
                ]
            )
    segments.extend(
        ["", "全部完成后执行", "/save-all flush", "/cs2terminal admin check"]
    )
    save(out / "worldedit-36.txt", "\ufeff" + "\n".join(segments) + "\n")

    print(f"已生成 {out}\n脚位 {x} {y} {z}，投影 {low} 至 {high}")
    print(f"数据包 {coord['zip']}")
    if info:
        print(
            "区域文件",
            len(info["files"]),
            "区块",
            info["chunks"],
            "方块实体",
            info["blockEntities"],
        )
    else:
        print(
            "本次仅供 WorldEdit 使用。如需区域文件，在 3982 65 -2697 基础上各轴加减 16 的整倍数。"
        )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "xyz", type=int, nargs="*", help="脚下的 X Y Z，默认 3982 65 -2697"
    )
    parser.add_argument("--out", type=Path, help="全新输出目录。不会直接修改存档")
    parser.add_argument(
        "--rainport",
        type=int,
        nargs=3,
        default=(1536, 36, -2597),
        help="只用于避让检查",
    )
    parser.add_argument(
        "--source",
        type=Path,
        default=SOURCE,
        help="指定原始地形档案，默认取同目录的 source.dat",
    )
    parser.add_argument(
        "--pack-source", type=Path, help="维护选项，从原图仓库生成 --source 文件后退出"
    )
    args = parser.parse_args()
    if args.xyz and len(args.xyz) != 3:
        parser.error("请同时指定 X Y Z")
    xyz = tuple(args.xyz or DEFAULT)
    try:
        if args.pack_source:
            pack_source(args.pack_source, args.source)
            print("已校验并打包", args.source)
            sys.exit(0)
        generate(
            xyz,
            args.out or Path("terminal_" + "_".join(map(str, xyz))),
            args.rainport,
            args.source,
        )
    except (ValueError, OSError, BadZipFile, KeyError, struct.error, zlib.error) as err:
        sys.exit("未生成可用预设。" + str(err))
