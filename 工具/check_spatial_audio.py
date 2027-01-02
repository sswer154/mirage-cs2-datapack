"""Verify the positional CS2 clips without an audio decoder or a Minecraft install."""

import argparse
from pathlib import Path
from zipfile import ZipFile


ROOT = "assets/cs2/sounds/"
PACK = Path(__file__).resolve().parents[1] / "资源包" / "cs2_bomb_resourcepack.zip"
LOCAL_ONLY = {
    "round/t_win.ogg", "round/ct_win.ogg",
    "music/shuguang.ogg", "music/inhuman_mvp.ogg", "music/invasion_mvp.ogg",
    "music/umri_15s.ogg", "music/on_and_on_60s.ogg", "music/reimei_10s.ogg",
    "music/know_my_name_15s.ogg",
}


def channels(stream):
    # Vorbis' first packet starts after the Ogg page header and its lacing table.
    header = stream.read(27)
    if len(header) != 27 or header[:5] != b"OggS\x00" or header[5] != 2:
        raise ValueError("missing Ogg beginning-of-stream page")
    sizes = stream.read(header[26])
    data = stream.read(30)
    if not sizes or sizes[0] != 30 or len(data) != 30 or data[:11] != b"\x01vorbis" + bytes(4):
        raise ValueError("invalid Vorbis identification packet")
    return data[11]


def check(path):
    errors = []
    count = 0
    with ZipFile(path) as pack:
        for entry in pack.infolist():
            name = entry.filename
            if not name.startswith(ROOT) or not name.endswith(".ogg"):
                continue
            # Music and the per-listener round result announcements are non-spatial.
            if name.removeprefix(ROOT) in LOCAL_ONLY:
                continue
            count += 1
            try:
                with pack.open(entry) as stream:
                    actual = channels(stream)
                if actual != 1:
                    errors.append(f"{name} has {actual} channels, expected mono")
            except ValueError as exc:
                errors.append(f"{name} {exc}")
    if not count:
        errors.append(f"No positional sounds under {ROOT}")
    if errors:
        raise SystemExit("\n".join(errors))
    print(f"{count} positional Ogg Vorbis clips are mono.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pack", type=Path, nargs="?", default=PACK)
    check(parser.parse_args().pack)
