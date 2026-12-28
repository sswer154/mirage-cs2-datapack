"""Build the playable variant from the architectural coordinate sheet and shared game schema."""

import json
import re

from layout import P, R, encounters, gates, plan, spawns


def pretty(obj):
    # Keep positions, spawn pools and other simple arrays on a single line.
    src = json.dumps(obj, ensure_ascii=False, indent=2)
    return re.sub(r"\[\s+([^\[\]{}]*?)\s+\]", lambda m: "[" + re.sub(r",\s+", ", ", m[1]) + "]", src) + "\n"


def interactions():
    """Use the actual dispenser walls from kit.supply. Floor markers and ceiling lights are decorative."""
    points = [
        dict(action="READY", stageId="substation", area=[356, -3, 8, 356, -3, 8], blocks=["minecraft:lever"]),
        dict(action="READY", stageId="locks", area=[22, -9, 94, 22, -9, 94], blocks=["minecraft:lever"]),
        dict(
            action="TRAP",
            stageId="reactor",
            trapId="reactor_crate",
            safeOnly=True,
            area=[318, -12, 163, 320, -11, 163],
            blocks=["minecraft:waxed_cut_copper", "minecraft:sea_lantern"],
        ),
    ]
    materials = [
        "minecraft:warped_planks",
        "minecraft:sea_lantern",
        "minecraft:iron_trapdoor",
        "minecraft:waxed_weathered_cut_copper",
    ]
    for room in ("start", "shop", "midSafe", "pitSafe", "drainSafe", "quarantine", "lastSafe"):
        x, z, end_x, end_z, y, _ = R[room]
        if room == "drainSafe":
            for i in (x + 1, end_x - 1):
                points.append(dict(action="SHOP", area=[i, y, z + 3, i, y + 2, end_z - 3], blocks=materials[:2]))
            continue
        for j in (z + 1, end_z - 1):
            if room == "midSafe" and j == end_z - 1:
                continue
            # The orange heavy-weapon case occupies the east end of the last back wall.
            right = 316 if room == "lastSafe" and j == end_z - 1 else end_x - 2
            points.append(dict(action="SHOP", area=[x + 2, y, j, right, y + 3, j], blocks=materials))
    return points


