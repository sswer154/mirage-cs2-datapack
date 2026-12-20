"""Extract the Rainport #1184 presets from the repository's deathmatch shop.

Run with Python 3.10+ after changing a source preset. Pass --check to detect drift.
Only typed item arguments go into the mod. No command, team tag, or shop price is copied.
"""
import argparse
import json
from pathlib import Path
import re

MODULE = Path(__file__).resolve().parents[1]
SHOP = MODULE.parents[1] / "数据包/cs2_bomb_datapack/data/cs2/function/deathmatch/shop/items"
OUTPUT = MODULE / "src/main/resources/scorchwing/port_guns.json"
POOL = {
    "primary": ("scar_full", "qbz191", "aug", "fnfal", "mp5", "p90", "vector", "xm1014", "sks", "awm", "lewis", "m249"),
    "secondary": ("p320", "cz75", "deagle"),
}


def extract(slot: str, key: str) -> str:
    source = (SHOP / f"{key}.mcfunction").read_text(encoding="utf-8-sig")
    pattern = rf"\brun cs2shop buy_gun {slot} \d+ (tacz:modern_kinetic_gun\[minecraft:custom_data=\{{.+\}}\])$"
    items = re.findall(pattern, source, re.MULTILINE)
    marker = f"cs2_{slot}_gun:1b,"
    if len(items) != 1 or items[0].count(marker) != 1 or items[0].count('GunId:"') != 1:
        raise ValueError(f"Unexpected {slot} preset in {key}.mcfunction")
    # Some shop presets contain {} in unused slots, which is not a valid attachment item.
    return re.sub(r"Attachment[A-Z_]+:\{\},", "", items[0].replace(marker, ""))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    presets = {key: extract(slot, key) for slot, keys in POOL.items() for key in keys}
    data = json.dumps(presets, ensure_ascii=False, indent=2) + "\n"
    if args.check:
        if OUTPUT.read_text(encoding="utf-8") != data:
            raise SystemExit(f"Stale Rainport presets. Regenerate with python {Path(__file__).name}")
    else:
        OUTPUT.write_text(data, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
