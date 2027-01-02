"""只读核对潮汐补给站的定案商品表、死斗来源和发布文件（Python 3.11+）。"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
import tomllib
from zipfile import BadZipFile, ZipFile

from release_manifest import project_version


ROOT = Path(__file__).resolve().parents[1]
PACK = ROOT / "数据包/cs2_bomb_datapack"
DATA = PACK / "data/cs2"
PAGES = {"rifles": 1, "smg": 2, "sniper": 3, "dmr": 3, "shotguns": 4, "mg": 5, "pistols": 6}
SLOTS = {f"A{i:02}": slot for i, slot in enumerate((10, 11, 12, 19, 20, 21, 28, 29, 30, 37, 38, 39), 1)}
SLOTS.update(B01=14, B02=15)
# 实测后定案的挑战商品表。运行时仍由数据包控制，展示名只从死斗分类页读取。
STOCK = {
    "A01": ("m16", "M16A4（全息）", 1, 550),
    "A02": ("zk383", "ZK-383", 1, 650),
    "A03": ("p90", "P90", 1, 750),
    "A04": ("m249", "M249", 3, 1250),
    "A05": ("scar_full", "满改 SCAR-L", 3, 1400),
    "A06": ("fnfal", "FN FAL", 3, 1500),
    "A07": ("qbz191", "191式突击步枪", 5, 2150),
    "A08": ("aug", "AUG突击步枪", 5, 2250),
    "A09": ("lewis", "刘易斯轻机枪", 5, 2350),
    "A10": ("xm1014_full", "满改 M1014", 8, 3300),
    "A11": ("qbz95", "95式班用机枪", 8, 3500),
    "A12": ("mg42", "MG42", 8, 3900),
    "B01": ("p320", "P320", 1, 300),
    "B02": ("cz75", "CZ75", 3, 750),
}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def menu_index():
    """按物品函数键查找来源。汇总页会重复展示同一商品，不参与索引。"""
    index = {}
    for page in PAGES:
        menu = read_json(DATA / "shop" / f"test_{page}.json")
        for entry in menu["items"]:
            commands = entry.get("commands", [])
            if len(commands) != 1 or not commands[0].startswith("function cs2:test_items/"):
                continue
            key = commands[0].removeprefix("function cs2:test_items/")
            require(key not in index, f"死斗分类重复引用 {key}")
            index[key] = page, menu["title"].rsplit("·", 1)[-1].strip(), entry
    return index


def check_delivery(sku, key, page, entry):
    # 只读死斗实际发货行，展示栈不作为交易模板。
    path = DATA / "function/deathmatch/shop/items" / f"{key}.mcfunction"
    lines = [line.strip() for line in path.read_text(encoding="utf-8-sig").splitlines()]
    gate = "execute unless score #state cs2_dm_weapon matches 0 unless score #state cs2_dm_weapon matches "
    require(gate + f"{PAGES[page]} run return 0" in lines, f"{sku} 死斗分类与 {page} 页不符")
    commands = [line for line in lines if "cs2shop buy_gun " in line and not line.startswith("#")]
    require(len(commands) == 1, f"{sku} 应有且仅有一条死斗发货指令")
    channel = "primary" if sku.startswith("A") else "secondary"
    require((page == "pistols") == (channel == "secondary"), f"{sku} 分类与通道不符")
    match = re.fullmatch(
        r"execute store result score #shop_purchase cs2_counts run cs2shop buy_gun "
        + channel + r" [0-9]+ tacz:modern_kinetic_gun\[minecraft:custom_data=\{(.+)\}\]", commands[0])
    require(match, f"{sku} 发货指令格式或通道错误")
    template = match.group(1)
    require(re.findall(r"cs2_(primary|secondary)_gun:1b", template) == [channel], f"{sku} 发货通道标记错误")
    display_id = entry["display"]["components"]["minecraft:custom_data"]["GunId"]
    require(display_id and f'GunId:"{display_id}"' in template, f"{sku} 发货物品与菜单展示不符")


def check_stock(prototype):
    stock = read_json(DATA / "challenge/shop.json")["stock"]
    require(len(stock) == len(SLOTS) and {item["sku"] for item in stock} == SLOTS.keys(),
            "商品须覆盖 A01–A12、B01–B02，且 SKU 不得重复")
    index = menu_index()
    expected = {}
    if prototype:
        rows = [row for row in read_json(prototype)["stock"] if row["channel"] in ("A", "B")]
        expected = {row["sku"]: row for row in rows}
        require(len(rows) == len(SLOTS) and expected.keys() == SLOTS.keys(), "原型中的 A/B 商品缺失或重复")
    seen = set()
    for item in stock:
        sku, key = item["sku"], item["source"]
        require(type(item["slot"]) is int and item["slot"] == SLOTS[sku], f"{sku} 槽位错误")
        for field in ("cost", "unlock"):
            require(type(item[field]) is int and 0 < item[field] <= 2**31 - 1, f"{sku} 的 {field} 必须为正整数")
        require(key in index and re.fullmatch(r"[a-z0-9_]+", key), f"{sku} 找不到有效的死斗来源")
        require(key not in seen, f"{sku} 重复使用来源 {key}")
        seen.add(key)
        page, category, entry = index[key]
        require(isinstance(entry.get("name"), str) and entry["name"].strip(), f"{sku} 死斗原名为空")
        require((key, entry["name"], item["unlock"], item["cost"]) == STOCK[sku],
                f"{sku} 的来源、分类页原名、解锁波次或价格与定案表不符")
        check_delivery(sku, key, page, entry)
        if prototype:
            digest = hashlib.sha256(f"cs2:deathmatch/shop/items/{key}".encode()).hexdigest()
            fields = dict(slot=item["slot"], cost=item["cost"], unlock=item["unlock"], channel=sku[0],
                          sourceHash=digest, name=entry["name"], sourceCategory=category)
            for field, value in fields.items():
                require(expected[sku].get(field) == value, f"{sku} 与原型的 {field} 不符")


def check_artifacts():
    files = {p.relative_to(PACK).as_posix(): p for p in PACK.rglob("*") if p.is_file()}
    with ZipFile(PACK.with_suffix(".zip")) as archive:
        names = [info.filename for info in archive.infolist() if not info.is_dir()]
        require(len(names) == len(set(names)), "数据包 ZIP 存在重名条目")
        diff = sorted(files.keys() ^ set(names))
        require(not diff, f"数据包 ZIP 与目录的文件清单不同，首批差异为 {diff[:5]}")
        for name, path in files.items():
            require(archive.read(name) == path.read_bytes(), f"数据包 ZIP 内容不同，文件为 {name}")

    mods = ROOT / "模组/mods"
    docs = (ROOT / "源码/cs2fairplay/合作挑战.md").read_text(encoding="utf-8-sig")
    require("挑战平衡.md" in docs and (ROOT / "源码/cs2fairplay/挑战平衡.md").is_file(), "缺少挑战平衡文档")
    classes = {"cs2fairplay": ["ChallengeInventory", "ChallengeSlots", "ChallengeShopItem",
                               "ChallengeServices", "ChallengeMode$WaveReward", "ChallengeRules$Pacing",
                               "ChallengeGunRules", "ChallengeGuns", "ChallengeGuns$Update", "ChallengeGunTaCZ",
                               "ChallengeReady", "ChallengeStyle", "ChallengeHud", "ChallengeHudClient"],
               "cs2pve": ["CoopSyncWire", "CoopEnemyTracker", "CoopHitboxResolver", "client/VariantCoopModel",
                          "client/CoopClientRenderer"],
               "cs2server": ["ChallengeShop", "ChallengeReserve", "MatchSlot", "GunPurchase$Receipt", "GunPurchase$Ledger"]}
    class_pkgs = {"cs2fairplay": "cs2fairplay", "cs2pve": "cs2coopmodels", "cs2server": "cs2shop"}
    mixin_names = {"cs2fairplay": "cs2fairplay.mixins.json", "cs2pve": "cs2coopmodels.mixins.json", "cs2server": "cs2shop.mixins.json"}
    meta = "META-INF/neoforge.mods.toml"
    for mod in classes:
        source = ROOT / "源码" / mod
        version = project_version((source / "build.gradle").read_bytes(), mod)
        name = f"{mod}-{version}.jar"
        # The guide also records older deployments. Only the build and JAR metadata
        # describe the version being checked out.
        require(mod in docs, f"合作挑战文档未说明 {mod}")
        for side in ("服务端模组", "客户端模组"):
            jars = list((mods / side).glob(f"{mod}*.jar"))
            wanted = [] if side == "客户端模组" and mod == "cs2server" else [name]
            require([path.name for path in jars] == wanted, f"{side} 的 {mod} 缺失、多余或版本不符")
        jar = mods / "服务端模组" / name
        if mod != "cs2server":
            require(jar.read_bytes() == (mods / "客户端模组" / name).read_bytes(), f"{mod} 双端 JAR 不同")
        with ZipFile(jar) as archive:
            require(archive.testzip() is None, f"{name} 文件损坏")
            for cls in classes[mod]:
                require(f"com/sandrone/{class_pkgs[mod]}/{cls}.class" in archive.namelist(), f"{name} 缺少 {cls}")
            config = mixin_names[mod]
            mixins = read_json(source / "src/main/resources" / config)
            require(mixins == json.loads(archive.read(config)), f"{name} 与源码的 Mixin 清单不一致")
            if mod == "cs2fairplay":
                require({"TaCZChallengeScriptMixin", "TaCZChallengeRateMixin", "TaCZChallengeCooldownMixin"}
                        <= set(mixins["mixins"]) and "TaCZChallengeClientMixin" in mixins["client"],
                        "挑战强化 Mixin 缺失或侧别不符")
            if mod == "cs2pve":
                folder = "assets/cs2coopmodels/textures/entity/"
                ids = "normal quick heavy elite boss shade screamer healer splitter spore".split()
                expected = {folder + key + suffix + ".png" for key in ids
                            for suffix in ("", "_glow", "_parts", "_parts_glow")}
                expected.update(folder + f"boss_phase{i}_glow.png" for i in (1, 2, 3))
                expected.add(folder + "effects.png")
                # The bundled JAR shares this folder with Hunt. Keep the challenge
                # minimum and compare the complete asset set with the module sources.
                resources = source / "src/main/resources"
                textures = {p.relative_to(resources).as_posix() for p in (resources / folder).rglob("*.png")}
                require(expected <= textures, "源码缺少挑战敌人贴图")
                names = [n for n in archive.namelist() if n.startswith(folder) and n.endswith(".png")]
                require(set(names) == textures and len(names) == len(textures), "敌人贴图清单不一致")
                for key in textures:
                    data = archive.read(key)
                    require(data == (source / "src/main/resources" / key).read_bytes(), f"{key} 与源码不同")
                    require(data[:8] == bytes.fromhex("89504e470d0a1a0a") and
                            data[16:24] == bytes.fromhex("0000004000000040"), f"{key} 不是 64×64 PNG")
            package = mixins["package"].replace(".", "/")
            for group in ("mixins", "client", "server"):
                for target in mixins.get(group, []):
                    require(f"{package}/{target.replace('.', '/')}.class" in archive.namelist(),
                            f"{name} 缺少 {group} 中的 {target}")
            for origin, raw in (("源码", (source / "src/main/resources" / meta).read_bytes()),
                                ("JAR", archive.read(meta))):
                info = tomllib.loads(raw.decode("utf-8-sig"))["mods"][0]
                require((info["modId"], info["version"]) == (mod, version), f"{name} 的{origin}元数据不符")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prototype", type=Path, help="额外核对设计原型 JSON 中的 14 件商品")
    parser.add_argument("--artifacts", action="store_true", help="额外核对数据包 ZIP、双端模组、构建版本和安装文档")
    args = parser.parse_args()
    try:
        check_stock(args.prototype)
        print("通过：14 件定案商品、死斗分类和发货模板" + ("、设计原型" if args.prototype else ""))
        if args.artifacts:
            check_artifacts()
            print("通过：数据包 ZIP、模组分发、Mixin 清单、版本和安装文档")
    except (OSError, ValueError, BadZipFile, LookupError, TypeError, AttributeError) as exc:
        print(f"检查失败：{exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
