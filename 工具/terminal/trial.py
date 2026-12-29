"""An opt-in, cooperative route rehearsal. No raid saves, real loot or production hooks."""

from __future__ import annotations

import json
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from plan import GATES, POINTS, SHAFT
from walk import TOUCH

OBJECTIVE = "port_walk"
TAG = "port_visitor"
# The blank save has one shared route. The name and coordinate are integrated into the
# navigation hint so that the tour is playable without an external map or a command list.
ACTIONS = [
    ("key1", 1, "检查站仓库 · 取军械库钥匙"),
    ("armory_lock", 2, "军械库 · 开锁"),
    ("gear", 2, "左侧储物柜 · 检查装备"),
    ("alpha1", 2, "木桌 · 取 Alpha-1 证据箱"),
    ("card", 3, "海运楼 · 在倒地取款机旁取门卡"),
    ("d3", 4, "行政楼 D3 · 刷卡"),
    ("second", 4, "进入 D3 安全室"),
    ("sz1", 5, "双仓库 · 取 SZ-1"),
    ("heavy", 5, "油库重门 · 使用 SZ-1"),
    ("kit", 6, "重门南侧 · 取工具包"),
    ("ep5", 7, "蓝色配电箱 · 排除故障"),
    ("drain", 8, "泵站 · 启动排水"),
    ("pier_key", 9, "下层保险箱 · 取码头钥匙"),
    ("fork", 10, "穿过铁路货场 · 抵达黄色叉车"),
    ("evac", 10, "蓝色检票口 · 开撤离门"),
    ("ramp", 11, "沿长码头抵达 T9 登船坡道"),
    ("exit", 11, "全队登船 · 抵达绿色撤离区"),
]
AUTO = {"second", "fork", "ramp", "exit"}
CHOICES = {"key1": ["key1", "key2", "key3"], "sz1": [f"sz{i}" for i in range(1, 8)]}
DRAIN = 12
DONE = len(ACTIONS) + 1
ACCESS = ((180, 60, 136), (180, 62, 138))
FOLDER = "data/terminal_walk/function/"


def dump(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))


def pos(p):
    return " ".join(str(i) for i in p)


def packed(files):
    import io

    stream = io.BytesIO()
    with ZipFile(stream, "w", compression=ZIP_DEFLATED) as out:
        for name, body in sorted(files.items()):
            info = ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            out.writestr(info, body, compress_type=ZIP_DEFLATED, compresslevel=6)
    return stream.getvalue()


