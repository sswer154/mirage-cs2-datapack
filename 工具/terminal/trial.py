"""An opt-in, cooperative route rehearsal. No raid saves, real loot or production hooks."""

from __future__ import annotations

import json
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from bounds import CURTAINS
from plan import ACCESS, FAILURE, GATES, MESH, POINTS, RELAYS, SALLY, SHAFT, SIDE_GATE, sump_span
from walk import TOUCH
from world import ANCHOR, HIGH, D, W

OBJECTIVE = "port_walk"
TAG = "port_visitor"
# The blank save has one shared route. The name and coordinate are integrated into the
# navigation hint so that the tour is playable without an external map or a command list.
ACTIONS = [
    ("key1", 1, "检查站 · 白色货车旁找军械库钥匙"),
    ("armory_lock", 2, "军械库 · 开锁"),
    ("gear", 2, "军械库储物柜 · 检查装备"),
    ("alpha1", 2, "木桌 · 取 Alpha-1 证据箱"),
    ("card", 3, "海运楼 · 在横放的蓝色取款机上取门卡"),
    ("d3", 4, "行政楼 D3 · 刷卡"),
    ("second", 4, "进入 D3 安全室"),
    ("sz3", 5, "仓外营地 · 搜索 SZ-1"),
    ("heavy", 5, "油库重门 · 使用 SZ-1"),
    ("kit", 6, "穿过重门 · 到装甲车前的条纹路障取工具包"),
    (FAILURE, 7, "油库重门外 · 检修蓝色电箱 EP02"),
    ("drain", 8, "泵站 · 启动排水"),
    ("pier_key", 9, "下层保险箱 · 取码头钥匙"),
    ("fork", 10, "过铁梯与货场 · 抵达黄色叉车"),
    ("evac", 10, "集装箱下的检票口 · 开撤离门"),
    ("ramp", 11, "沿长码头抵达 T9 登船坡道"),
    ("exit", 11, "全队登船 · 抵达绿色撤离区"),
]
AUTO = {"second", "fork", "ramp", "exit"}
CHOICES = {"key1": ["key1", "key2", "key3"], "sz3": [f"sz{i}" for i in range(1, 7)]}
DRAIN = 12
DONE = len(ACTIONS) + 1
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
    pack = {"pack.mcmeta": dump({"pack": {"pack_format": 48, "description": "终点站 · 雨夜港区"}})}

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
        (x, y, z), (u, _, w) = GATES[k]
        if (x, z) == (u, w):
            return f"setblock {x} {y - 1} {z} minecraft:redstone_block"
        return f"fill {x} {y - 1} {z} {u} {y - 1} {w} minecraft:redstone_block"

    pack["data/minecraft/tags/function/tick.json"] = dump({"values": ["terminal_walk:tick"]})
    pack["data/terminal_walk/predicate/using.json"] = dump(
        {
            "condition": "minecraft:entity_properties",
            "entity": "this",
            "predicate": {"flags": {"is_sneaking": True}},
        }
    )
    # A rehearsing player is recovered even if a test command put them past the seawall.
    # The pump stairs, sump and insurance box at feet Y=63 are legitimate locations.
    sx, sy, sz = ANCHOR
    spawn = f"{sx + 0.5} {sy} {sz + 0.5}"
    safe = f"tp @s {spawn} 90 0"
    rescue = f"execute as {members} at @s if dimension minecraft:overworld "
    fn(
        "safety",
        [
            f"execute unless entity @s[x=1,y=58,z=1,dx={W - 3},dy={HIGH - 53},dz={D - 3}] run {safe}",
            f"execute if entity @s[y=-64,dy=126] unless entity @s[x=247,y=58,z=145,dx=26,dy=7,dz=51] run {safe}",
        ],
    )
    join = "execute as @a[tag=!port_visitor,gamemode=!spectator] at @s if dimension minecraft:overworld "
    join += f"positioned {spawn} if entity @s[distance=..2.5] if block {sx} 64 {sz} minecraft:chiseled_quartz_block "
    join += f"if block {sx - 1} 64 {sz} minecraft:sea_lantern if block {sx + 1} 64 {sz} minecraft:sea_lantern run "
    fn(
        "tick",
        [
            join + "function terminal_walk:reception",
            f"execute if entity {members} in minecraft:overworld run function terminal_walk:play",
        ],
    )
    # A late visitor is still in the staging room. They cannot reach the ship
    # in time, so don't add them to the boarding count after the gate opens.
    fn(
        "reception",
        [
            f"execute if data storage terminal_walk:state installed if score #step {obj} matches 16..{DONE - 1} "
            + "run return run title @s actionbar "
            + dump({"text": "队伍正在撤离，请等本轮结束后再加入", "color": "yellow"}),
            "title @s actionbar "
            + dump({"text": "在石英标记上蹲下，进入港区", "color": "yellow"}),
            "execute if predicate terminal_walk:using run function terminal_walk:join",
        ],
    )
    # A visitor can be offline when the party restarts. Persist one round
    # number per player and move only stale visitors back to the new start.
    fn(
        "register",
        [
            f"scoreboard players operation @s {obj} = #round {obj}",
            "scoreboard players reset @s port_return",
            "tag @s remove port_release",
        ],
    )
    fn("regroup", ["function terminal_walk:register", safe])
    fn(
        "join",
        [
            "execute unless data storage terminal_walk:state installed run function terminal_walk:init",
            f"tag @s add {TAG}",
            "function terminal_walk:register",
            # Never let the same crouch both join and reset the entire team.
            score(f"{DONE}..", "tag @s add port_release"),
            score(f"{DONE}..", "tellraw @s " + dump({"text": "本轮已结束，松开潜行再蹲下可为全队重开。", "color": "yellow"})),
            "scoreboard players set @s port_guide 0",
            "scoreboard players enable @s port_guide",
            "tellraw @s "
            + dump(
                {
                    "text": "全队共享进度，检票后须在 180 秒内全员登船。输入 /trigger port_guide 开关个人引路光点。",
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
            "scoreboard objectives add port_return trigger",
            "data modify storage terminal_walk:state installed set value 1b",
            number("twenty", 20),
            number("round", 1),
            number("step", 0),
            number("pulse", 0),
            number("water", 0),
            number("fuse", 0),
            number("time", 0),
        ],
    )
    # The angled basin spans six chunks. A diagonal pair alone may load before
    # the other corners. Never advance the level counter after a skipped fill.
    p, q = SHAFT
    basin_ready = " ".join(
        f"if loaded {x} {p[1]} {z}"
        for x in (p[0], q[0]) for z in (p[2], 160, q[2])
    )
    basin_ready += f" if loaded {pos(ACCESS[0])}"
    fn(
        "play",
        [
            f"execute unless score #round {obj} matches 1.. run {number('round', 1)}",
            f"execute as {members} unless score @s {obj} = #round {obj} run function terminal_walk:regroup",
            rescue + "run function terminal_walk:safety",
            f"scoreboard players add #pulse {obj} 1",
            f"execute if score #pulse {obj} matches 10.. run function terminal_walk:display",
            score(f"16..{DONE - 1}", "function terminal_walk:countdown"),
            f"execute if score #water {obj} matches 1.. {basin_ready} run function terminal_walk:pump",
            score("9", f"execute if score #fuse {obj} matches 1.. if loaded 494 65 270 run function terminal_walk:fuse"),
            score(f"{DONE}..", "function terminal_walk:rejoin"),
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
    # The one-way doors stay one-way. Make a repeat run possible without operator commands.
    fn(
        "rejoin",
        [
            f"scoreboard players enable {members} port_return",
            f"execute as @a[tag={TAG},gamemode=!spectator,scores={{port_return=1..}}] in minecraft:overworld run {safe}",
            f"scoreboard players set @a[tag={TAG},scores={{port_return=1..}}] port_return 0",
        ],
    )
    fn("timeout", [number("step", DONE + 1)])
    fn("fuse", [
        f"scoreboard players remove #fuse {obj} 1",
        f"execute if score #fuse {obj} matches 0 run function terminal_walk:breach",
    ])
    fn("breach", [
        "fill 494 65 270 494 66 270 air",
        f"particle minecraft:explosion 494.5 66 270.5 0 0 0 0 1 normal {members}",
        f"playsound minecraft:entity.generic.explode block {members} 494.5 66 270.5 2",
        number("step", 10),
    ])
    # Test player feet against the 5 x 5 painted deck, not a sphere or
    # a selector that includes any player hitbox touching the boundary.
    pack["data/terminal_walk/predicate/aboard.json"] = dump({
        "condition": "minecraft:location_check",
        "predicate": {"dimension": "minecraft:overworld", "position": {
            "x": {"min": 321, "max": 325.999999},
            "y": {"min": 65.75, "max": 67.999999},
            "z": {"min": 672, "max": 676.999999},
        }},
    })
    fn(
        "boarding",
        [
            f"execute store result score #party {obj} if entity {members}",
            f"execute store result score #aboard {obj} if entity @a[tag={TAG},gamemode=!spectator,predicate=terminal_walk:aboard]",
            f"execute if score #party {obj} = #aboard {obj} run function terminal_walk:take/exit",
        ],
    )
    fn(
        "finish",
        [
            "title " + members + " title " + dump({"text": "撤离成功", "color": "green"}),
        ],
    )
    fn("night", ["time set midnight", "weather rain 1d"])
    fn("day", ["time set 3500", "weather clear 1d"])
    pump = [f"scoreboard players add #water {obj} 1"]
    for n, y in enumerate((64, 63), 1):
        pump.append(
            f"execute if score #water {obj} matches {n * 24} run fill {p[0]} {y} {p[2]} {q[0]} {y} {q[2]} air replace water"
        )
    pump.extend(
        [
            f"execute if score #water {obj} matches 49.. run fill {pos(ACCESS[0])} {pos(ACCESS[1])} air",
            f"execute if score #water {obj} matches 49.. run {number('step', DRAIN + 1)}",
            f"execute if score #water {obj} matches 49.. run {number('water', 0)}",
        ]
    )
    fn("pump", pump)
    # Use a consistent sign for the plant relay and the entry shutters. Cross-chunk
    # actions are retried on display only when a player has loaded that end of the site.
    ex, ey, ez = POINTS[FAILURE]
    panel = (ex, ey + 1, ez)
    px, py, pz = POINTS["drain"]
    lever = (px, py + 2, pz)
    indicator = (px + 1, py + 1, pz)
    for target in RELAYS.values():
        x, y, z = POINTS[target]
        ground = pos((x, y - 1, z))
        fn(
            "open_" + target,
            [f"execute if loaded {ground} unless block {ground} redstone_block run {block_gate(target)}"],
        )
    grilles = [((x, y, z - 2), (x, y + 1, z - 2)) for x, y, z in SALLY]
    for flag, mat, old in (("open", "air", "iron_block"), ("shut", "iron_block", "air")):
        fn(
            flag + "_grilles",
            [
                f"execute if loaded {pos(a)} if block {pos(a)} {old} run fill {pos(a)} {pos(c)} {mat}"
                for a, c in grilles
            ],
        )
    unlock = []
    lock = []
    for a, c in CURTAINS:
        x, _, z = a
        u, _, w = c
        prefix = f"execute if loaded {pos(a)}"
        unlock.extend(
            [
                prefix + f" if block {pos(a)} barrier run fill {pos(a)} {u} 59 {w} water",
                prefix + f" if block {x} 60 {z} barrier run fill {x} 60 {z} {pos(c)} air",
            ]
        )
        lock.append(prefix + f" unless block {pos(a)} barrier run fill {pos(a)} {pos(c)} barrier")
    fn("lower_curtains", unlock)
    fn("raise_curtains", lock)
    op = {
        "armory_lock": [block_gate("armory_lock")],
        "d3": [block_gate("d3")],
        "heavy": [number("fuse", 100), say("炸药已安装，五秒后起爆。退到掩体后！")],
        FAILURE: [f"setblock {pos(panel)} lime_concrete", "function terminal_walk:open_pump_gate"],
        "drain": [
            number("water", 1),
            f"setblock {pos(indicator)} lime_concrete",
            f"setblock {pos(lever)} lever[face=floor,facing=north,powered=true]",
        ],
        "pier_key": ["function terminal_walk:open_grilles"],
        "evac": [
            block_gate("evac"),
            block_gate("evac_exit"),
            f"execute as {members} at @s run playsound minecraft:block.bell.use player @s ~ ~ ~ 1 0.65",
            "function terminal_walk:lower_curtains",
            number("time", 3600),
            number("left", 180),
        ],
        "exit": ["function terminal_walk:finish"],
    }
    mx, my, mz = MESH
    cut = f"fill {mx - 1} {my} {mz} {mx + 1} {my + 2} {mz}"
    near = [
        f"execute if score #step {obj} matches 8.. positioned {mx + .5} {my} {mz + .5} "
        f"if entity @s[distance=..2.5] if predicate terminal_walk:using if block {pos(MESH)} iron_bars run {cut} air",
    ]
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
        if key not in ("drain", "heavy"):
            done.append(number("step", i + 1))
        done.append("playsound minecraft:block.note_block.chime player @s ~ ~ ~ 0.65 1.3")
        fn("take/" + key, done)
        for target in CHOICES.get(key, [key]):
            x, y, z = TOUCH[target]
            test = f"execute if score #step {obj} matches {i}"
            if key == "drain":
                test += f" if score #water {obj} matches 0"
            if key == "heavy":
                test += f" if score #fuse {obj} matches 0"
            if key != "exit":
                test += f" positioned {x + 0.5} {y} {z + 0.5} if entity @s[distance=..1.8]"
            if key == "drain":
                near.append(
                    test
                    + f" if block {pos(lever)} lever[powered=true] run function terminal_walk:take/drain"
                )
            if key not in AUTO:
                test += " if predicate terminal_walk:using"
            action_fn = "boarding" if key == "exit" else "take/" + key
            near.append(test + f" run function terminal_walk:{action_fn}")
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
            + dump({"text": "排水中  ·  水位降低后，从黄黑条纹标记处下楼", "color": "aqua"}),
            score(
                DONE,
                "title "
                + members
                + " actionbar "
                + dump({"text": "11/11  ·  输入 /trigger port_return 返回整备屋", "color": "green"}),
            ),
            score(
                DONE + 1,
                "title "
                + members
                + " actionbar "
                + dump({"text": "已超时  ·  /trigger port_return 返回整备屋", "color": "red"}),
            ),
        ]
    )
    # Restore only rehearsal changes, once an affected area is loaded again after a restart.
    for key in ("armory_lock", "d3", "evac", "evac_exit", *RELAYS):
        action = "evac" if key == "evac_exit" else key
        i = next(i for i, a in enumerate(ACTIONS, 1) if a[0] == action)
        target = RELAYS.get(key, key)
        (x, y, z), (u, _, w) = GATES[target]
        if key in RELAYS:
            hints.append(score(f"{i + 1}..", "function terminal_walk:open_" + target))
        for a in range(x, u + 1):
            for c in range(z, w + 1):
                ground = pos((a, y - 1, c))
                hints.append(
                    score(
                        f"..{i}",
                        f"execute if loaded {ground} if block {ground} redstone_block run {restore(a, y - 1, c)}",
                    )
                )

    def retry(steps, where, condition, command):
        hints.append(
            score(
                steps, f"execute if loaded {pos(where)} if block {pos(where)} {condition} run {command}"
            )
        )

    # Restore each loaded part separately. Z=272 can lag a whole load cycle
    # behind the eight other posts, even when its blocks are already readable.
    (x, y, z), (u, v, w) = GATES["heavy"]
    assert x == u
    for chunk in range(z // 16, w // 16 + 1):
        start, end = max(z, chunk * 16), min(w, chunk * 16 + 15)
        name = f"restore_heavy/{chunk}"
        assert b.at(x, y, start) != "air"
        fn(name, [restore(x, h, c) for h in range(y, v + 1) for c in range(start, end + 1)])
        probe = 270 if start <= 270 <= end else start
        retry("..9", (x, y, probe), "air", "function terminal_walk:" + name)
    retry("..7", MESH, "air", f"{cut} iron_bars[east=true,west=true]")
    # The lobby leaves can be opened independently by players. Restore
    # the two halves of each on the next run before the card reader opens.
    for x in (627, 628):
        for y in (65, 66):
            retry("..6", (x, y, 358), "spruce_door[open=true]", restore(x, y, 358))
    x, y, z = SIDE_GATE
    for h in (y, y + 1):
        retry("..6", (x, h, z), "waxed_weathered_copper_door[open=true]", restore(x, h, z))
    retry("..11", panel, "lime_concrete", restore(*panel))
    hints.extend(
        [
            score("..13", "function terminal_walk:shut_grilles"),
            score("14..", "function terminal_walk:open_grilles"),
            score("..15", "function terminal_walk:raise_curtains"),
            score("16..", "function terminal_walk:lower_curtains"),
        ]
    )
    fn(
        "refill",
        [
            f"fill {pos(ACCESS[0])} {pos(ACCESS[1])} iron_block",
            # Fill only the one-metre strips originally under water. A
            # whole bounding box would also flood the lower stair tread.
            *[f"fill {sump_span(z)[0]} 63 {z} {sump_span(z)[1]} 64 {z} water replace air"
              for z in range(q[2], p[2] - 1, -1)],
            restore(*indicator),
            restore(*lever),
        ],
    )
    hints.append(
        score(
            "..12",
            f"execute if score #water {obj} matches 0 if loaded {pos(indicator)} if block {pos(indicator)} lime_concrete {basin_ready} run function terminal_walk:refill",
        )
    )
    retry("..11", lever, "lever[powered=true]", restore(*lever))
    fn(
        "nearby",
        near
        + [
            "execute if entity @s[tag=port_release] unless predicate terminal_walk:using run tag @s remove port_release",
            f"execute if score #step {obj} matches {DONE}.. positioned {spawn} if entity @s[tag=!port_release,distance=..2] if predicate terminal_walk:using run function terminal_walk:restart"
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
            hints.append(
                score(step, f"execute if entity {guided} run function terminal_walk:path/" + key)
            )
    fn("display", hints)
    fn(
        "restart",
        [
            "execute unless data storage terminal_walk:state installed run function terminal_walk:init",
            number("step", 1),
            number("water", 0),
            number("fuse", 0),
            number("time", 0),
            number("pulse", 9),
            f"tag @s add {TAG}",
            f"scoreboard players add #round {obj} 1",
            f"execute in minecraft:overworld as {members} run function terminal_walk:regroup",
            say("全队已返回整备屋，任务已重置。"),
        ],
    )
    return packed(pack)
