"""Independent checks against the shipped client mesh and contact resources.

Run from any directory with Python 3.10+ and NumPy. No running client needed.
"""
import gzip
from pathlib import Path
import struct

import numpy as np


class Reader:
    def __init__(self, file, magic):
        self.stream = gzip.open(file, "rb")
        assert self.stream.read(4) == magic

    def read(self, fmt):
        return struct.unpack(">" + fmt, self.stream.read(struct.calcsize(">" + fmt)))

    def word(self):
        return self.stream.read(self.read("H")[0]).decode("ascii")

    def close(self):
        assert self.stream.read(1) == b""
        self.stream.close()


def load_rig(blob):
    stream = Reader(blob, b"SCW1")
    joints = []
    for j in range(stream.read("H")[0]):
        parent, x, y, z, faces, _ = stream.read("h3fHH")
        quads = np.frombuffer(stream.stream.read(faces * 92), ">f4").reshape(faces, 23)
        xyz = quads[:, 3:].reshape(-1, 5)[:, :3].astype(float)
        joints.append((parent, (x, y, z), xyz))
    clips = {}
    for _ in range(stream.read("H")[0]):
        name = stream.word()
        length, loop, count = stream.read("f?H")
        tracks = []
        for _ in range(count):
            bone, kind, samples = stream.read("HBH")
            size = 5 if kind == 1 else 4
            keys = np.frombuffer(stream.stream.read(size * samples * 4), ">f4").reshape(-1, size)
            tracks.append((bone, kind, keys.astype(float)))
        clips[name] = (length, loop, tracks)
    stream.close()
    return joints, clips


def client_bounds(joints, tracks, seconds):
    # Reconstruct the renderer's transform at this time using the client
    # binary instead of the GLB or the contact baker's partition function.
    local = np.repeat(np.eye(4)[None, :, :], len(joints), axis=0)
    local[:, :3, 3] = [j[1] for j in joints]
    scale = np.ones((len(joints), 3))
    for j, kind, keys in tracks:
        sample = [np.interp(seconds, keys[:, 0], column) for column in keys[:, 1:].T]
        if kind == 0:
            local[j, :3, 3] = sample
        elif kind == 2:
            scale[j] = sample
        else:
            x, y, z, w = sample / np.linalg.norm(sample)
            cross = np.array([[0, -z, y], [z, 0, -x], [-y, x, 0]])
            local[j, :3, :3] += 2 * (w * cross + cross @ cross)
    local[:, :3, :3] *= scale[:, None, :]
    vertices = []
    for i, (parent, _, mesh) in enumerate(joints):
        if parent != -1:
            local[i] = local[parent] @ local[i]
        # GLB v0.2 joint IDs for ignition and exhaust lights, never collidable.
        if i not in (23, 24, 28, 33, 40, 45):
            vertices.append(mesh @ local[i, :3, :3].T + local[i, :3, 3])
    vertices = np.concatenate(vertices)
    return vertices.min(axis=0), vertices.max(axis=0)


def first_contact(boxes, index, height):
    lo, hi = boxes[:, :3], boxes[:, 3:]
    point = lo[index] + (hi[index] - lo[index]) * [.5, height, .5]
    origin = np.array([point[0], 1.6, point[2] - 15])
    delta = point - origin
    delta[delta == 0] = 1e-10
    a, b = (lo - origin) / delta, (hi - origin) / delta
    near, far = np.minimum(a, b).max(axis=1), np.maximum(a, b).min(axis=1)
    t = np.where((near < far) & (near >= 0) & (near <= 1), near, np.inf)
    assert np.isfinite(t.min())
    return t.argmin()


def run():
    root = Path(__file__).resolve().parents[1] / "src/main/resources"
    joints, clips = load_rig(root / "assets/cs2scorchwing/models/entity/scorchwing.bin.gz")
    stream = Reader(root / "scorchwing/parts.bin.gz", b"SWP1")
    count, number = stream.read("HH")
    groups = [stream.word() for _ in range(count)]
    assert groups[:7] == ["head", "engine_l", "engine_r", "core", "body", "wing_l", "wing_r"]
    assert set(groups) == set(groups[:7]) and number == len(clips) == 22
    frames = checks = rays = 0
    for _ in range(number):
        name = stream.word()
        length, expected_loop, tracks = clips.pop(name)
        n, loop = stream.read("H?")
        assert loop == expected_loop and n == round(length * 20) + 1
        frames += n
        data = np.frombuffer(stream.stream.read(n * count * 12), ">i2").reshape(n, count, 6) / 1024.
        assert (data[:, :, :3] <= data[:, :, 3:]).all()
        for k in (0, 1, n // 2, n - 2, n - 1):
            bottom, top = client_bounds(joints, tracks, k * length / (n - 1))
            assert np.allclose(data[k, :, :3].min(axis=0), bottom, atol=.00101), (name, k)
            assert np.allclose(data[k, :, 3:].max(axis=0), top, atol=.00101), (name, k)
            checks += 1
        # Front-on 15-block test. Aim below the jaw when targeting the core.
        for idx, h, actions in [(0, .5, ("stun", "breath", "hover")),
                                (1, .5, ("stun", "overheat", "salvo")),
                                (2, .5, ("stun", "overheat", "salvo")),
                                (3, .2, ("overheat", "rage"))]:
            if name in actions:
                for k, boxes in enumerate(data):
                    assert groups[first_contact(boxes, idx, h)] == groups[idx], (name, k, idx)
                    rays += 1
    stream.close()
    assert not clips
    print(f"OK: {number} clips, {count} regions, {frames} poses, "
          f"{checks} mesh comparisons, {rays} first-contact rays.")


if __name__ == "__main__":
    run()