def trial(b, paths):
    obj = OBJECTIVE
    members = f"@a[tag={TAG},gamemode=!spectator]"
    guided = f"@a[tag={TAG},gamemode=!spectator,scores={{port_guide=1}}]"
    pack = {"pack.mcmeta": dump({"pack": {"pack_format": 48, "description": "终点站 · 港区通路演练"}})}

    def fn(key, lines):
        pack[FOLDER + key + ".mcfunction"] = "\n".join(lines) + "\n"

    def score(condition, cmd):
        return f"execute if score #step {obj} matches {condition} run {cmd}"

    def number(k, v):
        return f"scoreboard players set #{k} {obj} {v}"

    def say(s):
        return f"tellraw {members} " + dump({"text": s, "color": "aqua"})

    def restore(x, y, z):
        return f"setblock {x} {y} {z} minecraft:{b.at(x, y, z)}"

    def block_gate(k):
        x, y, z = POINTS[k]
        return f"setblock {x} {y - 1} {z} minecraft:redstone_block"

    pack["data/minecraft/tags/function/tick.json"] = dump({"values": ["terminal_walk:tick"]})
    pack["data/terminal_walk/predicate/using.json"] = dump(
        {
            "condition": "minecraft:entity_properties",
            "entity": "this",
            "predicate": {"flags": {"is_sneaking": True}},
        }
    )
    # No tick-time edits before somebody opts in on the quartz marker.
    join = "execute as @a[tag=!port_visitor,gamemode=!spectator] at @s if dimension minecraft:overworld "
    join += "positioned 562.5 65 218.5 if entity @s[distance=..2.5] if block 562 64 218 minecraft:chiseled_quartz_block "
    join += "if block 561 64 218 minecraft:sea_lantern if block 563 64 218 minecraft:sea_lantern run "
    fn(
        "tick",
        [
            join
            + "title @s actionbar "
            + dump({"text": "终点站  ·  在石英标记上蹲下进入港区演练", "color": "yellow"}),
            join + "execute if predicate terminal_walk:using run function terminal_walk:join",
            f"execute if entity {members} in minecraft:overworld run function terminal_walk:play",
        ],
    )
    fn(
        "join",
        [
            "execute unless data storage terminal_walk:state installed run function terminal_walk:init",
            f"tag @s add {TAG}",
            "scoreboard players set @s port_guide 0",
            "scoreboard players enable @s port_guide",
            "tellraw @s "
            + dump(
                {
                    "text": "按下方坐标找到目标，靠近后蹲下操作。全队共享进度，检票后有 180 秒登船。输入 /trigger port_guide 可开关个人引路光点。",
                    "color": "gold",
                }
            ),
            score(0, number("step", 1)),
        ],
    )
    fn(
        "init",
        [
            f"scoreboard objectives add {obj} dummy",
            "scoreboard objectives add port_guide trigger",
            "data modify storage terminal_walk:state installed set value 1b",
            number("twenty", 20),
            number("step", 0),
            number("pulse", 0),
            number("water", 0),
            number("time", 0),
        ],
    )
    fn(
        "play",
        [
            f"scoreboard players add #pulse {obj} 1",
            f"execute if score #pulse {obj} matches 10.. run function terminal_walk:display",
            score(f"16..{DONE - 1}", "function terminal_walk:countdown"),
            f"execute if score #water {obj} matches 1.. if loaded 172 60 118 if loaded 179 63 145 if loaded 180 60 136 run function terminal_walk:pump",
            f"execute as {members} at @s if dimension minecraft:overworld run function terminal_walk:nearby",
        ],
    )
    fn(
        "countdown",
        [
            f"scoreboard players remove #time {obj} 1",
            f"scoreboard players operation #left {obj} = #time {obj}",
            f"scoreboard players operation #left {obj} /= #twenty {obj}",
            f"execute if score #time {obj} matches ..0 run function terminal_walk:timeout",
        ],
    )
    fn("timeout", [number("step", DONE + 1), say("登船时间已过。回到整备屋可重新出发。")])
    fn(
        "finish",
        [
            "title " + members + " title " + dump({"text": "撤离成功", "color": "green"}),
            say("人员与证据箱已登船。"),
        ],
    )
    p, q = SHAFT
    fn("night", ["time set midnight", "weather rain 1d"])
    fn("day", ["time set 3500", "weather clear 1d"])
    pump = [f"scoreboard players add #water {obj} 1"]
    for n, y in enumerate((63, 62, 61, 60), 1):
        pump.append(
            f"execute if score #water {obj} matches {n * 12} run fill {p[0]} {y} {p[2]} {q[0]} {y} {q[2]} air replace water"
        )
    pump.extend(
        [
            f"execute if score #water {obj} matches 49.. run fill {pos(ACCESS[0])} {pos(ACCESS[1])} air",
            f"execute if score #water {obj} matches 49.. run {number('step', DRAIN + 1)}",
            f"execute if score #water {obj} matches 49.. run {number('water', 0)}",
        ]
    )
    fn("pump", pump)
    op = {
        "armory_lock": [block_gate("armory_lock")],
        "d3": [block_gate("d3")],
        "heavy": [f"fill {pos(GATES['heavy'][0])} {pos(GATES['heavy'][1])} air"],
        "ep5": ["setblock 306 66 198 lime_concrete"],
        "drain": [
            number("water", 1),
            "setblock 185 66 120 lime_concrete",
            "setblock 184 67 120 lever[face=floor,facing=north,powered=true]",
        ],
        "evac": [block_gate("evac"), number("time", 3600), number("left", 180)],
        "exit": ["function terminal_walk:finish"],
    }
    near = []
    # Keep the night unmarked unless a participant opts into their own trail.
    hints = [
        number("pulse", 0),
        f"scoreboard players set @a[tag={TAG},scores={{port_guide=2..}}] port_guide 0",
        f"scoreboard players set @a[tag={TAG},scores={{port_guide=..-1}}] port_guide 0",
        f"scoreboard players enable {members} port_guide",
    ]

    # Reversed tests prevent two adjacent actions from being completed in a single pass.
    for i, (key, stage, label) in reversed(list(enumerate(ACTIONS, 1))):
        done = list(op.get(key, []))
        if key != "drain":
            done.append(number("step", i + 1))
        done.append("playsound minecraft:block.note_block.chime player @s ~ ~ ~ 0.65 1.3")
        fn("take/" + key, done)
        for target in CHOICES.get(key, [key]):
            x, y, z = TOUCH[target]
            test = f"execute if score #step {obj} matches {i}"
            if key == "drain":
                test += f" if score #water {obj} matches 0"
            test += f" positioned {x + 0.5} {y} {z + 0.5} if entity @s[distance=..1.8]"
            if key == "drain":
                near.append(
                    test + " if block 184 67 120 lever[powered=true] run function terminal_walk:take/drain"
                )
            if key == "exit":
                test += f" unless entity @a[tag={TAG},gamemode=!spectator,distance=3.2..]"
            if key not in AUTO:
                test += " if predicate terminal_walk:using"
            near.append(test + f" run function terminal_walk:take/{key}")
            hints.append(
                score(
                    i,
                    f"particle minecraft:end_rod {x + 0.5} {y + 0.55} {z + 0.5} 0.12 0.18 0.12 0.005 5 normal {guided}",
                )
            )
        x, y, z = TOUCH[key]
        action = "抵达" if key in AUTO else "蹲下"
        line = [
            {"text": f"{stage:02d}/11  ", "color": "gold"},
            {"text": label, "color": "white"},
            {"text": f"  ·  {x} {y} {z}  {action}", "color": "aqua"},
        ]
        if i >= 16:
            line.extend(
                [
                    {"text": "   ", "color": "gold"},
                    {"score": {"name": "#left", "objective": obj}, "color": "yellow"},
                    {"text": " 秒", "color": "yellow"},
                ]
            )
        hints.append(score(i, "title " + members + " actionbar " + dump(line)))
    hints.extend(
        [
            f"execute if score #water {obj} matches 1.. run title {members} actionbar "
            + dump({"text": "排水中  ·  水位降低后，从右侧楼梯下到沟底", "color": "aqua"}),
            score(
                DONE,
                "title "
                + members
                + " actionbar "
                + dump({"text": "11/11  ·  登船完毕，回到整备屋蹲下可重走", "color": "green"}),
            ),
            score(
                DONE + 1,
                "title "
                + members
                + " actionbar "
                + dump({"text": "已超时  ·  回到整备屋 562 65 218 蹲下可重走", "color": "red"}),
            ),
        ]
    )
    # Restore only rehearsal changes, once an affected area is loaded again after a restart.
    for key in ("armory_lock", "d3", "evac"):
        i = next(i for i, a in enumerate(ACTIONS, 1) if a[0] == key)
        x, y, z = POINTS[key]
        ground = pos((x, y - 1, z))
        hints.append(
            score(
                f"..{i}",
                f"execute if loaded {ground} if block {ground} redstone_block run {restore(x, y - 1, z)}",
            )
        )
    heavy = []
    lo, hi = GATES["heavy"]
    heavy.append(f"fill {pos(lo)} {pos(hi)} iron_block")
    for y in (lo[1], hi[1]):
        heavy.extend(restore(lo[0], y, z) for z in range(lo[2], hi[2] + 1))
    fn("restore_heavy", heavy)
    hints.append(
        score(
            "..9",
            "execute if loaded 315 65 192 if block 315 65 192 air run function terminal_walk:restore_heavy",
        )
    )
    hints.append(
        score(
            "..11",
            "execute if loaded 306 66 198 if block 306 66 198 lime_concrete run " + restore(306, 66, 198),
        )
    )
    fn(
        "refill",
        [
            f"fill {pos(ACCESS[0])} {pos(ACCESS[1])} iron_block",
            f"fill {p[0]} 60 {p[2]} {pos(q)} water replace air",
            restore(185, 66, 120),
            restore(184, 67, 120),
        ],
    )
    hints.append(
        score(
            "..12",
            f"execute if score #water {obj} matches 0 if loaded 185 66 120 if block 185 66 120 lime_concrete if loaded {pos(p)} if loaded {pos(q)} run function terminal_walk:refill",
        )
    )
    hints.append(
        score(
            "..11",
            "execute if loaded 184 67 120 if block 184 67 120 lever[powered=true] run "
            + restore(184, 67, 120),
        )
    )
    fn(
        "nearby",
        near
        + [
            f"execute if score #step {obj} matches {DONE}.. positioned 562.5 65 218.5 if entity @s[distance=..2] if predicate terminal_walk:using run function terminal_walk:restart"
        ],
    )
    for key, cells in paths.items():
        if key == "spawn":
            continue
        step = next(i for i, a in enumerate(ACTIONS, 1) if a[0] == key)
        trace = []
        for j, (x, y, z) in enumerate(cells[1:-2], 1):
            # Put a light at turns, and never leave more than four metres between lights.
            turn = cells[j - 1][0] != cells[j + 1][0] and cells[j - 1][2] != cells[j + 1][2]
            if j % 4 and not turn:
                continue
            trace.append(
                f"execute positioned {x + 0.5} {y + 0.27} {z + 0.5} if entity @a[tag={TAG},gamemode=!spectator,scores={{port_guide=1}},distance=..28] run particle minecraft:wax_off ~ ~ ~ 0.04 0.04 0.04 0 3 normal {guided}"
            )
        if trace:
            fn("path/" + key, trace)
            hints.append(score(step, f"execute if entity {guided} run function terminal_walk:path/" + key))
    fn("display", hints)
    fn(
        "restart",
        [
            "execute unless data storage terminal_walk:state installed run function terminal_walk:init",
            number("step", 1),
            number("water", 0),
            number("time", 0),
            number("pulse", 9),
            f"tag @s add {TAG}",
            f"execute in minecraft:overworld run tp {members} 562.5 65 218.5 90 0",
            say("通路已重置。按坐标前进，可用 /trigger port_guide 开关个人引路光点。"),
        ],
    )
    return packed(pack)
