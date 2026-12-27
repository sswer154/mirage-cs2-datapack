"""Encode a Rainport rigid model as a self-contained animated glTF 2.0 file.

Called by models.py. Derived from the V0.2 Scorchwing exporter.

Uses Python, NumPy and the two local PNG maps. All joint names are preserved.
Each vertex has a single bone influence, so the metal plates remain rigid.
Authoring coordinates are Y-up with 16 Blockbench units per world unit.
"""
import json
import math
from pathlib import Path
import struct

import numpy as np


BASE = Path(__file__).resolve().parent.parent
UNIT = 1.0 / 16
FLOAT, USHORT, UINT = 5126, 5123, 5125
VERTEX, INDEX = 34962, 34963
ZERO = np.zeros(3)
# Surface normal, texture-right and texture-down as signed axis indices.
# Blockbench stores the top and bottom direction flips in the UV rectangle.
ORIENTATIONS = {
    "north": (-3, -1, -2), "south": (3, 1, -2),
    "west": (-1, 3, -2), "east": (1, -3, -2),
    "up": (2, 1, 3), "down": (-2, 1, -3),
}


def array(v):
    return np.asarray(v, dtype=float)


def rotation_matrix(degrees):
    """Static Blockbench cube rotation, ZYX in the model's Y-up coordinates."""
    x, y, z = np.radians(degrees)
    sx, sy, sz = np.sin([x, y, z])
    cx, cy, cz = np.cos([x, y, z])
    return array([
        [cz*cy, cz*sy*sx - sz*cx, cz*sy*cx + sz*sx],
        [sz*cy, sz*sy*sx + cz*cx, sz*sy*cx - cz*sx],
        [-sy,   cy*sx,            cy*cx],
    ])


def orientation(degrees):
    """Blockbench animation deltas to glTF xyzw quaternions."""
    half = np.radians(degrees * [-1, -1, 1]) * .5
    sx, sy, sz = np.sin(half).T
    cx, cy, cz = np.cos(half).T
    q = np.column_stack((
        sx*cy*cz - cx*sy*sz, cx*sy*cz + sx*cy*sz,
        cx*cy*sz - sx*sy*cz, cx*cy*cz + sx*sy*sz,
    ))
    q /= np.linalg.norm(q, axis=1, keepdims=True)
    # Avoid long interpolations in importers that assume a consistent sign.
    crossings = np.sum(q[1:] * q[:-1], axis=1) < 0
    q[1:] *= np.cumprod(np.where(crossings, -1, 1))[:, None]
    return q


def rotation_samples(times, values):
    # glTF interpolates in quaternion space. Densify mixed-axis rotations
    # where a single slerp would diverge from the source linear Euler motion.
    pieces = []
    for a, b, start, end in zip(values, values[1:], times, times[1:]):
        delta = np.abs(b - a)
        limit = 7 if np.count_nonzero(delta > 1e-6) > 1 else 100
        count = max(1, math.ceil(float(delta.sum()) / limit))
        pieces.extend(start + (end-start)*k/count for k in range(count))
    pieces.append(times[-1])
    values = np.stack([np.interp(pieces, times, v) for v in values.T], axis=1)
    return pieces, orientation(values)


def axis(i):
    v = np.zeros(3)
    v[abs(i)-1] = 1 if i > 0 else -1
    return v


def face_geometry(element, resolution, inset=0.0):
    lo, hi = array(element["from"]), array(element["to"])
    radii = (hi - lo) * .5 + element.get("inflate", 0)
    if np.any(radii <= 0):
        raise ValueError(f"Degenerate cuboid {element['name']}")
    pivot = array(element["origin"])
    rot = rotation_matrix(element.get("rotation", ZERO))
    center = pivot + rot @ ((hi + lo)*.5 - pivot)
    for name, (n, u, v) in ORIENTATIONS.items():
        f = element["faces"][name]
        if f.get("texture") is None:
            continue
        if int(f["texture"]) != 0 or f.get("rotation", 0) != 0:
            raise ValueError(f"Unsupported face mapping on {element['name']}")
        normal, right, down = axis(n), axis(u), axis(v)
        anchor = center + rot @ (normal*radii)
        dx, dy = rot @ (right*radii), rot @ (down*radii)
        positions = array([anchor-dx-dy, anchor-dx+dy, anchor+dx+dy, anchor+dx-dy])
        u0, v0, u1, v1 = f["uv"]
        # Match the editor's 1/64 texel inset to avoid sampling a neighbour.
        if inset and element.get("box_uv"):
            du, dv = math.copysign(inset, u1-u0), math.copysign(inset, v1-v0)
            u0, v0, u1, v1 = u0+du, v0+dv, u1-du, v1-dv
        uv = array([[u0,v0], [u0,v1], [u1,v1], [u1,v0]]) / resolution
        if np.any(uv < 0) or np.any(uv > 1):
            raise ValueError(f"UV outside atlas on {element['name']}")
        yield positions * UNIT, rot @ normal, uv


