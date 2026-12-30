"""Six-face structure audit using slice-at-a-time component labels."""

import numpy as np
from world import LOW


def structural(grid):
    """Label face-connected parts. Exclude sea, invisible boundaries and the substrate.
    A one-slice overlap suffices. Links only to the already-seen negative faces.
    """
    # Each slice is a sorted list of solid cells, avoiding a full-volume integer mask.
    shape = grid.shape
    k = np.flatnonzero(grid).astype("int32")
    z, x = grid.shape[1:]
    ids = np.zeros(z * x + 1, "i4")
    pred = np.arange(len(k) + 1, dtype="i4")
    runs = np.arange(len(k) + 1, dtype="i4")
    levels = np.searchsorted(k, np.arange(1 + shape[0]) * x * z)

    def root(ids):
        while True:
            nearest = pred[ids]
            if np.array_equal(ids, nearest):
                return ids
            ids = nearest

    def unify(p, q):
        left, right = p, q
        while len(left):
            a = root(left)
            b = root(right)
            sel = a != b
            if not sel.any():
                break
            a = a[sel]
            b = b[sel]
            high = np.maximum(a, b)
            low = np.minimum(a, b)
            pred[high] = low
            lost = pred[high] != low
            left = pred[high[lost]]
            right = low[lost]

    for y in range(shape[0]):
        s, t = levels[y : y + 2]
        if s == t:
            ids[:] = 0
            continue
        ix = k[s:t] - y * x * z
        nodes = runs[s + 1 : t + 1]
        below = ids[ix]
        ids[:] = 0
        ids[ix] = nodes
        if not y:
            pred[nodes] = 0
            continue
        pred[nodes[below > 0]] = pred[below[below > 0]]
        for offset in (1, x):
            other = ids[np.where(ix % x == 0, -1, ix - 1) if offset == 1 else np.maximum(-1, ix - x)]
            cross = (other > 0) & (pred[nodes] != pred[other])
            a = nodes[cross]
            b = other[cross]
            unify(a, b)
    while True:
        q = pred[pred]
        if np.array_equal(q, pred):
            break
        pred = q
    return k[pred[1:] != 0], pred[1:][pred[1:] != 0]


def detached(g, palette, base=59, low=LOW):
    v = g[base - low :]
    valid = np.ones(len(palette), bool)
    for i, p in enumerate(palette):
        if p.removeprefix("minecraft:").split("[")[0] in ("air", "water", "barrier"):
            valid[i] = False
    solid = valid[v]
    return structural(solid)
