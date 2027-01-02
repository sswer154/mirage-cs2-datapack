"""Adversarial reachability on the shipped voxels, separate from the ordinary walking trace.

Each bit in a row identifies an X at a particular feet height and Z. The queue holds
sets of player positions. Broaden the actual jump envelope: include diagonal starts,
one-block rises, four empty blocks before landing, free falls, and side movement in
flight. A jump still needs an unbroken two-block channel. Ladders support ascent
even if a jump only touches the bottom rung. Treat the sea as swimmable throughout.
"""

from collections import deque

import numpy as np
from bounds import CURTAINS, assignments, warehouse_mask
from plan import (
    ACCESS,
    BOSS_STAND,
    CIVILIANS,
    FOX,
    GARRISON,
    GATES,
    POINTS,
    SALLY,
    SCAV,
    SHAFT,
    TANKS,
    pavement,
    sump_span,
)
from walk import SKIP, TOUCH
from world import ANCHOR, LOW, D, W

WIDTH = W // 8


def pack_rows(mask):
    encoded = np.packbits(mask, axis=-1, bitorder="little").reshape(-1, WIDTH)
    return [int.from_bytes(r, "little") for r in encoded]


def run(row, floor):
    """Complete a level corridor in logarithmic time, without crossing a blocked cell."""
    right = left = floor
    shift = 1
    while shift < W:
        more = row | (row << shift & left) | (row >> shift & right)
        if more == row:
            break
        row = more
        left &= left << shift
        right &= right >> shift
        shift *= 2
    return row


class Reach:
    def __init__(self, blocks, palette):
        types = [s[10:].split("[")[0] for s in palette]
        # Two extra air layers above the drawing keep the topmost crane traversable.
        data = np.pad(blocks, ((0, 3), (0, 0), (0, 0)))
        thin = SKIP | {"ladder", "chain", "water", "lever", "cobweb", "lantern", "iron_trapdoor"}
        empty = np.array([t in thin for t in types])[data]
        space = empty[:-1] & empty[1:]
        climb = data[:-1] == (types.index("ladder") if "ladder" in types else -1)
        wet = data[:-1] == types.index("water")
        feet = space & (climb | wet)
        # Treat a slab, stair, narrow ledge or trapdoor as a full landing opportunity.
        # Landing on the surface of water leads into the liquid as well.
        solid = np.array(
            [t not in SKIP | {"water", "lever", "chain", "cobweb", "ladder"} for t in types]
        )[data]
        feet[1:] |= space[1:] & solid[:-2]
        self.space = pack_rows(space)
        self.feet = pack_rows(feet)
        self.climb = pack_rows(climb | wet)
        self.visited = [0] * len(self.space)
        self.wet = pack_rows(wet)

    def flood(self, start=ANCHOR):
        x, y, z = start
        startrow = (y - LOW) * D + z
        if not self.feet[startrow] & (1 << x):
            raise ValueError(("no footing", start))
        queue = deque([startrow])
        pending = {startrow: 1 << x}
        reached = self.visited
        space, feet, climb = self.space, self.feet, self.climb

        def land(j, m):
            fresh = m & feet[j] & ~reached[j]
            if fresh:
                if j in pending:
                    pending[j] |= fresh
                else:
                    pending[j] = fresh
                    queue.append(j)

        def fall(j, m):
            while m and j >= 0:
                land(j, m)
                m &= ~feet[j]
                j -= D
                if j >= 0:
                    m &= space[j]

        while queue:
            row = queue.popleft()
            pos = pending.pop(row) & ~reached[row]
            if not pos:
                continue
            pos = run(pos, feet[row]) & ~reached[row]
            reached[row] |= pos
            z = row % D
            # Flat movement and ordinary drops, plus swimming and vertical ladders.
            wide = pos | (pos << 1) | (pos >> 1)
            for i in range(row - int(z > 0), row + 1 + int(z < D - 1)):
                fall(i, wide & space[i])
            grab = climb[row] & pos
            if grab:
                if row + D < len(space):
                    land(row + D, grab)
                if row >= D:
                    land(row - D, grab)
            if row + D >= len(space):
                continue
            # Move up one cell and stay airborne for at most five grid transitions.
            # Each step may also drift sideways. Solid lintels stop a rising player.
            airborne = pos & space[row + D]
            if not airborne:
                continue
            top = row + D
            wave = {top: airborne}
            for _ in range(5):
                spread = {}
                for band, m in wave.items():
                    near = m | (m >> 1) | (m << 1)
                    for other in range(band - int(band % D > 0), band + 1 + int(band % D < D - 1)):
                        w = near & space[other]
                        if w:
                            spread[other] = spread.get(other, 0) | w
                if not spread:
                    break
                for band, m in spread.items():
                    fall(band, m)
                wave = spread
        raw = b"".join(bits.to_bytes(WIDTH, "little") for bits in reached)
        return np.unpackbits(
            np.frombuffer(raw, dtype=np.uint8).reshape(-1, D, WIDTH), axis=2, bitorder="little"
        ).view(np.bool_)


