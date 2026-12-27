"""Sponge schematic v3 for static Java 1.21.1 block volumes (Python 3.10+, NumPy).

array[y,z,x], palette[0] == "minecraft:air"; origin is the xyz offset
of array[0,0,0] from the paste target. Only trusted, static schematics.
"""

import gzip
import io
import operator
import re
import struct
from pathlib import Path

import numpy as np

VERSION = 3955
_STATE = re.compile(r"minecraft:[a-z0-9_/.-]+(?:\[[a-z0-9_]+=[a-z0-9_.-]+(?:,[a-z0-9_]+=[a-z0-9_.-]+)*\])?")


def _states(source):
    palette = [s if ":" in s else "minecraft:" + s for s in source]
    if not 1 <= len(palette) <= 65536 or palette[0] != "minecraft:air":
        raise ValueError("need 1..65536 states with air at index 0")
    if len(set(palette)) != len(palette):
        raise ValueError("duplicate state")
    for s in palette:
        if not _STATE.fullmatch(s):
            raise ValueError("bad vanilla state: " + s)
        if "[" in s:
            keys = [p.split("=")[0] for p in s.split("[")[1][:-1].split(",")]
            if len(set(keys)) != len(keys):
                raise ValueError("repeated property: " + s)
    return palette


def _xyz(point):
    try:
        values = tuple(operator.index(v) for v in point)
    except TypeError as exc:
        raise ValueError("expected integer xyz coordinates") from exc
    if len(values) != 3 or any(not -(1 << 31) <= v < (1 << 31) for v in values):
        raise ValueError("expected three signed 32-bit xyz coordinates")
    return values


def _encode(array):
    # A palette index uses up to three little-endian base-128 digits.
    data = array.ravel(order="C")
    if data.max() < 128:
        return data.astype(np.uint8).tobytes()
    out = bytearray()
    for start in range(0, data.size, 1 << 20):
        a = data[start : start + (1 << 20)]
        more, last = a >= 128, a >= 16384
        b = np.empty((a.size, 3), dtype=np.uint8)
        b[:, 0] = (a & 127) | (more.astype(np.uint8) << 7)
        b[:, 1] = ((a >> 7) & 127) | (last.astype(np.uint8) << 7)
        b[:, 2] = a >> 14
        out.extend(b[np.column_stack((np.ones(a.size, bool), more, last))].tobytes())
    return bytes(out)


def _decode(blob, count):
    raw = np.frombuffer(blob, dtype=np.uint8)
    if not count <= len(raw) <= 3 * count or raw[-1] >= 128:
        raise ValueError("bad length or truncated varint")
    if len(raw) == count:
        if raw.max() >= 128:
            raise ValueError("wrong block count")
        return raw.astype(np.uint16)
    values = np.empty(count, dtype=np.uint16)
    pos = written = 0
    while pos < len(raw):
        chunk = raw[pos : pos + (1 << 20)]
        ends = np.flatnonzero(chunk < 128)
        if not len(ends) or written + len(ends) > count:
            raise ValueError("bad varint stream")
        sizes = np.diff(ends, prepend=-1)
        if sizes.max() > 3 or (chunk[ends[sizes > 1]] == 0).any() or (chunk[ends[sizes == 3]] > 3).any():
            raise ValueError("non-canonical or overflowing uint16 varint")
        starts = ends - sizes + 1
        ids = (chunk[starts] & 127).astype(np.uint16)
        for k in (1, 2):
            keep = sizes > k
            ids[keep] |= (chunk[starts[keep] + k] & 127).astype(np.uint16) << (7 * k)
        values[written : written + len(ends)] = ids
        written += len(ends)
        pos += int(ends[-1]) + 1
    if written != count:
        raise ValueError("wrong block count")
    return values


def _string(s):
    # NBT modified UTF-8 matches UTF-8 on non-null BMP text, including Chinese.
    if "\0" in s or any(ord(ch) > 0xFFFF for ch in s):
        raise ValueError("use a BMP filename or pass name= explicitly")
    text = s.encode("utf-8")
    return struct.pack(">H", len(text)) + text


def _tag(kind, name, value):
    return bytes([kind]) + _string(name) + value


def _metadata(w, h, d, origin, anchor, name):
    start = tuple(a + b for a, b in zip(origin, anchor))
    maximum = tuple(v + n - 1 for v, n in zip(start, (w, h, d)))
    return dict(
        name=name,
        dimensions=(w, h, d),
        origin=origin,
        anchor=anchor,
        minimum=start,
        maximum=maximum,
        version=3,
        data_version=VERSION,
    )


