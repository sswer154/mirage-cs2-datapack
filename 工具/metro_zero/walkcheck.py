"""Reversible no-jump four-way walking for static vanilla Minecraft blockouts.

Input axes voxels[Y,Z,X]. A position is the integer XYZ of the first air cell
above a supporting block. Low slabs and straight stairs are modelled in half
steps. Width W is a transverse strip crossing each edge at the same grade;
turning it requires a full W by W landing. Odd widths straddle the route;
an even width uses one extra cell in the positive coordinate direction.

This is a conservative static graph, not an entity collision or AI simulator.
Unsupported decorative geometry is treated as an obstruction. Routes never
drop over ledges, swim, jump, use ladders, break props, or open implicit doors.
"""

from __future__ import annotations

import argparse
import gzip
import json
import math
import operator
import struct
from collections import OrderedDict, deque
from io import BytesIO
from pathlib import Path

import numpy as np

# +X, -X, +Z, -Z. Reversing a direction toggles the low bit.
FACING = ("east", "west", "south", "north")
VOID = 0
BLOCK = -1
GROUND = 1
SLAB = 2
STAIR = 3
NON_SOLID = {
    "air",
    "cave_air",
    "void_air",
    "structure_void",
    "light",
    "redstone_wire",
    "short_grass",
    "tall_grass",
    "fern",
    "large_fern",
    "dead_bush",
    "tripwire",
    "tripwire_hook",
    "vine",
    "glow_lichen",
    "sculk_vein",
    "rail",
    "detector_rail",
    "powered_rail",
    "activator_rail",
    "torch",
    "soul_torch",
    "wall_torch",
    "soul_wall_torch",
    "redstone_wall_torch",
    "redstone_torch",
    "lever",
    "ladder",
}
NON_FLOOR = {
    "water",
    "lava",
    "cobweb",
    "fire",
    "soul_fire",
    "powder_snow",
    "cactus",
    "cobblestone_wall",
    "iron_bars",
    "glass_pane",
    "chain",
    "end_rod",
    "lantern",
    "soul_lantern",
    "sea_pickle",
    "pointed_dripstone",
    "flower_pot",
    "grindstone",
    "anvil",
    "bell",
    "cauldron",
    "water_cauldron",
    "cake",
    "chest",
    "trapped_chest",
    "ender_chest",
    "scaffolding",
    "brewing_stand",
    "stonecutter",
    "hopper",
    "campfire",
    "soul_campfire",
    "lightning_rod",
    "candle",
    "amethyst_cluster",
    "bamboo",
    "iron_chain",
}
DECOR_SUFFIX = (
    "_pane",
    "_fence",
    "_fence_gate",
    "_wall",
    "_door",
    "_trapdoor",
    "_head",
    "_skull",
    "_candle",
    "_bed",
    "_cauldron",
    "_amethyst_bud",
    "_rod",
)


def _canonical(state):
    kind, sep, rest = str(state).partition("[")
    if ":" not in kind:
        kind = "minecraft:" + kind
    if not sep:
        return kind
    if not rest.endswith("]"):
        raise ValueError("malformed state: " + str(state))
    return kind + "[" + ",".join(sorted(rest[:-1].split(","))) + "]"


def _profile(state):
    kind, _, rest = _canonical(state).partition("[")
    if not kind.startswith("minecraft:"):
        return BLOCK
    name = kind[10:]
    data = dict(pair.split("=", 1) for pair in rest[:-1].split(",") if pair)
    if name in NON_SOLID or name.endswith(("_button", "_banner", "_sign", "_pressure_plate")):
        return VOID
    if name in NON_FLOOR or name.endswith(DECOR_SUFFIX) or name.startswith("potted_"):
        return BLOCK
    if name.endswith("_stairs"):
        if data.get("half", "bottom") == "top":
            return GROUND
        if data.get("shape", "straight") != "straight":
            return BLOCK
        return STAIR + FACING.index(data.get("facing", "north"))
    if name.endswith("_slab"):
        return SLAB if data.get("type", "bottom") == "bottom" else GROUND
    if name.endswith("_carpet") or name in ("moss_carpet", "snow"):
        # Thin trim must still have two empty cells overhead. Treat as a
        # walking surface only via the substrate below, never over a void.
        return VOID if name != "snow" or int(data.get("layers", "1")) <= 2 else BLOCK
    return GROUND