def make(whitebox):
    safe = [
        ("start", 8),
        ("local_shop", 7),
        ("s2", 7),
        ("pitSafe", 7),
        ("drainSafe", 7),
        ("quarantine", 7),
        ("s3", 8),
    ]
    obj = []

    def item(key, id, name, kind, hp, coins, frenzy, **opts):
        obj.append(
            dict(
                id=id,
                name=name,
                kind=kind,
                pos=P[key],
                maxHp=hp,
                coinReward=coins,
                frenzyReward=frenzy,
                **opts,
            )
        )

    def nest(key, name, hp, coins, pool, ticks):
        item(key, key, name, "NEST", hp, coins, 12, spawnPool=pool.split(), spawnIntervalTicks=ticks)

    item(
        "breach",
        "zero_shutter",
        "0 号口血肉路障",
        "BARRICADE",
        520,
        260,
        12,
        boxMin=gates["G03"][0],
        boxMax=gates["G03"][1],
    )
    nest("plaza_nest", "疏散点临时巢", 290, 210, "walker runner", 150)
    nest("mall_nest", "商街感染源", 450, 250, "runner spitter walker", 128)
    nest("nest", "检修层母巢", 380, 310, "runner walker runner spitter", 100)
    nest("freight_n", "货运北巢", 470, 180, "runner brute", 150)
    nest("freight_s", "货运南巢", 470, 180, "spitter walker", 150)
    nest("pumpNest", "进水口母巢", 620, 300, "runner boomer walker", 108)
    nest("filterNest", "滤床增援巢", 400, 180, "spitter runner", 140)
    nest("hatch_n", "孵化中枢北巢", 680, 300, "runner spitter", 124)
    nest("hatch_s", "孵化中枢南巢", 680, 300, "brute boomer", 140)
    for key in ("road_barrel", "barrel", "yard_barrel"):
        item(key, key, "燃料油桶", "EXPLOSIVE_BARREL", 24, 0, 0, aoeRadius=6, aoeDamage=90)
    for key in ("chill", "wardCryo"):
        item(key, key, "液氮罐", "CRYO_CANISTER", 24, 0, 0, aoeRadius=7, aoeDamage=20)
    for key, id, name in [("pylonN", "pillar_north", "北侧冷却柱"), ("pylonS", "pillar_south", "南侧冷却柱")]:
        item(key, id, name, "BOSS_PILLAR", 270, 150, 12)
    traps = whitebox["traps"]
    traps[0].update(pos=P["grid"], cost=180, radius=7, damagePerPulse=11)
    traps.insert(1, dict(traps[0], id="lock_grid", name="泄压阀电网", pos=P["lockGrid"], radius=8))
    traps[2].update(pos=P["purge"], cost=220, radius=10, damagePerPulse=180)
    traps[3].update(pos=P["heavy"], cost=400, durationTicks=1200, cooldownTicks=1200)
    traps.extend([
        dict(
            id="ammo_substation",
            name="变电室弹药补给点",
            type="AMMO_STATION",
            pos=[346, -6, -1],
            radius=5.0,
            cost=90,
            durationTicks=20,
            cooldownTicks=100,
            damagePerPulse=0,
            weaponId="",
        ),
        dict(
            id="ammo_pump",
            name="泵房入口弹药补给点",
            type="AMMO_STATION",
            pos=[176, -6, 72],
            radius=5.0,
            cost=90,
            durationTicks=20,
            cooldownTicks=100,
            damagePerPulse=0,
            weaponId="",
        ),
        dict(
            id="ammo_locks",
            name="泄压阀弹药补给点",
            type="AMMO_STATION",
            pos=[25, -12, 86],
            radius=5.0,
            cost=90,
            durationTicks=20,
            cooldownTicks=100,
            damagePerPulse=0,
            weaponId="",
        ),
        dict(
            id="ammo_reactor",
            name="反应堆应急弹药点",
            type="AMMO_STATION",
            pos=[341, -12, 157],
            radius=5.0,
            cost=100,
            durationTicks=20,
            cooldownTicks=900,
            damagePerPulse=0,
            weaponId="",
        ),
    ])
    bosses = whitebox["bosses"]
    butcher, archon = bosses
    butcher["baseHp"] = 2600
    butcher["parts"][1]["max"][1] = 2.35
    butcher["skills"][0].update(length=26)
    archon.update(baseHp=4600, channelTicks=160)
    archon["skills"].append(
        dict(
            id="archon_pulse",
            name="核心脉冲",
            type="SHOCKWAVE_RING",
            radius=6.5,
            telegraphTicks=32,
            cooldownTicks=140,
            damage=7,
            lethal=False,
            weight=1,
        )
    )

    def room(key):
        x, z, X, Z, y, h = R[key]
        return [x + 1, y, z + 1, X - 1, y + 4, Z - 1]

    def gate(k):
        return [sum(gates[k], [])]

    hints = {
        "street": "先在安全屋购买装备，再全员确认。沿地面白箭头前进，战斗中靠近倒地队友可救援。",
        "square": "广场中部偏东有一座红色母巢。集中火力摧毁它即可通过。",
        "hall": "穿过站钟下方，射击尽头的 0 号口路障。闸门打通后下楼补给。",
        "mall": "在商街入口的安全屋补给，向东穿过商铺，摧毁出口旁的母巢。",
        "platform": "沿站台直行，或从右侧橙色楼梯下到检修层。摧毁下层母巢可切断变电室背后的增援。",
        "substation": "全员进入变电室，右击控制台拉杆或点击确认。至少一人留在防守区，入口有电网。",
        "siding": "沿折返线向南穿过列车，清理敌潮后向西进入货运库。",
        "freight": "货物区南北各有一座母巢。摧毁两座后向西进入检修库前室。",
        "depot": "确认后全员进场。将屠夫引向实墙，避开冲锋，趁硬直射击发光的背核。",
        "pump": "沿西侧管道进入泵房，清除进水口附近的母巢。",
        "filter": "下楼清理滤床敌潮。西南侧母巢会不断增援，可先打掉。",
        "locks": "在泄压阀附近集结，右击拉杆或点击确认。防守结束后向南进入撤离准备间。",
        "drain": "确认后限时 90 秒。沿白箭头向东撤离，可通过四座桥换岸。所有未阵亡队员都须抵达隔离区中心。",
        "ward": "先在隔离区整备。确认后进入病区，射击蓝色液氮罐可减速敌人。",
        "incubator": "孵化室南北各有一个母巢。摧毁两座后在东侧最后一间安全屋集合。",
        "reactor": "右侧橙色箱可购限时重武器。确认后进入终战，射击亮起的冷却柱打断共振，击破炮臂可禁用横扫。",
    }
    stages = []
    names = [r[1] for r in encounters]
    ammo = [135, 85, 0, 85, 125, 0, 120, 75, 0, 75, 130, 0, 0, 135, 0, 0]

    def stage(
        kind,
        where,
        goal,
        origin,
        prefixes,
        budget,
        interval,
        pool,
        objects="",
        traps="",
        *,
        radius=5,
        coins=0,
        confirm=False,
        arena=None,
        boss=None,
        duration=0,
    ):
        t = len(stages)
        num = t + 1
        act, id, name, desc = encounters[t]
        if isinstance(where, str):
            where = room(where)
        if isinstance(origin, str):
            origin = P[origin]
        d = dict(
            id=id,
            act=act,
            name=f"{num:02d} {name} · {desc}",
            type=kind,
            next=names[t + 1 : t + 2],
            arrival=where,
            objectivePos=P[goal],
            objectiveRadius=radius,
            teleportOffset=origin,
        )
        if id in hints:
            d["briefing"] = hints[id]
        if coins:
            d.update(isCheckpoint=True, checkpointCoins=coins)
        if confirm:
            d.update(assembly=True, confirm=True)
        if duration:
            d.update(durationSeconds=duration)
        if ammo[t]:
            d.update(supplyRounds=ammo[t])
        if arena:
            d.update(arena=room(arena), bossId=boss)
        if objects:
            d.update(destructibleIds=objects.split())
        if traps:
            d.update(trapIds=traps.split())
        if num == 3:
            d["entryGates"] = gate("G03")
        elif num < 16:
            d["gates"] = gate(f"G{num:02d}")
        if num in (9, 13, 16):
            d["entryGates"] = gate(f"IN{num:02d}")
        d.update(waveBudget=budget, spawnIntervalTicks=interval, portals=[])
        for prefix in prefixes.split():
            for port, pos in spawns.items():
                if not port.startswith(prefix + "_"):
                    continue
                opts = dict(id=port, pos=pos, enemyPool=pool.split(), weight=2)
                if prefix == "service" or port == "power_4":
                    opts.update(requiresNest="nest")
                elif port.endswith("_1"):
                    opts["weight"] = 3
                d["portals"].append(opts)
        stages.append(d)

    clear = "CLEAR_BREACH"
    hold = "HOLD_TIMER"
    purge = "NEST_PURGE"
    fight = "BOSS_ARENA"
    stage(
        clear,
        "start",
        "street",
        "start",
        "street",
        33,
        124,
        "walker walker walker runner",
        "road_barrel",
        coins=300,
        confirm=True,
    )
    stage(
        purge,
        "square",
        "plaza_nest",
        [84, 0, 0],
        "square",
        30,
        86,
        "walker walker runner spitter",
        "plaza_nest",
    )
    stage(
        clear,
        "hall",
        "breach",
        [148, 0, 16],
        "hall",
        33,
        92,
        "walker walker runner brute",
        "zero_shutter barrel",
    )
    stage(
        purge,
        "shop",
        "mall_nest",
        "local_shop",
        "mall",
        42,
        86,
        "walker runner runner spitter brute",
        "mall_nest",
        coins=350,
        confirm=True,
    )
    stage(
        clear,
        [274, -10, -19, 326, -2, 28],
        "platform",
        [277, -6, -2],
        "platform service",
        42,
        132,
        "walker runner spitter brute walker",
        "nest",
    )
    stage(
        hold,
        [337, -6, -17, 362, -1, 14],
        "defend",
        "defend",
        "power",
        48,
        78,
        "walker runner brute runner spitter",
        "nest",
        "substation_grid ammo_substation",
        radius=16,
        confirm=True,
        duration=60,
    )
    stage(
        clear,
        "midSafe",
        "siding",
        "s2",
        "siding",
        42,
        130,
        "runner walker walker boomer spitter brute",
        coins=380,
        confirm=True,
    )
    stage(
        purge,
        "freight",
        "freight",
        [320, -6, 72],
        "freight",
        54,
        72,
        "runner runner spitter boomer brute walker",
        "freight_n freight_s",
    )
    stage(
        fight,
        "pitSafe",
        "butcher",
        [234, -6, 72],
        "depot",
        18,
        186,
        "walker runner walker spitter",
        coins=400,
        confirm=True,
        arena="depot",
        boss="shield_butcher",
    )
    stage(
        purge,
        "pump",
        "pumpNest",
        [178, -6, 72],
        "pump",
        45,
        78,
        "walker runner brute spitter runner boomer",
        "pumpNest",
        "ammo_pump",
    )
    stage(
        clear,
        "filter",
        "filter",
        [121, -12, 76],
        "filter",
        45,
        130,
        "walker runner runner spitter brute boomer",
        "filterNest",
    )
    stage(
        hold,
        [5, -12, 66, 46, -7, 105],
        "locks",
        "locks",
        "locks",
        48,
        84,
        "runner walker spitter runner brute elite",
        "",
        "lock_grid ammo_locks",
        radius=22,
        confirm=True,
        duration=65,
    )
    stage(
        "ESCAPE_RUN",
        "drainSafe",
        "quarantine",
        "drainSafe",
        "vent",
        72,
        64,
        "walker runner runner boomer walker spitter",
        "chill",
        "purge_corridor",
        radius=6,
        coins=400,
        confirm=True,
        duration=90,
    )
    stage(
        clear,
        "quarantine",
        "ward",
        "quarantine",
        "ward",
        48,
        126,
        "walker runner brute runner spitter elite boomer",
        "wardCryo",
        coins=500,
        confirm=True,
    )
    stage(
        purge,
        "incubator",
        "incubator",
        [281, -12, 157],
        "incubator",
        68,
        70,
        "runner spitter boomer brute walker elite runner",
        "hatch_n hatch_s",
    )
    stage(
        fight,
        "lastSafe",
        "archon",
        [339, -12, 157],
        "archon",
        18,
        220,
        "walker runner spitter runner",
        "pillar_north pillar_south",
        "reactor_crate ammo_reactor",
        coins=500,
        confirm=True,
        arena="reactor",
        boss="crimson_archon",
    )
    stages[6]["destructibleIds"] = ["yard_barrel"]
    assert len(stages) == 16 and sum(len(d["portals"]) for d in stages) == len(spawns)
    assert {k for d in stages for k in d.get("destructibleIds", [])} == {o["id"] for o in obj}
    assert {k for d in stages for k in d.get("trapIds", [])} == {o["id"] for o in traps}
    return dict(
        id="metro_zero",
        name="0号封锁线 · 疫源地铁",
        parSeconds=plan["parSeconds"],
        anchorOrigin=[0, 0, 0],
        spawnOffset=[0, 0, 0],
        safehouses=[dict(id=k, pos=P[k], radius=r) for k, r in safe],
        interactions=interactions(),
        destructibles=obj,
        traps=traps,
        bosses=bosses,
        stages=stages,
    )
