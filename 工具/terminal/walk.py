"""Check the actual structure, including the walkable cells on each side of a gate."""

import json
from collections import deque
from pathlib import Path

import numpy as np
from plan import (
    ACCESS,
    FAILURE,
    GATES,
    POINTS,
    QUAY_CRANES,
    RELAYS,
    ROUTE,
    SALLY,
    SHAFT,
    VIA,
)
from support import detached
from world import ANCHOR, DIRECTIONS, HIGH, LOW, D, W

SKIP = {
    "air",
    "rail",
    "short_grass",
    "white_carpet",
    "stone_pressure_plate",
    # Hand-operated leaves only. Count them as passable but not as floor.
    "spruce_door",
    "waxed_weathered_copper_door",
    "birch_wall_sign",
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
    "barrier",
    "spruce_leaves",
    "oak_leaves",
}
TOUCH = {
    "spawn": ANCHOR,
    "rations": (910, 65, 372),
    "armory_lock": (753, 65, 266),
    "gear": (755, 65, 269),
    "alpha1": (758, 65, 268),
    "card": (790, 65, 190),
    "d3": (640, 65, 362),
    "second": POINTS["second"],
    "heavy": (495, 65, 270),
    "kit": (481, 65, 258),
    "drain": (268, 65, 152),
    "pier_key": (253, 63, 187),
    "fork": (263, 65, 416),
    "evac": (76, 65, 548),
    "ramp": POINTS["ramp"],
    "exit": POINTS["exit"],
}
for key, (x, y, z) in POINTS.items():
    if key.startswith(("key", "ep", "sz")):
        TOUCH[key] = (x, y, z + (-1 if key in ("sz1", "ep9", "ep10", "ep1") else 1))
TOUCH["ep5"] = (600, 65, 333)
# The crate sits on the pavement. Stand beside it and inside the L of the desks.
TOUCH["sz3"] = (548, 65, 212)
TOUCH["sz4"] = (551, 65, 213)


