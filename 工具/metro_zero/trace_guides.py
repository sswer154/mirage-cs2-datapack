"""Verify visible plan polylines and adjacent one-block climb risks.

The movement contract is in walkcheck.py. This optional, stricter visual audit
checks the actual route overlay, plus a conservative adjacent-step model that
can expose easy climbs. It is not a full jump or swimming simulation.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
from collections import deque
from itertools import pairwise
from pathlib import Path

import numpy as np
from walkcheck import VOID, WalkMap, _box


def _line(points):
    """Sample nearest cell centres along the same interpolation as build_viewer."""
    for (x, z), (a, b) in pairwise(points):
        n = max(abs(x - a), abs(z - b))
        if n:
            for i in range(n + 1):
                yield math.floor(x + (a - x) * i / n + 0.5), math.floor(z + (b - z) * i / n + 0.5)


def trace_line(m, cut, points):
    if cut.shape != (m.dimensions[2], m.dimensions[0]):
        raise ValueError("cut must be [Z,X]")
    graph = m.graph()
    ox, oy, oz = m.origin
    last = None
    blocked, breaks = [], []
    samples = 0
    fresh = 0
    diagonals = 0
    for x, z in _line(points):
        samples += 1
        if x < ox or x > m.maximum[0] or z < oz or z > m.maximum[2]:
            raise ValueError(f"guide point outside volume at {x},{z}")
        y = int(cut[z - oz, x - ox]) - 4
        p = (x, y, z)
        idx = graph.id_of(p)
        if last and last[0] == p:
            continue
        fresh += 1
        if idx < 0:
            states = [
                m.palette[m.voxels[k - oy, z - oz, x - ox]] if oy <= k <= m.maximum[1] else "outside"
                for k in (y - 1, y, y + 1)
            ]
            blocked.append(dict(point=p, floor=states[0], feet=states[1], head=states[2]))
        elif last and last[1] >= 0:
            (a, _, b), prev = last
            edge = graph.edges[prev]
            if a != x and b != z:
                # The route uses diagonal guides; a real four-way transition
                # must fit through at least one of their two elbow cells.
                diagonals += 1
                ok = any(t >= 0 and idx in graph.edges[t] for t in edge)
            else:
                ok = idx in edge
            if not ok:
                breaks.append([last[0], p])
        last = p, idx
    return dict(
        samples=samples,
        consecutive_points=fresh,
        diagonals=diagonals,
        blocked=blocked,
        blocked_count=len(blocked),
        disconnected=breaks,
        passed=bool(fresh) and not blocked and not breaks,
    )


def _potential_edges(m):
    """Superset of no-jump walking. Adjacent one-block steps need headroom."""
    graph = m.graph()
    h, d, w = m.voxels.shape
    plane = d * w
    ids = graph.ids
    y, z, x = np.unravel_index(ids, m.voxels.shape)
    lookup = np.full(m.voxels.size, -1, np.int32)
    lookup[ids] = np.arange(len(ids), dtype=np.int32)
    ceiling = np.zeros(len(ids), bool)
    inside = y < h - 2
    ceiling[inside] = m._profiles.ravel()[ids[inside] + 2 * plane] == VOID
    edge = graph.edges.copy()
    for axis, stride, within in ((0, 1, x < w - 1), (2, w, z < d - 1)):
        for step in (-1, 1):
            dst = lookup[np.minimum(len(lookup) - 1, ids + stride + step * plane)]
            possible = within & (dst >= 0) & (ceiling if step > 0 else ceiling[dst])
            src = np.flatnonzero(possible)
            valid = dst[src]
            edge[src, axis] = valid
            edge[valid, axis ^ 1] = src
    return edge.tolist()


def _flood(start, adj, masked):
    reached = bytearray(len(adj))
    if masked[start]:
        return np.frombuffer(reached, np.uint8).astype(bool)
    reached[start] = 1
    q = deque([start])
    while q:
        for k in adj[q.popleft()]:
            if k >= 0 and not masked[k] and not reached[k]:
                reached[k] = 1
                q.append(k)
    return np.frombuffer(reached, np.uint8).astype(bool)


def climb_probe(m, start, end, gates, drain=None):
    graph = m.graph()
    a, b = graph.id_of(start), graph.id_of(end)
    if min(a, b) < 0:
        raise ValueError("climb origin and destination must be walkable")
    adj = _potential_edges(m)
    reachable = _flood(a, adj, bytearray(len(adj)))
    pts = graph.xyz[reachable]
    if not reachable[b]:
        raise ValueError("base route missing in climb probe")
    x, y, z = graph.xyz.T
    broken = []
    for name, box in gates.items():
        lo, hi = _box(box)
        blocked = (x >= lo[0]) & (x <= hi[0]) & (z >= lo[2]) & (z <= hi[2]) & (y >= lo[1] - 1) & (y <= hi[1])
        if blocked[a] or blocked[b]:
            raise ValueError(f"{name} overlaps a campaign endpoint")
        if _flood(a, adj, bytearray(blocked))[b]:
            broken.append(name)
    edge = (x == m.origin[0]) | (x == m.maximum[0]) | (z == m.origin[2]) | (z == m.maximum[2])
    border = graph.xyz[edge & reachable]
    result = dict(
        reachable_cells=len(pts),
        minimum=pts.min(axis=0).tolist(),
        maximum=pts.max(axis=0).tolist(),
        edge_cells=len(border),
        edge_samples=border[:8].tolist(),
        gate_count=len(gates),
        potential_bypasses=broken,
        passed=not broken and not len(border),
    )
    if drain:
        # A lower glass or solid channel floor can become an unintended
        # path between bridges even with both side rails fully intact.
        lower = reachable & (y < drain["y"])
        inside = np.zeros_like(lower)
        for (a, b), (u, v) in pairwise(drain["spine"]):
            dx, dz = u - a, v - b
            t = np.clip(((x - a) * dx + (z - b) * dz) / max(1, dx * dx + dz * dz), 0, 1)
            inside |= (x - a - t * dx) ** 2 + (z - b - t * dz) ** 2 <= (drain["flume"] + 0.75) ** 2
        candidates = lower & inside
        entries = [
            (graph.xyz[other].tolist(), graph.xyz[k].tolist())
            for k in np.flatnonzero(candidates)
            for other in adj[k]
            if other >= 0 and not candidates[other]
        ]
        result["lower_flume_cells"] = int(candidates.sum())
        result["lower_flume_entries"] = len(entries)
        result["lower_flume_samples"] = entries[:12]
        result["passed"] &= not candidates.any()
    return result


def inspect(npz, source, schem=None):
    plan = json.loads(Path(source).read_text(encoding="utf-8-sig"))
    m = WalkMap.from_npz(npz)
    with np.load(npz, allow_pickle=False) as raw:
        cut = raw["cut"]
    if tuple(plan["origin"]) != m.origin or tuple(plan["size"]) != m.dimensions:
        raise ValueError("plan coordinates do not match")
    report = {"sha256": hashlib.sha256(Path(npz).read_bytes()).hexdigest()}
    if schem:
        report["schematic"] = m.compare_schem(schem)
        m = WalkMap.from_schem(schem)
    guides = {k: trace_line(m, cut, plan[k]) for k in ("route", "bypass") if plan.get(k)}
    report["guides"] = guides
    probe = climb_probe(
        m, plan["points"]["start"], plan["points"]["archon"], plan["gates"], plan.get("drain")
    )
    report["climb"] = probe
    report["passed"] = all(c["passed"] for c in guides.values()) and probe["passed"]
    return report


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("map")
    cli.add_argument("source", help="MetroZero-施工坐标.json")
    cli.add_argument("--schem")
    cli.add_argument("--out")
    args = cli.parse_args()
    result = inspect(args.map, args.source, args.schem)
    if args.out:
        Path(args.out).write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    for name, guide in result["guides"].items():
        print(
            name,
            guide["samples"],
            "samples",
            guide["blocked_count"],
            "blocked",
            len(guide["disconnected"]),
            "breaks",
        )
    print(
        "Adjacent one-block step probe:",
        {k: v for k, v in result["climb"].items() if not k.endswith("_samples")},
    )
    return int(not result["passed"])


if __name__ == "__main__":
    raise SystemExit(main())
