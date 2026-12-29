"""Check the actual structure, including the walkable cells on each side of a gate."""

import json
from collections import deque
from pathlib import Path

import numpy as np
from plan import GATES, POINTS, ROUTE, SHAFT
from world import ANCHOR, HIGH, LOW, D, W

SKIP = {
    "air",
    "rail",
    "short_grass",
    "white_carpet",
    "stone_pressure_plate",
    "heavy_weighted_pressure_plate",
}
NON_FLOOR = {
    "water",
    "iron_bars",
    "polished_blackstone_wall",
    "ladder",
    "cobweb",
    "chain",
    "lightning_rod",
    "lantern",
    "lever",
    "iron_trapdoor",
    "iron_door",
    "spruce_leaves",
    "oak_leaves",
}
TOUCH = {
    "armory_lock": (473, 65, 166),
    "gear": (456, 65, 159),
    "d3": (401, 65, 244),
    "heavy": (317, 65, 192),
    "kit": (326, 65, 203),
    "drain": (184, 65, 119),
    "pier_key": (172, 60, 143),
    "evac": (108, 65, 317),
    "fork": (222, 65, 264),
    "spawn": ANCHOR,
    "second": POINTS["second"],
    "exit": POINTS["exit"],
    "ramp": POINTS["ramp"],
}
for feature in (
    "key1",
    "key2",
    "key3",
    "alpha1",
    "card",
    "sz1",
    "sz2",
    "sz3",
    "sz4",
    "sz5",
    "sz6",
    "sz7",
    "ep1",
    "ep2",
    "ep3",
    "ep4",
    "ep5",
    "ep6",
    "ep7",
    "ep8",
):
    x, y, z = POINTS[feature]
    TOUCH.setdefault(feature, (x, 65, z + 1 if feature in ("key1", "key3") else z - 1))


class Walking:
    def __init__(self, volume, palette, one_way=()):
        self.one_way = set(map(tuple, one_way))
        self.blocks = volume.copy()
        types = [t.split("[")[0].removeprefix("minecraft:") for t in palette]
        self.water = types.index("water")
        self.plate = types.index("stone_pressure_plate")
        self.free = np.array([t in SKIP for t in types])
        self.stairs = np.array([t.endswith("_stairs") for t in types])
        self.hard = np.array([t not in SKIP | NON_FLOOR and not t.endswith("_slab") for t in types])
        self.refresh()

    def refresh(self):
        empty = self.free[self.blocks]
        stand = np.zeros_like(empty)
        stand[1:-1] = empty[1:-1] & empty[2:] & self.hard[self.blocks[:-2]]
        self.stand = stand
        self.stair = self.stairs[self.blocks]
        self.empty = empty

    def can(self, p):
        x, y, z = p
        return 0 <= x < W and 0 <= z < D and LOW < y < HIGH and bool(self.stand[y - LOW, z, x])

    def route(self, start, goal):
        """Cardinal stair transitions, no sprint jump, swimming or fence hopping."""
        if not self.can(start) or not self.can(goal):
            raise ValueError(("invalid endpoint", start, goal, self.can(start), self.can(goal)))
        q = deque([start])
        via = {start: None}
        stand = self.stand
        stairs = self.stair
        while q:
            p = q.popleft()
            if p == goal:
                result = []
                while p is not None:
                    result.append(p)
                    p = via[p]
                return result[::-1]
            x, y, z = p
            j = y - LOW
            options = (
                ((x, z + 1),) if p in self.one_way else ((x - 1, z), (x + 1, z), (x, z - 1), (x, z + 1))
            )
            for u, w in options:
                if not (0 <= u < W and 0 <= w < D):
                    continue
                if stand[j, w, u]:
                    v = y
                elif (
                    w == z + 1
                    and (u, y, w) in self.one_way
                    and self.blocks[j, z, x] == self.plate
                    and stand[j, w + 1, u]
                ):
                    # Only the fuel-side pressure plate opens the door (+Z direction).
                    v = y
                elif stand[j + 1, w, u] and stairs[j, w, u] and self.empty[j + 2, z, x]:
                    v = y + 1
                elif stand[j - 1, w, u] and stairs[j - 1, z, x] and self.empty[j + 1, w, u]:
                    v = y - 1
                else:
                    continue
                r = (u, v, w)
                if r not in via:
                    via[r] = p
                    q.append(r)
        return []

    def open(self, key):
        def clear(start, end):
            x, y, z = start
            a, c, d = end
            self.blocks[y - LOW : c - LOW + 1, z : d + 1, x : a + 1] = 0

        if key == "drain":
            (x, _, z), (u, v, w) = SHAFT
            basin = self.blocks[60 - LOW : v - LOW + 1, z : w + 1, x : u + 1]
            basin[basin == self.water] = 0
            clear((180, 60, 136), (180, 62, 138))
        elif key in GATES:
            clear(*GATES[key])
        else:
            return
        self.refresh()