def open_phase(b, phase):
    """Mutate a scratch volume only. The patrol doors all count as open once released."""

    def region(p, q, only_water=False):
        x, y, z = p
        a, h, c = q
        v = b.blocks[y - LOW : h + 1 - LOW, z : c + 1, x : a + 1]
        if only_water:
            v[v == b.code("water[level=0]")] = 0
        else:
            v[:] = 0

    if phase in GATES:
        region(*GATES[phase])
        if phase == "evac":
            region(*GATES["evac_exit"])
            for left, right in CURTAINS:
                x, y, z = left
                a, _h, c = right
                b.fill(x, y, z, a, 59, c, "water[level=0]")
                region((x, 60, z), right)
    elif phase == "drain":
        region(*SHAFT, True)
        region(*ACCESS)
    elif phase == "pier_key":
        for x, y, z in SALLY:
            region((x, y, z - 2), (x, y + 1, z))
    else:
        raise ValueError(phase)


def prove(b, verbose=False):
    """Revisit the initial map and all seven releases. The caller supplies a disposable copy."""
    zones = assignments()
    exterior = zones == 0
    armory = np.zeros_like(exterior)
    armory[266:269, 755:760] = True
    armory[269:274, 754:760] = True
    pump = np.zeros_like(exterior)
    pump[150:153, 261:269] = True
    pump[153:159, 266:269] = True
    bottom = np.zeros_like(pump)
    for row in range(SHAFT[0][2], SHAFT[1][2] + 1):
        left, right = sump_span(row)
        bottom[row, left : right + 1] = True
    pump |= bottom
    safe = np.zeros_like(exterior)
    safe[348:361, 622:647] = True
    safe[358:367, 621:630] = True
    yard = (zones == 8) | (zones == 9)
    warehouses = warehouse_mask(zones.shape)
    conditions = [
        ("locked", "key1", None),
        ("armory_lock", "gear", armory),
        ("d3", "second", safe | (zones == 5)),
        ("heavy", "kit", zones == 6),
        ("pump_gate", "drain", pump),
        ("drain", "pier_key", None),
        ("pier_key", "fork", yard),
        ("evac", "exit", zones == 10),
    ]
    results = []
    for i, (stage, _, _) in enumerate(conditions):
        if i:
            open_phase(b, stage)
        search = Reach(b.blocks, b.palette)
        nodes = search.flood()
        seen = nodes.any(axis=0)
        assert not np.any(seen & exterior), ("perimeter", stage, np.argwhere(seen & exterior)[:5])
        assert not np.any(seen[[0, -1]]) and not np.any(seen[:, [0, -1]])
        assert not any(a & c for a, c in zip(search.visited, search.wet)), ("wet access", stage)
        for j, (name, k, zone) in enumerate(conditions):
            x, y, z = TOUCH[k]
            assert bool(nodes[y - LOW, z, x]) == (i >= j), (stage, name, k)
            if i < j and zone is not None:
                # A roof above a door isn't an interior. Check the room below
                # the slab, and the full height of the adjoining outdoor zones.
                if name in ("armory_lock", "pump_gate"):
                    restricted = nodes[60 - LOW : 69 - LOW].any(axis=0) & zone
                elif name == "d3":
                    restricted = (nodes[65 - LOW : 69 - LOW].any(axis=0) & safe) | (seen & (zones == 5))
                else:
                    restricted = seen & zone
                assert not restricted.any(), ("bypass", stage, name, np.argwhere(restricted)[:5])
        # Check below the pitched roofs, even after the gates open. No
        # release makes a corridor through the D3 hangar or the three sheds.
        interior = nodes[65 - LOW : 69 - LOW].any(axis=0) & warehouses
        assert not interior.any(), ("warehouse", stage, np.argwhere(interior)[:5])
        for entry in ("armory_a", "armory_c"):
            x, y, z = POINTS[entry]
            assert nodes[y - LOW, z, x], ("public entrance", entry, stage)
        if i < 5:
            assert not nodes[62 - LOW : 65 - LOW, bottom].any(), ("intake bypass", stage)
        for x, z, d, h in TANKS:
            if d == 19:
                continue
            k = d // 2
            assert not nodes[h + 1 - LOW, z - k : z - k + d, x - k : x - k + d].any(), ("tank roof", x, z)
        if i == len(conditions) - 1:
            actors = [(x, z) for _, _, x, z, _ in FOX] + GARRISON + CIVILIANS + SCAV
            x, y, z = BOSS_STAND
            assert nodes[y - LOW, z, x] and b.at(x, y + 1, z) == "air", ("boss stand", BOSS_STAND)
            for x, z in actors:
                assert nodes[pavement(x, z) + 1 - LOW, z, x], ("inaccessible reference", x, z)
            for sample in b.lighting:
                x, y, z = sample["eye"]
                assert nodes[y - 1 - LOW, z, x] and b.at(x, y, z) == "air", ("bad light sample", sample)
        stats = {"phase": stage, "reachable": int(nodes.sum())}
        results.append(stats)
        if verbose:
            print(stage, stats["reachable"], "positions. Forbidden access 0")
    return results