class Walking:
    def __init__(self, volume, palette, one_way=()):
        self.one_way = set(map(tuple, one_way))
        self.blocks = volume.copy()
        types = [t.split("[")[0].removeprefix("minecraft:") for t in palette]
        self.water = types.index("water")
        self.plate = types.index("stone_pressure_plate")
        self.free = np.array([t in SKIP for t in types])
        # Side faces of stairs and the backs of bench seats stop a walking player.
        self.rises = {
            i: delta
            for i, s in enumerate(palette)
            if "_stairs[" in s and "half=bottom" in s
            for name, delta in DIRECTIONS.items()
            if "facing=" + name in s
        }
        self.hard = np.array([t not in SKIP | NON_FLOOR and not t.endswith("_slab") for t in types])
        self.ramp = next((i for i, t in enumerate(types) if t == "waxed_cut_copper_slab"), None)
        self.refresh()

    def refresh(self):
        empty = self.free[self.blocks]
        stand = np.zeros_like(empty)
        stand[1:-1] = empty[1:-1] & empty[2:] & self.hard[self.blocks[:-2]]
        # The first half of the broad T9 plate is a bottom slab, 0.5 m
        # above the quay. Check its support and 2.5 m clearance explicitly.
        if self.ramp is not None and stand.shape[1] > 664 and stand.shape[2] > 325:
            j, z, x = 64 - LOW, slice(660, 664), slice(322, 325)
            stand[j, z, x] |= (
                (self.blocks[j, z, x] == self.ramp)
                & self.hard[self.blocks[j - 1, z, x]]
                & empty[j + 1 : j + 3, z, x].all(axis=0)
            )
        self.stand = stand
        self.empty = empty

    def can(self, p):
        x, y, z = p
        n, d, w = self.stand.shape
        return 0 <= x < w and 0 <= z < d and 0 < y - LOW < n - 1 and bool(self.stand[y - LOW, z, x])

    def route(self, start, goal):
        """Cardinal stair transitions, no sprint jump, swimming or fence hopping."""
        if not self.can(start) or not self.can(goal):
            raise ValueError(("invalid endpoint", start, goal, self.can(start), self.can(goal)))
        q = deque([start])
        via = {start: None}
        stand = self.stand
        _, depth, width = stand.shape
        rises = self.rises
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
                if not (0 <= u < width and 0 <= w < depth):
                    continue
                if stand[j, w, u]:
                    v = y
                elif (
                    w == z + 1
                    and (u, y, w) in self.one_way
                    and self.blocks[j, z, x] == self.plate
                    and w + 1 < depth
                    and stand[j, w + 1, u]
                ):
                    # Only the fuel-side pressure plate opens the door (+Z direction).
                    v = y
                elif (
                    stand[j + 1, w, u]
                    and rises.get(self.blocks[j, w, u]) == (u - x, w - z)
                    and self.empty[j + 2, z, x]
                ):
                    v = y + 1
                elif (
                    stand[j - 1, w, u]
                    and rises.get(self.blocks[j - 1, z, x]) == (x - u, z - w)
                    and self.empty[j + 1, w, u]
                ):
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
            (x, y, z), (u, v, w) = SHAFT
            basin = self.blocks[y - LOW : v - LOW + 1, z : w + 1, x : u + 1]
            basin[basin == self.water] = 0
            clear(*ACCESS)
        elif key in RELAYS:
            clear(*GATES[RELAYS[key]])
        elif key == "pier_key":
            for x, y, z in SALLY:
                clear((x, y, z - 2), (x, y + 1, z - 2))
        elif key == "heavy":
            # The rehearsal only supplies SZ-1. Both the recorded path and
            # the hint particles must use its two-block opening on return.
            x, y, z = POINTS[key]
            clear((x, y, z), (x, y + 1, z))
        elif key in GATES:
            clear(*GATES[key])
            if key == "evac":
                clear(*GATES["evac_exit"])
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

    parts, _ = detached(blocks, palette)
    if len(parts):
        y, z, x = np.unravel_index(parts[0], blocks[59 - LOW :].shape)
        raise ValueError(("detached structure", int(x), int(y) + 59, int(z)))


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
    assert blocks.shape == (HIGH - LOW + 1, D, W) and blocks.dtype == np.uint16
    assert len(data["zones"]) == 10 and len(data["berths"]) == 22
    assert len(data["tanks"]) == 12 and len(data["oneWayDoors"]) == 7 and len(ROUTE) == 11
    for x, y, z in data["doors"]:
        for h, half in enumerate(("lower", "upper")):
            assert f"half={half}" in palette[blocks[y + h - LOW, z, x]], ("door", x, y, z)
    for x in QUAY_CRANES:
        for i in (-3, 3):
            assert blocks[144 - LOW, 526, x + i] == palette.index("minecraft:ochre_froglight")
    assert not geometry.can(TOUCH["pier_key"])
    for i in range(1, 4):
        assert geometry.route(ANCHOR, TOUCH[f"key{i}"]), ("key", i)
    # Optional props must be accessible without crossing the lock that needs them.
    for i in range(1, 7):
        assert geometry.route(TOUCH["heavy"], TOUCH[f"sz{i}"]), ("charge", i)
    legs = []
    current = ANCHOR
    segments = []
    for index, (label, keys) in enumerate(ROUTE, 1):
        meters = 0
        for key in keys:
            goal = TOUCH[key]
            via = VIA.get(key, [])
            path = [current]
            for destination in [*via, goal]:
                segment = geometry.route(path[-1], destination)
                assert segment, (key, "disconnected", current, destination)
                path.extend(segment[1:])
            meters += len(path) - 1
            segments.append({"id": key, "step": index, "cells": path})
            current = goal
            if key == FAILURE:
                for i in range(1, 11):
                    assert geometry.route(goal, TOUCH[f"ep{i}"]), ("panel", i)
            geometry.open(key)
        legs.append({"step": index, "name": label, "keys": keys, "blocks": meters})
    for s in data["staircases"]:
        check_stairs(geometry, s)
    for x, y, z in data["oneWayDoors"]:
        assert geometry.route((x, y, z - 1), (x, y, z + 1)) == [(x, y, z - 1), (x, y, z), (x, y, z + 1)]
        assert geometry.blocks[y - LOW, z + 1, x] != geometry.plate
    assert not geometry.route(TOUCH["fork"], TOUCH["drain"])
    assert any(p in geometry.one_way for r in segments if r["id"] == "fork" for p in r["cells"])
    if isinstance(detail, list):
        detail.extend(segments)
    elif detail:
        Path(detail).write_text(json.dumps(segments, ensure_ascii=False), encoding="utf8")
    return legs
