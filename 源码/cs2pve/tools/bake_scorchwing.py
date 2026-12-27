"""Pack Scorchwing.glb or --roster <Rainport-V06/models> for NeoForge. Python 3.10+, Pillow."""
import argparse
import gzip
import io
import json
import math
from pathlib import Path
import struct

from PIL import Image

ROSTER = ("volatile", "bulwark", "hunter", "cinder", "spotter", "winch", "breaker")
PORT_CLIPS = {"idle", "walk", "attack", "windup", "skill", "stun", "hit", "death"}


def unpack_glb(path):
    data = path.read_bytes()
    assert struct.unpack_from("<4sII", data) == (b"glTF", 2, len(data))
    length, kind = struct.unpack_from("<I4s", data, 12)
    assert kind == b"JSON" and data[length + 24:length + 28] == b"BIN\0"
    model = json.loads(data[20:20 + length])
    blob = memoryview(data)[28 + length:]

    def view(index):
        item = model["bufferViews"][index]
        assert item["buffer"] == 0 and "byteStride" not in item
        start = item.get("byteOffset", 0)
        return blob[start:start + item["byteLength"]]

    def accessor(index):
        item = model["accessors"][index]
        count = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}[item["type"]]
        fmt = {5123: "H", 5125: "I", 5126: "f"}[item["componentType"]]
        assert not item.get("byteOffset", 0) and "sparse" not in item
        values = list(struct.iter_unpack(f"<{count}{fmt}", view(item["bufferView"])))
        assert len(values) == item["count"]
        return values

    textures = {i["name"]: bytes(view(i["bufferView"])) for i in model["images"]}
    return model, textures, accessor


def pack(path, output, entity="scorchwing"):
    model, textures, get = unpack_glb(path)
    glow = Image.open(io.BytesIO(textures[entity + "_emissive"]))
    assert glow.mode == "RGB" and glow.size == Image.open(io.BytesIO(textures[entity])).size
    names = [anim["name"].split(".")[-1] for anim in model.get("animations", [])]
    required = {"hover"} if entity == "scorchwing" else PORT_CLIPS
    if missing := required.difference(names):
        raise ValueError(f"Missing clips in {path}: {sorted(missing)}")
    if len(names) != len(set(names)):
        raise ValueError(f"Duplicate clip names in {path}")
    skin = model["skins"][0]
    count = len(skin["joints"])
    assert skin["joints"] == list(range(count))
    nodes = model["nodes"][:count]
    if entity == "bulwark" and sum(n["name"] == "shield" for n in nodes) != 1:
        raise ValueError("Bulwark must have one detachable shield")
    parents = {j: i for i, node in enumerate(nodes) for j in node.get("children", [])}
    bind = get(skin["inverseBindMatrices"])
    assert all(m[:12] == (1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0) and m[15] == 1 for m in bind)
    mesh = model["meshes"][0]["primitives"][0]
    pos, normals, uv, joints, weights = (
        get(mesh["attributes"][key]) for key in ("POSITION", "NORMAL", "TEXCOORD_0", "JOINTS_0", "WEIGHTS_0"))
    indices = get(mesh["indices"])
    assert len(pos) % 24 == 0 and len(indices) == len(pos) * 3 // 2
    assert all(w == (1, 0, 0, 0) for w in weights)
    faces = [[] for _ in nodes]
    for i in range(0, len(pos), 4):
        assert [indices[i * 3 // 2 + k][0] - i for k in range(6)] == [0, 1, 2, 0, 2, 3]
        assert all(joints[k] == joints[i] and normals[k] == normals[i] for k in range(i, i + 4))
        j = joints[i][0]
        # Rigid geometry only. Move into joint space once, before any animated transforms.
        values = list(normals[i])
        for k in range(i, i + 4):
            values.extend(pos[k][d] + bind[j][12 + d] for d in range(3))
            values.extend(uv[k])
        us, vs = zip(*uv[i:i + 4])
        box = (math.floor(min(us) * glow.width), math.floor(min(vs) * glow.height),
               math.ceil(max(us) * glow.width), math.ceil(max(vs) * glow.height))
        emits = glow.crop(box).getbbox() is not None
        faces[j].append((emits, values))

    # Big-endian fields mirror DataInputStream. Emissive quads come first in each joint.
    # Keep the original boss asset byte-compatible. SCW2 also names the joints
    # so detached equipment can be skipped without hard-coding a joint index.
    named = entity != "scorchwing"
    packed = bytearray(b"SCW2" if named else b"SCW1")

    def put(fmt, *values):
        packed.extend(struct.pack(">" + fmt, *values))

    def text(name):
        data = name.encode("ascii")
        put("H", len(data))
        packed.extend(data)

    put("H", count)
    for j, node in enumerate(nodes):
        parent = parents.get(j, -1)
        assert -1 <= parent < j and (parent == -1) == (j == 0)
        assert "rotation" not in node and "scale" not in node
        if named:
            text(node["name"])
        put("h3fHH", parent, *node["translation"], len(faces[j]), sum(f[0] for f in faces[j]))
        for _, values in sorted(faces[j], key=lambda f: not f[0]):
            put("23f", *values)

    put("H", len(model["animations"]))
    for name, anim in zip(names, model["animations"]):
        extra = anim["extras"]
        text(name)
        put("f?H", extra["length"], extra["loop"] == "loop", len(anim["channels"]))
        for channel in anim["channels"]:
            target = channel["target"]
            sampler = anim["samplers"][channel["sampler"]]
            assert sampler["interpolation"] == "LINEAR"
            times = [v[0] for v in get(sampler["input"])]
            values = get(sampler["output"])
            assert len(values) == len(times) >= 2 and times[0] == 0
            assert all(a < b for a, b in zip(times, times[1:]))
            kind = ("translation", "rotation", "scale").index(target["path"])
            if kind == 1:
                assert all(sum(x*y for x, y in zip(a, b)) >= 0 for a, b in zip(values, values[1:]))
            put("HBH", target["node"], kind, len(times))
            for time, value in zip(times, values):
                put("5f" if kind == 1 else "4f", time, *value)

    out = output / f"models/entity/{entity}.bin.gz"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(gzip.compress(packed, mtime=0))
    tex = output / "textures/entity"
    tex.mkdir(parents=True, exist_ok=True)
    for name in (entity, entity + "_emissive"):
        (tex / (name + ".png")).write_bytes(textures[name])
    print(f"{entity}: {count} joints, {len(pos)//4} quads ({sum(e for fs in faces for e, _ in fs)} emissive), "
          f"{len(model['animations'])} clips, {out.stat().st_size:,} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    module = Path(__file__).resolve().parents[1]
    source = parser.add_mutually_exclusive_group()
    source.add_argument("glb", nargs="?", type=Path)
    source.add_argument("--roster", type=Path, help="Root containing <entity>/<entity>.glb")
    parser.add_argument("--out", type=Path, default=module / "src/main/resources/assets/cs2scorchwing")
    args = parser.parse_args()
    if args.roster:
        for entity in ROSTER:
            pack(args.roster / entity / f"{entity}.glb", args.out, entity)
    else:
        pack(args.glb or module.parents[2] / "Mirage-Scorchwing-v02/Scorchwing.glb", args.out)