def _xyz(point):
    xyz = tuple(operator.index(v) for v in point)
    if len(xyz) != 3:
        raise ValueError("need three integers in x,y,z order")
    return xyz


def _box(b):
    a, z = map(_xyz, b)
    return tuple(map(min, a, z)), tuple(map(max, a, z))


def _read_schematic(path):
    """Independent read of the static Sponge v3 NBT layout, no writer imported."""
    with gzip.open(path, "rb") as f:
        stream = BytesIO(f.read())

    def take(n):
        if n < 0:
            raise ValueError("negative count")
        b = stream.read(n)
        if len(b) != n:
            raise ValueError("truncated schematic")
        return b

    def number(size):
        return int.from_bytes(take(size), "big", signed=True)

    def text():
        return take(int.from_bytes(take(2), "big")).decode("utf-8")

    def value(kind, depth=0):
        if depth > 32:
            raise ValueError("unsupported NBT nesting")
        if 1 <= kind <= 4:
            return number(1 << (kind - 1))
        if kind in (5, 6):
            return struct.unpack(">f" if kind == 5 else ">d", take(4 if kind == 5 else 8))[0]
        if kind == 7:
            return take(number(4))
        if kind == 8:
            return text()
        if kind == 9:
            typ, n = number(1), number(4)
            if n < 0 or n > 65536:
                raise ValueError("invalid NBT list length")
            return [value(typ, depth + 1) for _ in range(n)]
        if kind == 10:
            obj = {}
            while True:
                typ = number(1)
                if not typ:
                    return obj
                key = text()
                if key in obj:
                    raise ValueError("duplicate NBT key: " + key)
                obj[key] = value(typ, depth + 1)
        if kind in (11, 12):
            n = number(4)
            if n < 0 or n > 65536:
                raise ValueError("invalid NBT array length")
            return tuple(number(4 if kind == 11 else 8) for _ in range(n))
        raise ValueError(f"unsupported NBT tag {kind}")

    if number(1) != 10:
        raise ValueError("Sponge v3 needs a compound")
    root_name = text()
    root = value(10)
    if stream.read(1) or root_name or set(root) != {"Schematic"}:
        raise ValueError("invalid Sponge v3 root")
    s = root["Schematic"]
    if s["Version"] != 3 or s["DataVersion"] != 3955:
        raise ValueError("expected a Java 1.21.1 Sponge v3 schematic")
    if s.get("Entities") or s["Blocks"].get("BlockEntities"):
        raise ValueError("only static schematics without block entities are supported")
    shape = tuple(s[k] for k in ("Height", "Length", "Width"))
    states = s["Blocks"]["Palette"]
    if sorted(states.values()) != list(range(len(states))) or len(states) > 65536:
        raise ValueError("invalid palette")
    names = sorted(states, key=states.get)
    raw = s["Blocks"]["Data"]
    n = math.prod(shape)
    if min(shape) < 1 or len(raw) < n or len(raw) > n * 3:
        raise ValueError("invalid block count")
    indexes = np.empty(n, np.uint16)
    if len(raw) == n:
        a = np.frombuffer(raw, np.uint8)
        if a.max() >= 128:
            raise ValueError("truncated palette data")
        indexes[:] = a
    else:
        # Read actual VarInts one by one. Independent of NumPy writer shortcuts.
        offset = 0
        v = shift = 0
        for b in raw:
            v |= (b & 127) << shift
            if b & 128:
                shift += 7
                if shift > 14:
                    raise ValueError("oversized VarInt")
                continue
            if offset >= n or v >= len(names) or (shift and b == 0):
                raise ValueError("invalid palette reference")
            indexes[offset] = v
            offset += 1
            v = shift = 0
        if offset != n or shift:
            raise ValueError("truncated palette data")
    if indexes.max() >= len(names):
        raise ValueError("undefined palette entry")
    return indexes.reshape(shape), names, _xyz(s["Offset"])