def write_schem(path, array, palette, origin, *, name=None, anchor=(0, 0, 0)):
    """Write a .schem. Return metadata; coordinates are xyz, bounds inclusive."""
    path = Path(path)
    name = path.stem if name is None else name
    a = np.asarray(array)
    if a.ndim != 3 or a.dtype != np.uint16 or not 0 < min(a.shape) <= max(a.shape) <= 32767:
        raise ValueError("expected uint16[y,z,x] with dimensions 1..32767")
    h, d, w = a.shape
    origin, anchor = _xyz(origin), _xyz(anchor)
    states = _states(palette)
    if a.max() >= len(states):
        raise ValueError("array contains an undefined palette index")
    packed = _encode(a)
    fields = [
        _tag(3, "Version", struct.pack(">i", 3)),
        _tag(3, "DataVersion", struct.pack(">i", VERSION)),
        *(_tag(2, k, struct.pack(">h", v)) for k, v in zip(("Width", "Height", "Length"), (w, h, d))),
        _tag(11, "Offset", struct.pack(">4i", 3, *origin)),
        _tag(
            10,
            "Metadata",
            _tag(8, "Name", _string(name))
            + _tag(10, "WorldEdit", _tag(11, "Origin", struct.pack(">4i", 3, *anchor)) + b"\0")
            + b"\0",
        ),
    ]
    ids = b"".join(_tag(3, state, struct.pack(">i", i)) for i, state in enumerate(states)) + b"\0"
    data = (
        _tag(10, "Palette", ids)
        + _tag(7, "Data", struct.pack(">i", len(packed)) + packed)
        + _tag(9, "BlockEntities", struct.pack(">Bi", 10, 0))
        + b"\0"
    )
    fields.append(_tag(10, "Blocks", data))
    nbt = _tag(10, "", _tag(10, "Schematic", b"".join(fields) + b"\0") + b"\0")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(gzip.compress(nbt, compresslevel=6, mtime=0))
    return _metadata(w, h, d, origin, anchor, name)


def _read_nbt(path):
    # Only the subset emitted above. Refuse unhandled tags rather than dropping data.
    f = io.BytesIO(gzip.decompress(Path(path).read_bytes()))

    def take(n):
        if n < 0:
            raise ValueError("negative NBT length")
        b = f.read(n)
        if len(b) != n:
            raise ValueError("truncated NBT")
        return b

    def i32():
        return int.from_bytes(take(4), "big", signed=True)

    def string():
        return take(int.from_bytes(take(2), "big")).decode("utf-8")

    def compound():
        result = {}
        while t := take(1)[0]:
            key = string()
            if key in result:
                raise ValueError("duplicate NBT tag " + key)
            if t == 2:
                value = int.from_bytes(take(2), "big", signed=True)
            elif t == 3:
                value = i32()
            elif t == 7:
                value = take(i32())
            elif t == 8:
                value = string()
            elif t == 9 and take(1)[0] in (0, 10) and i32() == 0:
                value = []
            elif t == 10:
                value = compound()
            elif t == 11 and i32() == 3:
                value = tuple(i32() for _ in range(3))
            else:
                raise ValueError("unsupported NBT type or data in " + key)
            result[key] = value
        return result

    if take(3) != b"\x0a\0\0":
        raise ValueError("missing unnamed root compound")
    root = compound()
    if f.read(1) or set(root) != {"Schematic"}:
        raise ValueError("malformed Sponge v3 root")
    return root["Schematic"]


def read_schem(path, *, return_metadata=False):
    """Return (uint16[y,z,x], list[str], xyz_offset) plus optional metadata."""
    s = _read_nbt(path)
    if s["Version"] != 3 or s["DataVersion"] != VERSION:
        raise ValueError("expected Java 1.21.1, Sponge v3")
    if s.get("Entities") or s.get("Biomes") or s["Blocks"].get("BlockEntities"):
        raise ValueError("only static schematics supported")
    w, h, d = (s[k] for k in ("Width", "Height", "Length"))
    if not 0 < min(w, h, d) <= max(w, h, d) <= 32767:
        raise ValueError("bad dimensions")
    meta = s.get("Metadata", {})
    origin = _xyz(s["Offset"])
    anchor = _xyz(meta.get("WorldEdit", {}).get("Origin", (0, 0, 0)))
    ids = s["Blocks"]["Palette"]
    if sorted(ids.values()) != list(range(len(ids))):
        raise ValueError("non-contiguous palette")
    states = _states(sorted(ids, key=ids.get))
    array = _decode(s["Blocks"]["Data"], h * d * w).reshape(h, d, w)
    if array.max() >= len(states):
        raise ValueError("invalid block index")
    result = (array, states, origin)
    if return_metadata:
        return result + (_metadata(w, h, d, origin, anchor, meta.get("Name", "")),)
    return result