def check_structure(blocks, palette):
    """A connected roof can still leave hidden holes in a keel. Test both independently."""
    water = blocks == palette.index("minecraft:water[level=0]")
    air = blocks == 0
    assert not water[:, (0, -1), :].any() and not water[:, :, (0, -1)].any(), "open sea boundary"
    assert not np.any(water[1:] & air[:-1]), "water over air"
    for axis in (1, 2):
        for offset in (-1, 1):
            assert not np.any(water & np.roll(air, offset, axis=axis)), "unsealed basin"
    for key in ("sand", "gravel", "anvil"):
        block = "minecraft:" + key
        if block in palette:
            assert not np.any((blocks[1:] == palette.index(block)) & (air | water)[:-1]), (
                "falling block",
                block,
            )

    # Require a six-face path from every above-sea part to land, piles or a hull.
    start = 63 - LOW
    solid = ~(water | air)
    parts = solid[start:]
    attached = np.zeros_like(parts)
    attached[0] = parts[0] & solid[start - 1]
    previous = np.empty_like(attached)
    while True:
        previous[:] = attached
        for axis in range(3):
            a = attached.swapaxes(0, axis)
            p = previous.swapaxes(0, axis)
            a[1:] |= p[:-1]
            a[:-1] |= p[1:]
        attached &= parts
        if np.array_equal(attached, previous):
            break
    if not np.array_equal(attached, parts):
        y, z, x = np.argwhere(parts & ~attached)[0]
        raise ValueError(("detached structure", int(x), int(y) + 63, int(z)))


def check_stairs(geometry, s):
    low, high = tuple(s["start"]), tuple(s["end"])
    dx, dz = (1, 0) if low[2] != high[2] else (0, 1)
    for j in range(s["width"]):
        a, c = ((x + j * dx, y, z + j * dz) for x, y, z in (low, high))
        assert geometry.can(a) and geometry.can(c), ("stair landing", a, c)
        assert len(geometry.route(a, c)) == c[1] - a[1] + 2, ("broken stairs", a, c)


def audit(blocks, palette, data, *, detail=None):
    geometry = Walking(blocks, palette, data["oneWayDoors"])
    check_structure(blocks, palette)
    assert geometry.can(ANCHOR)
    assert blocks.shape == (41, 400, 640) and blocks.dtype == np.uint16
    assert len(data["zones"]) == 10 and len(data["cranes"]) == 7 and len(data["berths"]) == 22
    assert len(data["tanks"]) == 11 and len(data["oneWayDoors"]) == 7 and len(ROUTE) == 11
    for x, y, z in data["doors"]:
        for h, half in enumerate(("lower", "upper")):
            assert f"half={half}" in palette[blocks[y + h - LOW, z, x]], ("door", x, y, z)
    for x in (184, 250, 336):
        for i in (-2, 2):
            assert blocks[92 - LOW, 278, x + i] != 0
    assert not geometry.can(TOUCH["pier_key"])
    for x, y, z in data["oneWayDoors"]:
        assert geometry.route((x, y, z - 1), (x, y, z + 1)) == [(x, y, z - 1), (x, y, z), (x, y, z + 1)]
        assert geometry.blocks[y - LOW, z + 1, x] != geometry.plate
    # A direct dry return from the yard would defeat the locked heavy gate.
    assert not geometry.route(TOUCH["fork"], TOUCH["drain"])
    assert not geometry.route(TOUCH["heavy"], TOUCH["ep5"])
    for i in range(1, 4):
        assert geometry.route(ANCHOR, TOUCH[f"key{i}"]), ("key", i)
    for i in range(1, 8):
        assert geometry.route(TOUCH["heavy"], TOUCH[f"sz{i}"]), ("charge", i)
    legs = []
    current = ANCHOR
    segments = []
    for index, (label, keys) in enumerate(ROUTE, 1):
        meters = 0
        for key in keys:
            goal = TOUCH[key]
            x, y, z = goal
            if not geometry.can(goal):
                options = [
                    (x + i, y, z + j) for i, j in ((-1, 1), (1, 1), (0, 2), (0, -1), (1, 0), (-1, 0))
                ]
                raise ValueError((key, goal, "obstructed", [p for p in options if geometry.can(p)]))
            if key in ("armory_lock", "d3", "evac"):
                room = {"armory_lock": "gear", "d3": "second", "evac": "ramp"}[key]
                assert not geometry.route(goal, TOUCH[room]), ("gate can be bypassed", key)
            path = geometry.route(current, goal)
            assert path, (key, "disconnected", current, goal)
            meters += len(path) - 1
            segments.append({"id": key, "step": index, "cells": path})
            current = goal
            geometry.open(key)
        legs.append({"step": index, "name": label, "keys": keys, "blocks": meters})
    for s in data["staircases"]:
        check_stairs(geometry, s)
    for i in range(1, 9):
        assert geometry.route(TOUCH["ep5"], TOUCH[f"ep{i}"]), ("panel", i)
    assert any(p in geometry.one_way for r in segments if r["id"] == "fork" for p in r["cells"])
    # The scripted evacuation follows a walkable quay, not a shortcut over the basin.
    tail = next(r["cells"] for r in segments if r["id"] == "ramp")
    assert any(96 < x < 118 and z >= 353 for x, _, z in tail)
    assert all(any(x == pier and 354 <= z <= 375 for x, _, z in tail) for pier in (152, 174, 218))
    if isinstance(detail, list):
        detail.extend(segments)
    elif detail:
        Path(detail).write_text(json.dumps(segments, ensure_ascii=False), encoding="utf8")
    return legs