class GLB:
    def __init__(self):
        self.binary = bytearray()
        self.doc = {
            "asset": {"version": "2.0", "generator": "Mirage Rainport rig exporter"},
            "scene": 0, "scenes": [], "nodes": [], "bufferViews": [],
            "accessors": [], "images": [], "textures": [], "materials": [],
        }

    def view(self, data, target=None):
        self.binary.extend(b"\0" * (-len(self.binary) % 4))
        rec = {"buffer": 0, "byteOffset": len(self.binary), "byteLength": len(data)}
        if target:
            rec["target"] = target
        self.binary.extend(data)
        self.doc["bufferViews"].append(rec)
        return len(self.doc["bufferViews"]) - 1

    def accessor(self, data, kind, component=FLOAT, target=None, bounds=False):
        arr = np.asarray(data, dtype={FLOAT:"<f4", USHORT:"<u2", UINT:"<u4"}[component])
        width = {"SCALAR":1, "VEC2":2, "VEC3":3, "VEC4":4, "MAT4":16}[kind]
        arr = arr.reshape(-1, width)
        if not len(arr) or not np.isfinite(arr).all():
            raise ValueError("Empty or non-finite glTF accessor")
        rec = {"bufferView": self.view(arr.tobytes(), target),
               "componentType": component, "count": len(arr), "type": kind}
        if bounds:
            rec.update(min=arr.min(axis=0).tolist(), max=arr.max(axis=0).tolist())
        self.doc["accessors"].append(rec)
        return len(self.doc["accessors"]) - 1

    def materials(self, directory, resolution, kind):
        self.doc["samplers"] = [{"magFilter": 9728, "minFilter": 9728,
                                 "wrapS": 33071, "wrapT": 33071}]
        for i, name in enumerate((kind,kind+"_emissive")):
            data = (directory / (name + ".png")).read_bytes()
            if data[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack(">II", data[16:24]) != tuple(resolution):
                raise ValueError(f"Incorrect PNG or atlas size for {name}")
            self.doc["images"].append({"name": name, "mimeType": "image/png",
                                       "bufferView": self.view(data)})
            self.doc["textures"].append({"source": i, "sampler": 0})
        self.doc["materials"].append({
            "name": "Rainport | weathered metal",
            "pbrMetallicRoughness": {"baseColorTexture": {"index": 0},
                                     "metallicFactor": .18, "roughnessFactor": .64},
            "emissiveTexture": {"index": 1}, "emissiveFactor": [1,1,1],
        })

    def encode(self):
        self.doc["buffers"] = [{"byteLength": len(self.binary)}]
        data = json.dumps(self.doc, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf8")
        data += b" " * (-len(data) % 4)
        payload = bytes(self.binary) + b"\0" * (-len(self.binary) % 4)
        return b"".join((
            struct.pack("<4sII", b"glTF", 2, 28 + len(data) + len(payload)),
            struct.pack("<I4s", len(data), b"JSON"), data,
            struct.pack("<I4s", len(payload), b"BIN\0"), payload,
        ))


def build_skin(glb, model, resolution):
    elements = {e["uuid"]: e for e in model["elements"] if e.get("export", True)}
    bones, bind, assigned = {}, [], {}
    nodes = glb.doc["nodes"]

    def visit(g, parent=ZERO):
        if not isinstance(g, dict) or np.any(array(g.get("rotation", ZERO)) != 0):
            raise ValueError("This rig expects nested groups without bind-pose rotations")
        pivot = array(g["origin"]) * UNIT
        node = {"name": g["name"], "translation": (pivot - parent).tolist()}
        joint = len(nodes)
        bones[g["uuid"]] = joint
        nodes.append(node)
        inverse = np.eye(4)
        inverse[:3, 3] = -pivot
        bind.append(inverse.T.flatten())  # glTF uses column-major matrices
        for child in g["children"]:
            if isinstance(child, dict):
                node.setdefault("children", []).append(visit(child, pivot))
            elif child in elements:
                if child in assigned:
                    raise ValueError(f"Duplicate cube binding {child}")
                assigned[child] = joint
        return joint

    if len(model["outliner"]) != 1:
        raise ValueError("Expected one root group")
    root = visit(model["outliner"][0])
    if assigned.keys() != elements.keys() or len(bones) > 65535:
        raise ValueError("Invalid skeleton or unbound cuboids")
    glb.doc["skins"] = [{
        "name": "Scorchwing rig", "skeleton": root,
        "joints": list(range(len(nodes))),
        "inverseBindMatrices": glb.accessor(bind, "MAT4"),
    }]

    positions, normals, texcoords, joints, indices = [], [], [], [], []
    for uid, e in elements.items():
        for pos, normal, uv in face_geometry(e, resolution, inset=1/64):
            base = len(positions)
            positions.extend(pos)
            normals.extend([normal]*4)
            texcoords.extend(uv)
            joints.extend([(assigned[uid], 0, 0, 0)] * 4)
            indices.extend((base, base+1, base+2, base, base+2, base+3))

    attrs = {
        "POSITION": glb.accessor(positions, "VEC3", target=VERTEX, bounds=True),
        "NORMAL": glb.accessor(normals, "VEC3", target=VERTEX),
        "TEXCOORD_0": glb.accessor(texcoords, "VEC2", target=VERTEX),
        "JOINTS_0": glb.accessor(joints, "VEC4", USHORT, VERTEX),
        "WEIGHTS_0": glb.accessor([(1,0,0,0)] * len(positions), "VEC4", target=VERTEX),
    }
    dtype = USHORT if len(positions) < 65536 else UINT
    tris = glb.accessor(indices, "SCALAR", dtype, INDEX)
    glb.doc["meshes"] = [{"name": "Scorchwing geometry", "primitives": [
        {"attributes": attrs, "indices": tris, "material": 0}
    ]}]
    mesh_node = len(nodes)
    nodes.append({"name": "Scorchwing surface", "mesh": 0, "skin": 0})
    glb.doc["scenes"].append({"name": "Scorchwing", "nodes": [root, mesh_node]})
    return bones


def animation_channels(animator, duration):
    paths = {"rotation": "rotation", "position": "translation", "scale": "scale"}
    tracks = {}
    for frame in animator.get("keyframes", []):
        if frame["channel"] not in paths or frame.get("interpolation", "linear") != "linear":
            raise ValueError(f"Unsupported key in {animator['name']}")
        path = paths[frame["channel"]]
        time = float(frame["time"])
        if time < 0 or time > duration + 1e-5:
            raise ValueError(f"Out-of-range key in {animator['name']} at {time}")
        if len(frame["data_points"]) != 1:
            raise ValueError(f"Split key in {animator['name']}")
        values = frame["data_points"][0]
        tracks.setdefault(path, {})[min(duration, time)] = [float(values[k]) for k in "xyz"]
    for path, keys in tracks.items():
        keys.setdefault(0., keys[min(keys)])
        keys.setdefault(duration, keys[max(keys)])
        times = sorted(keys)
        values = array([keys[t] for t in times])
        if path == "rotation":
            times, values = rotation_samples(array(times), values)
        if np.any(np.diff(np.asarray(times, dtype="<f4")) <= 0):
            raise ValueError(f"Overlapping clip keys in {animator['name']}")
        yield path, times, values


def build_clips(glb, model, bones):
    timelines = {}
    for clip in model.get("animations", []):
        duration = float(clip["length"])
        animation = {
            "name": clip["name"], "samplers": [], "channels": [],
            "extras": {"loop": clip.get("loop", "once"), "length": duration},
        }
        for uid, animator in clip["animators"].items():
            if animator.get("type", "bone") != "bone":
                continue
            joint = bones[uid]
            node = glb.doc["nodes"][joint]
            for path, times, values in animation_channels(animator, duration):
                if path == "translation":
                    # glTF translation includes the rest offset from the parent.
                    values = array(node["translation"]) + values * [-UNIT, UNIT, UNIT]
                if path == "scale" and (values <= 0).any():
                    raise ValueError(f"Nonpositive animated scale on {node['name']}")
                timeline = np.asarray(times, dtype="<f4").tobytes()
                if timeline not in timelines:
                    timelines[timeline] = glb.accessor(times, "SCALAR", bounds=True)
                output = glb.accessor(values, "VEC4" if path == "rotation" else "VEC3")
                sampler = len(animation["samplers"])
                animation["samplers"].append({"input": timelines[timeline], "output": output,
                                              "interpolation": "LINEAR"})
                animation["channels"].append({"sampler": sampler, "target": {"node": joint, "path": path}})
        if not animation["channels"]:
            raise ValueError(f"Empty animation {clip['name']}")
        glb.doc.setdefault("animations", []).append(animation)
