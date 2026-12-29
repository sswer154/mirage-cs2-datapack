"""Rotated sheds. Project onto local U/V, then sample a closed envelope on the block grid."""

from dataclasses import dataclass

from kit import gate
from world import AIR, DARK, FRAME, GLASS, IRON, MIST, PALE, PAVE, TEAL, TRIM, WHITE


@dataclass(frozen=True)
class Footprint:
    rows: dict
    cols: dict
    top: int

    def entrance(self, b, face, center, width=3, height=4, **kwargs):
        """Straight approach even at a step in the facade. Cut the full depth of the reveal."""
        side = face in ("west", "east")
        d = -1 if face in ("north", "west") else 1
        r = self.rows if side else self.cols

        def lip(k):
            return r[k][0 if d == -1 else -1]

        v = lip(center)
        for j in range(center - width // 2, center - width // 2 + width):
            a, c = sorted((lip(j) + d, v - 2 * d))
            if side:
                b.fill(a, 65, j, c, 64 + height, j, AIR)
                b.fill(a, 64, j, c, 64, j, PAVE)
            else:
                b.fill(j, 65, a, j, 64 + height, c, AIR)
                b.fill(j, 64, a, j, 64, c, PAVE)
        x, z = (v, center) if side else (center, v)
        gate(b, x, z, face, width, height, **kwargs)
        return x, z


def tilted(b, key, x, z, width, depth, top, *, band=TEAL, wall=PALE, glass=False, lit=False):
    """One-block setback every four. Orthogonal interiors fit inside the sawtooth line."""
    rows, cols = {}, {}
    # Half-widths in the (4,1),(-1,4) basis. Keep the exterior truss thickness constant.
    ru = int((17**0.5) * width / 2)
    rv = int((17**0.5) * depth / 2)
    hw = (4 * ru + rv) // 17 + 2
    hd = (4 * rv + ru) // 17 + 2
    for j in range(z - hd, z + hd + 1):
        for i in range(x - hw, x + hw + 1):
            u = 4 * (i - x) + (j - z)
            v = 4 * (j - z) - (i - x)
            if not (-ru <= u < ru and -rv <= v < rv):
                continue
            if j not in rows:
                rows[j] = [i, i]
            if i not in cols:
                cols[i] = [j, j]
            rows[j][1] = i
            cols[i][1] = j
            b.put(i, 64, j, TRIM if (u + ru) % 48 >= 4 and (v + rv) % 48 >= 4 else PAVE)
            # Hollow inside the shell, use darker columns to carry a continuous band.
            b.fill(i, 65, j, i, top - 1, j, AIR)
            du, dv = ru - abs(u), rv - abs(v)
            a, c = (v + rv, u + ru) if du <= dv else (u + ru, v + rv)
            pier = a % 32 < 5
            if min(du, dv) <= 5:
                b.fill(i, 65, j, i, top - 1, j, FRAME if pier else wall)
                if not pier and min(du, dv) <= 4:
                    if glass:
                        b.fill(i, 66, j, i, top - 3, j, GLASS if (a // 32) % 3 else MIST)
                        b.put(i, 71, j, DARK)
                    elif a % 32 in range(10, 26):
                        b.fill(i, 67, j, i, 68, j, MIST)
                        if top >= 77:
                            b.fill(i, top - 5, j, i, top - 4, j, GLASS)
                b.put(i, 65, j, DARK)
                b.put(i, top - 2, j, band)
                b.put(i, top - 1, j, IRON)
            # Inset rooflights with solid curbs and continuous under-roof ties.
            skylight = du > 20 and dv > 20 and 8 <= (u + ru) % 64 <= 15
            b.put(i, top, j, band if min(du, dv) < 9 else MIST if skylight else DARK)
            if (u + ru) % 64 < 5 and min(du, dv) > 5:
                b.put(i, top - 1, j, FRAME)
                if (v + rv) % 64 < 5 and max(width, depth) > 45:
                    b.put(i, top - 2, j, band)
                if lit and (v + rv) % 96 < 4 and dv > 25 and du > 25 and u % 4 == 0:
                    b.ceiling(i, 71, j, chain=top - 73)
    lowx, hi = min(cols), max(cols)
    lowz, end = min(rows), max(rows)
    b.site(key, lowx, lowz, hi - lowx + 1, end - lowz + 1, top)
    site = b.sites[-1]
    site.update(centerXZ=[x, z], footprint=[width, depth], slope=[4, 1])
    a, c = {"MOTOR": (695, 290), "PS": (238, 149)}.get(key, (x, z))
    b.sample(key, a, c)
    return Footprint(rows, cols, top)


def paint_sign(b, name, x, height, z, face, background=TEAL, color=WHITE):
    """Text on one real five-high band, tied to the wall behind the ends."""
    length = len(name) * 4 - 1
    if face in ("east", "west"):
        last = z + (1 if face == "west" else -1) * (length - 1)
        b.fill(x, height, min(z, last) - 1, x, height + 4, max(z, last) + 1, background)
    else:
        last = x + (1 if face == "south" else -1) * (length - 1)
        b.fill(min(x, last) - 1, height, z, max(x, last) + 1, height + 4, z, background)
    b.letters(name, x, height, z, face, color)