class _Graph:
    """Sparse four-neighbour graph for one gate configuration."""

    def __init__(self, profiles, origin, exclusions):
        self.origin = origin
        h, z, x = self.shape = profiles.shape
        plane = x * z
        allowed = (profiles[:-2] > 0) & (profiles[1:-1] == VOID) & (profiles[2:] == VOID)
        for yslice, zslice, xslice in exclusions:
            low, high = max(0, yslice.start - 1), min(h - 2, yslice.stop - 1)
            if low < high:
                allowed[low:high, zslice, xslice] = False
        self.ids = ids = np.flatnonzero(allowed.ravel()).astype(np.int32) + plane
        n = len(ids)
        iy, iz, ix = np.unravel_index(ids, profiles.shape)
        self.xyz = np.column_stack([ix, iy, iz]).astype(np.int32) + np.array(origin, np.int32)
        blocks = profiles.ravel()
        surface = blocks[ids - plane]
        self.surface = surface
        extra = np.zeros(n, bool)
        live = iy < h - 2
        extra[live] = blocks[ids[live] + 2 * plane] == VOID
        lookup = np.full(profiles.size, -1, dtype=np.int32)
        lookup[ids] = np.arange(n, dtype=np.int32)
        self.edges = edges = np.full((n, 4), -1, np.int32)
        self.wide = {}
        self.unit = None
        self.shoulder = np.zeros((n, 4, 2), dtype=np.uint16)
        if not n:
            return
        for d, stride, inside in ((0, 1, ix < x - 1), (2, x, iz < z - 1)):
            near = ids + stride
            for dy in (-1, 0, 1):
                other = lookup[np.minimum(near + dy * plane, len(lookup) - 1)]
                valid = inside & (other >= 0)
                if dy:
                    # Lower side of an ascending edge must have head clearance
                    # while the character's body straddles the two cells.
                    valid &= extra if dy > 0 else extra[other]
                    a = ((surface == SLAB) | (surface == STAIR + (d ^ 1))).astype(np.int8)
                    b = ((surface[other] == SLAB) | (surface[other] == STAIR + d)).astype(np.int8)
                    valid &= np.abs(2 * dy + a - b) <= 1
                src = np.flatnonzero(valid)
                dst = other[valid]
                edges[src, d] = dst
                edges[dst, d ^ 1] = src

        # Number of continuous parallel edges in each shoulder, grouped by
        # identical source and target elevations with lateral walk links.
        for d in (0, 2):
            src = np.flatnonzero(edges[:, d] >= 0)
            dst = edges[src, d]
            for side, cross in enumerate((3 - d, 2 - d)):
                a, b = edges[src, cross], edges[dst, cross]
                valid = (a >= 0) & (b >= 0) & (iy[a] == iy[src]) & (iy[b] == iy[dst]) & (edges[a, d] == b)
                ptr = np.full(n, -1, np.int32)
                ptr[src[valid]] = a[valid]
                count = (ptr >= 0).astype(np.uint16)
                # Pointer doubling along monotonic rows of edges.
                while True:
                    active = np.flatnonzero(ptr >= 0)
                    if not len(active):
                        break
                    next_ids = ptr[active]
                    count[active] += count[next_ids]
                    ptr[active] = ptr[next_ids]
                self.shoulder[src, d, side] = count[src]
                self.shoulder[dst, d ^ 1, side] = count[src]

    def id_of(self, point):
        x, y, z = (v - o for v, o in zip(_xyz(point), self.origin))
        h, depth, w = self.shape
        if not (0 <= x < w and 0 <= z < depth and 0 <= y < h):
            return -1
        off = (y * depth + z) * w + x
        i = int(np.searchsorted(self.ids, off))
        return i if i < len(self.ids) and self.ids[i] == off else -1

    def candidates(self, pos, radius):
        x, y, z = _xyz(pos)
        if radius < 0:
            raise ValueError("negative endpoint radius")
        if radius == 0:
            i = self.id_of(pos)
            return [] if i < 0 else [i]
        dx, dy, dz = (self.xyz - [x, y, z]).T
        d2 = dx * dx + dz * dz
        ok = np.flatnonzero((dy == 0) & (d2 <= radius * radius))
        return ok[np.argsort(d2[ok], kind="stable")].tolist()

    def adjacency(self, width):
        width = operator.index(width)
        if not 1 <= width <= 64:
            raise ValueError("width must be an integer between 1 and 64")
        if width in self.wide:
            return self.wide[width]
        n = len(self.ids)
        valid = self.edges >= 0
        low, high = (width - 1) // 2, width // 2
        valid &= (self.shoulder[:, :, 0] >= low) & (self.shoulder[:, :, 1] >= high)
        turn = np.ones(n, bool)
        if width > 1:
            # Only allow changes of axis where a whole W×W same-level
            # landing exists. Straight stair travel does not require this.
            for d in range(4):
                pos = np.arange(n)
                for _ in range(low if d % 2 else high):
                    nxt = self.edges[pos, d]
                    turn &= valid[pos, d] & (self.xyz[pos, 1] == self.xyz[nxt, 1])
                    pos = nxt
        # State = node*2 + last travel axis; axis 0 is X, axis 1 is Z.
        adj = np.full((n, 2, 4), -1, np.int32)
        for d in range(4):
            axis = d // 2
            dest = self.edges[:, d] * 2 + axis
            adj[valid[:, d], axis, d] = dest[valid[:, d]]
            can_turn = valid[:, d] & turn
            adj[can_turn, 1 - axis, d] = dest[can_turn]
        self.wide[width] = adj.reshape(-1, 4).tolist()
        return self.wide[width]

    def shortest(self, starts, ends, width):
        if not starts or not ends:
            return []
        if operator.index(width) == 1:
            # Turns do not constrain single-file paths. Use one state per
            # support instead of duplicating the entire graph by axis.
            if self.unit is None:
                self.unit = self.edges.tolist()
            adj, goals, initial = self.unit, set(ends), starts
        else:
            adj = self.adjacency(width)
            goals = {2 * i + b for i in ends for b in (0, 1)}
            initial = [2 * i + b for i in starts for b in (0, 1)]
        previous = [-1] * len(adj)
        q = deque(initial)
        for s in initial:
            previous[s] = -2
        while q:
            cur = q.popleft()
            if cur in goals and (width == 1 or previous[cur] != -2 or any(k >= 0 for k in adj[cur])):
                rev = []
                while cur != -2:
                    rev.append(cur if width == 1 else cur // 2)
                    cur = previous[cur]
                return rev[::-1]
            for nxt in adj[cur]:
                if nxt >= 0 and previous[nxt] == -1:
                    previous[nxt] = cur
                    q.append(nxt)
        return []

    def detail(self, node_ids):
        if not node_ids:
            return {"distance": None, "bottleneck": None}
        points = self.xyz[node_ids]
        if len(node_ids) == 1:
            return {"distance": 0, "bottleneck": None, "rise": 0, "descent": 0, "turns": 0}
        delta = np.diff(points, axis=0)
        dx, dy, dz = delta.T
        directions = np.where(dx != 0, (dx < 0).astype(np.int8), 2 + (dz < 0).astype(np.int8))
        cross = self.shoulder[node_ids[:-1], directions].sum(axis=1) + 1
        minimum = int(cross.min())
        at = np.flatnonzero(cross == minimum)
        samples = [points[k].tolist() for k in at[:6]]
        return dict(
            distance=len(node_ids) - 1,
            bottleneck=minimum,
            narrow_samples=samples,
            start=points[0].tolist(),
            end=points[-1].tolist(),
            rise=int(dy[dy > 0].sum()),
            descent=-int(dy[dy < 0].sum()),
            turns=int((directions[1:] != directions[:-1]).sum()),
        )


class WalkMap:
    def __init__(self, voxels, palette, origin, *, cache_size=3):
        a = np.asarray(voxels)
        if a.ndim != 3 or a.dtype != np.uint16 or a.shape[0] < 3 or min(a.shape) < 1:
            raise ValueError("expected uint16 array in [Y,Z,X] order with Y >= 3")
        if a.size >= 2**31:
            raise ValueError("map too large for graph offset arithmetic")
        self.palette = tuple(_canonical(s) for s in palette)
        if not self.palette or a.max() >= len(self.palette):
            raise ValueError("undefined palette entry")
        self.voxels = np.ascontiguousarray(a)
        self.origin = _xyz(origin)
        self.dimensions = a.shape[2], a.shape[0], a.shape[1]
        self.maximum = tuple(n + k - 1 for n, k in zip(self.origin, self.dimensions))
        self._profiles = np.array([_profile(p) for p in self.palette], np.int8)[a]
        self.cache_size = max(1, int(cache_size))
        self._cache = OrderedDict()

    @classmethod
    def from_npz(cls, path, **opts):
        with np.load(path, allow_pickle=False) as z:
            if z["palette"].ndim != 1 or z["palette"].dtype.kind != "U":
                raise ValueError("expected an array of Unicode blockstates")
            if _canonical(z["palette"][0]) != "minecraft:air":
                raise ValueError("NPZ must have air at palette index 0")
            return cls(z["voxels"], z["palette"].tolist(), z["origin"], **opts)

    @classmethod
    def from_schem(cls, path, **opts):
        return cls(*_read_schematic(path), **opts)

    def compare_schem(self, path):
        """Verify decoded volume, paste offset, and every block after remapping state IDs."""
        a, states, origin = _read_schematic(path)
        if origin != self.origin:
            raise ValueError(f"Sponge Offset {origin} differs from NPZ {self.origin}")
        if a.shape != self.voxels.shape:
            raise ValueError(f"volume mismatch {a.shape} vs {self.voxels.shape}")
        vocabulary = {state: i for i, state in enumerate(self.palette)}
        if len(vocabulary) != len(self.palette):
            raise ValueError("duplicate canonical palette entries")
        remap = np.array([vocabulary.get(_canonical(s), -1) for s in states], np.int32)
        mismatch = remap[a] != self.voxels
        if mismatch.any():
            y, z, x = np.unravel_index(int(np.argmax(mismatch)), mismatch.shape)
            pos = tuple(int(c + lo) for c, lo in zip((x, y, z), origin))
            raise ValueError(
                f"{int(mismatch.sum())} different blocks, first at {pos}: "
                f"{self.palette[self.voxels[y, z, x]]} vs {states[a[y, z, x]]}"
            )
        return {
            "match": True,
            "cells": int(a.size),
            "origin": list(origin),
            "palette_size": len(states),
            "data_version": 3955,
            "version": 3,
        }

    def _slices(self, box):
        low, high = _box(box)
        if any(i < a or j > b for i, j, a, b in zip(low, high, self.origin, self.maximum)):
            raise ValueError(f"box {box} falls outside the map")
        x, y, z = (slice(i - a, j - a + 1) for i, j, a in zip(low, high, self.origin))
        return y, z, x

    def graph(self, open_boxes=(), closed_boxes=(), avoid_boxes=()):
        """Open removes volume; closed is a solid obstacle. Avoid excludes only foot positions."""
        key = tuple(tuple(sorted({_box(b) for b in g})) for g in (open_boxes, closed_boxes, avoid_boxes))
        if key in self._cache:
            self._cache.move_to_end(key)
            return self._cache[key]
        clear, block, avoid = key
        profiles = self._profiles.copy() if clear or block else self._profiles
        for b in clear:
            profiles[self._slices(b)] = VOID
        for b in block:
            profiles[self._slices(b)] = BLOCK
        graph = _Graph(profiles, self.origin, [self._slices(b) for b in avoid])
        self._cache[key] = graph
        if len(self._cache) > self.cache_size:
            self._cache.popitem(last=False)
        return graph

    def boundary(self, point):
        """Reachability diagnostic on the four vertical faces, using real geometry."""
        graph = self.graph()
        idx = graph.id_of(point)
        if idx < 0:
            raise ValueError(f"invalid boundary test origin {point}")
        if graph.unit is None:
            graph.unit = graph.edges.tolist()
        visited = bytearray(len(graph.ids))
        visited[idx] = 1
        queue = deque([idx])
        while queue:
            for nxt in graph.unit[queue.popleft()]:
                if nxt >= 0 and not visited[nxt]:
                    visited[nxt] = 1
                    queue.append(nxt)
        points = graph.xyz[np.frombuffer(visited, np.uint8).astype(bool)]
        x, _, z = points.T
        edge = (x == self.origin[0]) | (x == self.maximum[0]) | (z == self.origin[2]) | (z == self.maximum[2])
        return dict(
            reachable_cells=len(x),
            edge_cells=int(edge.sum()),
            edge_samples=points[edge][:8].tolist(),
            minimum=points.min(axis=0).tolist(),
            maximum=points.max(axis=0).tolist(),
        )

    def standable(self, point, **gate_state):
        return self.graph(**gate_state).id_of(point) != -1

    def route(self, start, end, *, width=1, start_radius=0, end_radius=0, **gate_state):
        graph = self.graph(**gate_state)
        indices = graph.shortest(
            graph.candidates(start, start_radius), graph.candidates(end, end_radius), width
        )
        return [tuple(p) for p in graph.xyz[indices].tolist()]

    def measure(
        self,
        start,
        end,
        *,
        width=1,
        start_radius=0,
        end_radius=0,
        audit_width=3,
        include_path=False,
        **gate_state,
    ):
        graph = self.graph(**gate_state)
        a = graph.candidates(start, start_radius)
        b = graph.candidates(end, end_radius)
        route = graph.shortest(a, b, width)
        result = dict(
            reachable=bool(route), width=width, valid_start=bool(a), valid_end=bool(b), **graph.detail(route)
        )
        if include_path:
            result["path"] = graph.xyz[route].tolist()
        if audit_width and audit_width != width:
            wide = graph.shortest(a, b, audit_width)
            result["other_width"] = audit_width
            result["other_distance"] = len(wide) - 1 if wide else None
        return result


def run_plan(m, plan, *, schem=None, include_paths=False):
    """Run exact, minimum, maximum, gate state, and no-bypass checks. See README."""
    if not isinstance(m, WalkMap):
        m = WalkMap.from_npz(m)
    if not isinstance(plan, dict):
        plan = json.loads(Path(plan).read_text(encoding="utf-8-sig"))
    points = plan.get("points", {})
    gates = plan.get("gates", {})
    defaults = plan.get("defaults", {})
    result = {"origin": list(m.origin), "size": list(m.dimensions), "cases": [], "failures": []}
    if schem is not None:
        result["schematic"] = m.compare_schem(schem)
        # Compute the graph on the actual decoded schematic for the independent check.
        m = WalkMap.from_schem(schem)
    result["supports"] = len(m.graph().ids)
    if "boundary_origin" in plan:
        result["boundary"] = m.boundary(points[plan["boundary_origin"]])

    def point(value):
        return points[value] if isinstance(value, str) else value

    def boxes(items):
        return [_box(gates[k] if isinstance(k, str) else k) for k in items]

    for k in ("origin", "size"):
        if k in plan and list(plan[k]) != result[k]:
            raise ValueError(f"expected {k} {plan[k]}, got {result[k]}")
    names = set()
    if not plan.get("cases"):
        raise ValueError("empty test plan")
    for case in plan["cases"]:
        case_id = case["id"]
        if case_id in names:
            raise ValueError(f"duplicate case {case_id}")
        names.add(case_id)
        opts = {**defaults, **case}
        gate_state = {
            "open_boxes": boxes(opts.get("open", [])),
            "closed_boxes": boxes(opts.get("closed", [])),
            "avoid_boxes": boxes(opts.get("avoid", [])),
        }
        if set(gate_state["open_boxes"]) & set(gate_state["closed_boxes"]):
            raise ValueError(f"{case_id}: a gate was requested both open and closed")
        width = opts.get("width", 1)
        expected = opts.get("expect", True)
        if not isinstance(expected, bool):
            raise TypeError(f"{case_id}: expect must be a boolean")
        state = m.measure(
            point(opts["start"]),
            point(opts["end"]),
            width=width,
            start_radius=opts.get("start_radius", 0),
            end_radius=opts.get("end_radius", 0),
            audit_width=opts.get("audit_width", 3 if width == 1 else 1),
            include_path=include_paths,
            **gate_state,
        )
        errors = []
        if not state["valid_start"]:
            errors.append("start not walkable")
        if not state["valid_end"]:
            errors.append("end not walkable")
        if state["reachable"] != expected:
            errors.append("unexpected bypass" if not expected else "route blocked")
        if state["reachable"] and expected:
            if state["distance"] < opts.get("min", 0):
                errors.append("unexpected shortcut")
            if state["distance"] > opts.get("max", math.inf):
                errors.append("route too long")
            for k in ("rise", "descent"):
                if k in opts and state[k] != opts[k]:
                    errors.append(f"wrong {k}")
            if opts.get("air_box") is not None:
                volume = m._slices(boxes([opts["air_box"]])[0])
                if opts.get("strict_air", False):
                    ids = m.voxels[volume]
                    air = np.array([v == "minecraft:air" for v in m.palette])
                    if not air[ids].all():
                        y, z, x = np.argwhere(~air[ids])[0]
                        where = [
                            int(v + i.start + o)
                            for v, i, o in zip((x, y, z), (volume[2], volume[0], volume[1]), m.origin)
                        ]
                        errors.append(f"gate mouth is not pure air: {m.palette[ids[y, z, x]]} at {where}")
                elif (m._profiles[volume] != VOID).any():
                    errors.append("gate mouth has obstructions")
        state.update(id=case_id, expected=expected, errors=errors, passed=not errors)
        result["cases"].append(state)
        if errors:
            result["failures"].append(case_id)
    result["total"] = len(result["cases"])
    result["passed"] = result["total"] - len(result["failures"])
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("map", help="NPZ with voxels, palette, and origin")
    parser.add_argument("plan", help="JSON plan")
    parser.add_argument("--schem", help="independently decode and check the corresponding Sponge v3 volume")
    parser.add_argument("--out", help="save JSON report")
    parser.add_argument("--paths", action="store_true", help="include all path vertices in report")
    args = parser.parse_args()
    result = run_plan(args.map, args.plan, schem=args.schem, include_paths=args.paths)
    if args.out:
        Path(args.out).write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"Checks: {result['passed']}/{result['total']} | standable cells: {result['supports']}")
    if "boundary" in result:
        boundary = result["boundary"]
        print(
            "Reachable support cells:", boundary["reachable_cells"], "| at map edge:", boundary["edge_cells"]
        )
    if args.schem:
        print("Independently decoded and compared", result["schematic"]["cells"], "positions.")
    for item in result["cases"]:
        if not item["passed"]:
            print(
                item["id"],
                item["errors"],
                "width",
                item["width"],
                "steps",
                item["distance"],
                "other width",
                item.get("other_width"),
                item.get("other_distance"),
            )
    return int(bool(result["failures"]))


if __name__ == "__main__":
    raise SystemExit(main())
