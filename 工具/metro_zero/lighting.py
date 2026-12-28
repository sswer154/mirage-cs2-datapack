"""Conservative no-skylight audit. Treat even glass as opaque, close all shutters."""

import json
from collections import deque

import numpy as np
from layout import P, gates, plan, spawns
from walkcheck import WalkMap


def reachable(v, items):
    g = WalkMap(v, items, plan["origin"]).graph()
    q = deque([g.id_of([0, 0, 0])])
    edges = g.edges.tolist()
    seen = {q[0]}
    while q:
        for n in edges[q.popleft()]:
            if n >= 0 and n not in seen:
                q.append(n)
                seen.add(n)
    return (g.xyz[sorted(seen)] - np.array(plan["origin"]))[:, [1, 2, 0]]


def light(v, items, pts):
    src = np.array(
        [
            15
            if p in ("sea_lantern", "glowstone", "shroomlight", "lantern") or p.endswith("froglight")
            else 12
            if p == "light"
            else 0
            for p in (i.split(":")[1].split("[")[0] for i in items)
        ],
        np.int8,
    )
    a = src[v]
    ok = (v == 0) | (a != 0)
    x0, y0, z0 = plan["origin"]
    for (x, y, z), (X, Y, Z) in gates.values():
        ok[y - y0 : Y - y0 + 1, z - z0 : Z - z0 + 1, x - x0 : X - x0 + 1] = False
    # Open gate planes have no occupiable interior in this version of the audit.
    free = ok[tuple(pts.T)]
    for n in range(14):
        r = a.copy()
        for axis in range(3):
            s = a.swapaxes(0, axis)
            t = r.swapaxes(0, axis)
            np.maximum(t[1:], s[:-1] - 1, out=t[1:])
            np.maximum(t[:-1], s[1:] - 1, out=t[:-1])
        r[~ok] = 0
        a = r
    val = a[tuple(pts.T)]
    print(
        "Standable",
        len(free),
        "open",
        int(free.sum()),
        "histogram",
        np.bincount(val[free], minlength=16).tolist(),
    )
    return pts[free], val[free]


def improve(m):
    v = m.v
    items = m.items
    pts = reachable(v, items)
    protected = set()
    for k, (x, y, z) in (P | spawns).items():
        for i in range(x - 1, x + 2):
            for j in range(z - 1, z + 2):
                for h in range(y, y + (5 if k in ("pylonN", "pylonS") else 3)):
                    protected.add((i, h, j))
    for (x, y, z), (X, Y, Z) in gates.values():
        for i in range(x, X + 1):
            for j in range(z, Z + 1):
                for h in range(y, Y + 1):
                    protected.add((i, h, j))
    changes = []
    for rnd in range(4):
        pos, lv = light(v, items, pts)
        target = pos[lv < 2]
        if not len(target):
            break
        done = np.zeros(len(target), bool)
        for i, (y, z, x) in enumerate(target):
            if done[i]:
                continue
            for h in (3, 4, 2, 1, 0):
                t = (int(x + m.x0), int(y + m.y0 + h), int(z + m.z0))
                if t in protected or any(v[y : y + h + 1, z, x]):
                    continue
                m.b(*t, "light[level=12,waterlogged=false]")
                changes.append(t)
                done |= np.abs(target - [y, z, x]).sum(1) <= max(0, 7 - rnd * 3)
                break
    pos, lv = light(v, items, pts)
    stats = dict(
        cells=len(pts),
        air=int(len(pos)),
        dark=int((lv == 0).sum()),
        level1=int((lv == 1).sum()),
        supplemental=len(changes),
        histogram=np.bincount(lv, minlength=16).tolist(),
    )
    (m.OUTPUT / "light.json").write_text(json.dumps(stats, indent=2), encoding="utf8")
    print(stats)
    if (lv == 0).any():
        raise ValueError("Unlit walking positions")
