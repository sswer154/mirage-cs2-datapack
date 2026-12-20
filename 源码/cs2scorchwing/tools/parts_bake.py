"""Bake server-safe animated hit regions. Python 3.10+, NumPy, Pillow.
Run next to bake_scorchwing.py with the same GLB. Units are blocks.
"""
import argparse
import gzip
from pathlib import Path
import struct

import numpy as np

from bake_scorchwing import unpack_glb


def partition(nodes, positions, joints):
    # Map rigid GLB cubes to contact groups. Keep split lobes separate so a shot
    # can pass beneath a wing or between two legs. The open core's sliding
    # shields count as armour (body). Fire and exhaust never receive hits.
    regions = {}
    for i in range(0, len(positions), 24):
        x, _, z = positions[i:i+24].mean(axis=0)
        bone = nodes[joints[i]]["name"]
        if bone.startswith(("fx_", "throat_fire")):
            continue
        if bone == "head" or bone.startswith("head_vent"):
            region = ("head", "snout" if z < -4.0 else "skull")
        elif bone == "jaw":
            region = ("head", "jaw")
        elif bone == "core":
            region = ("core", "core")
        elif bone.startswith("core_shield"):
            region = ("body", bone)
        elif bone.startswith(("engine_", "lift_nozzle")):
            side = "l" if x < 0 else "r"
            region = ("engine_" + side, "intake" if z < 0 else "exhaust")
        elif bone.startswith(("wing_", "vane_")):
            side = "l" if x < 0 else "r"
            region = ("wing_" + side, bone)
        elif bone.startswith(("fore", "hind")):
            region = ("body", bone[:4] + bone[-1] + ("_upper" if "leg" in bone else "_lower"))
        elif bone.startswith("neck"):
            region = ("body", "neck" + str(int(bone[-1]) // 2))
        elif bone.startswith(("tail_", "rudder")):
            region = ("body", "tail" + str((int(bone[-1])-1)//3 if bone.startswith("tail") else 2))
        else:
            region = ("body", "chest" if z < .4 else "back")
        regions.setdefault(region, []).extend(range(i, i+24))
    first = [("head", "snout"), ("engine_l", "intake"), ("engine_r", "intake"), ("core", "core"),
             ("body", "chest"), ("wing_l", "wing_l"), ("wing_r", "wing_r")]
    return {r: regions[r] for r in first + sorted(regions.keys() - set(first))}


def bake(path, target):
    model, _, get = unpack_glb(path)
    skin = model["skins"][0]
    count = len(skin["joints"])
    assert skin["joints"] == list(range(count))
    nodes = model["nodes"][:count]
    parent = {child: j for j, n in enumerate(nodes) for child in n.get("children", [])}
    bind = np.asarray(get(skin["inverseBindMatrices"])).reshape(count, 4, 4).transpose(0, 2, 1)
    attrs = model["meshes"][0]["primitives"][0]["attributes"]
    pos = np.array(get(attrs["POSITION"]))
    joints = np.asarray(get(attrs["JOINTS_0"]))[:, 0]
    assert all(w == (1, 0, 0, 0) for w in get(attrs["WEIGHTS_0"]))
    regions = partition(nodes, pos, joints)
    # Use the same local axes, normalized quaternion interpolation and parent
    # multiplication as the renderer. Sample once per server tick.
    data = bytearray(b"SWP1" + struct.pack(">HH", len(regions), len(model["animations"])))

    def text(s):
        b = s.encode("ascii")
        data.extend(struct.pack(">H", len(b)) + b)

    for group, _ in regions:
        text(group)
    offsets = np.cumsum([0] + [len(v) for v in regions.values()][:-1])
    order = np.concatenate(list(regions.values()))
    bone_ids = joints[order]
    vertices = pos[order]
    frames = 0
    for clip in model["animations"]:
        length = clip["extras"]["length"]
        name = clip["name"].split(".")[-1]
        steps = round(length * 20)
        assert abs(steps - length * 20) < .0001
        ticks = np.linspace(0, length, steps + 1)
        frames += len(ticks)
        text(name)
        data.extend(struct.pack(">H?", len(ticks), clip["extras"]["loop"] == "loop"))
        local = np.zeros((len(ticks), count, 4, 4))
        local[:, :, 3, 3] = 1
        local[:, :, :3, 3] = [node["translation"] for node in nodes]
        scales = np.ones((len(ticks), count, 3))
        q = np.zeros((len(ticks), count, 4))
        q[:, :, 3] = 1
        for channel in clip["channels"]:
            sample = clip["samplers"][channel["sampler"]]
            assert sample["interpolation"] == "LINEAR"
            times = np.asarray(get(sample["input"])).reshape(-1)
            values = np.asarray(get(sample["output"]))
            series = np.array([np.interp(ticks, times, v) for v in values.T]).T
            bone, prop = channel["target"]["node"], channel["target"]["path"]
            if prop == "translation":
                local[:, bone, :3, 3] = series
            elif prop == "scale":
                scales[:, bone] = series
            else:
                assert prop == "rotation" and np.all((values[1:] * values[:-1]).sum(1) >= 0)
                q[:, bone] = series / np.linalg.norm(series, axis=1)[:, None]
        x, y, z, w = np.moveaxis(q, 2, 0)
        rotation = np.stack([1-2*(y*y+z*z), 2*(x*y-z*w), 2*(x*z+y*w),
                             2*(x*y+z*w), 1-2*(x*x+z*z), 2*(y*z-x*w),
                             2*(x*z-y*w), 2*(y*z+x*w), 1-2*(x*x+y*y)], axis=-1)
        local[:, :, :3, :3] = rotation.reshape(*x.shape, 3, 3) * scales[:, :, None, :]
        for j in range(1, count):
            local[:, j] = local[:, parent[j]] @ local[:, j]
        for transforms in local @ bind:
            r = transforms[bone_ids]
            world = (r[:, :3, :3] @ vertices[:, :, None]).squeeze(-1) + r[:, :3, 3]
            # Quantize outwards for sub-1/1024-block error and no lost corners.
            lo = np.floor(np.minimum.reduceat(world, offsets, axis=0)*1024)
            hi = np.ceil(np.maximum.reduceat(world, offsets, axis=0)*1024)
            bounds = np.concatenate([lo, hi], axis=1)
            assert np.isfinite(bounds).all() and abs(bounds).max() < 32767
            data.extend(bounds.astype(">i2").tobytes())
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(gzip.compress(data, mtime=0))
    print(f"{len(regions)} boxes, {len(model['animations'])} clips, {frames} frames "
          f"({target.stat().st_size:,} bytes)")


if __name__ == "__main__":
    module = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("glb", nargs="?", type=Path, default=module.parents[2] / "Mirage-Scorchwing-v02/Scorchwing.glb")
    parser.add_argument("--output", type=Path, default=module / "src/main/resources/scorchwing/parts.bin.gz")
    args = parser.parse_args()
    bake(args.glb, args.output)
