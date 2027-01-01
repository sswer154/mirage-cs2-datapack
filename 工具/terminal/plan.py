"""Port layout measured in metres. X/Z are map right/down, Y is the fixture or foot level."""

from world import ANCHOR

# Permanent quay margins. The northern shipyard, T1–T4 fingers and far bank
# are dressing. T9 uses just the ramp and the usable part of the deck.
PERIMETER = [
    (248, 137),
    (286, 144),
    (395, 173),
    (407, 164),
    (449, 160),
    (491, 166),
    (577, 190),
    (590, 210),
    (617, 219),
    # Keep the outer limit beyond the service road past the northeast
    # corner of shed 3, including the return to the row of work tents.
    (615, 231),
    (626, 234),
    (622, 252),
    (636, 255),
    (649, 270),
    (680, 276),
    (701, 182),
    (718, 147),
    (836, 179),
    (840, 207),
    (872, 220),
    (868, 245),
    (894, 251),
    (885, 286),
    (920, 296),
    (925, 341),
    (947, 345),
    (953, 384),
    (975, 390),
    (975, 431),
    (945, 459),
    (935, 474),
    (693, 474),
    (661, 533),
    (103, 533),
    (103, 636),
    (349, 636),
    (349, 660),
    (75, 660),
    (75, 667),
    (52, 667),
    (52, 307),
    (344, 307),
    (364, 232),
    (231, 198),
]
ZONES = [
    ("Z01", "入场检查站", 64, 98),
    ("Z02", "军械库", 64, 90),
    ("Z03", "海运航站楼", 64, 97),
    ("Z04", "行政楼与小船泊位", 64, 124),
    ("Z05", "三列仓库与重门", 64, 92),
    ("Z06", "油库与罐区工地", 62, 96),
    ("Z07", "排水泵站", 58, 77),
    ("Z08", "铁路货场", 64, 145),
    ("Z09", "西堆场", 64, 121),
    ("Z10", "撤离码头", 60, 122),
]
POINTS = {
    "spawn": ANCHOR,
    "emergency": (906, 65, 374),
    "rations": (910, 65, 371),
    "key1": (815, 65, 302),
    "key2": (871, 65, 347),
    "key3": (853, 65, 303),
    "armory_a": (758, 65, 259),
    "armory_lock": (754, 65, 266),
    "armory_c": (752, 65, 271),
    "gear": (754, 65, 269),
    "alpha1": (759, 65, 268),
    "card": (790, 65, 191),
    "security": (774, 65, 193),
    "d3": (640, 65, 361),
    "second": (633, 65, 355),
    "sz1": (494, 65, 189),
    "sz2": (510, 65, 179),
    "sz3": (548, 64, 211),
    "sz4": (552, 65, 214),
    "sz5": (557, 65, 205),
    "sz6": (565, 65, 225),
    "heavy": (494, 65, 270),
    "kit": (481, 65, 257),
    "ep1": (270, 65, 149),
    "ep2": (500, 65, 227),
    "ep3": (555, 65, 228),
    "ep4": (528, 65, 314),
    "ep5": (601, 65, 333),
    "ep6": (666, 65, 371),
    "ep7": (751, 65, 309),
    "ep8": (735, 65, 351),
    "ep9": (742, 65, 399),
    "ep10": (875, 65, 399),
    "pump_gate": (267, 65, 149),
    "drain": (268, 65, 151),
    "pier_key": (252, 63, 187),
    "fork": (263, 65, 421),
    "west_cab": (152, 65, 489),
    "evac": (76, 65, 549),
    "evac_exit": (76, 65, 552),
    "t5": (78, 65, 648),
    "t7": (240, 64, 648),
    "ramp": (323, 64, 659),
    "exit": (323, 66, 674),
}

# Each tuple is centre X/Z, outer width and cap including roof fittings.
# Three medium sites are under construction. One is a flat annular pad.
TANKS = [
    (300, 174, 31, 86),
    (337, 184, 31, 86),
    (375, 194, 31, 86),
    (421, 192, 19, 78),
    (448, 200, 19, 64),
    (442, 225, 19, 70),
    (387, 244, 17, 75),
    (407, 249, 17, 75),
    (427, 254, 17, 75),
    (382, 262, 17, 75),
    (402, 268, 17, 75),
    (422, 273, 17, 75),
]
QUAY_CRANES = (241, 320, 402, 554)
BERTHS = {
    "T1": (844, 133),
    "T2": (793, 90),
    "T3": (745, 107),
    "T4": (706, 82),
    "T5": (78, 648),
    "T6": (159, 648),
    "T7": (240, 648),
    "T8": (281, 648),
    "T9": (319, 648),
    "M1": (263, 292),
    "M2": (137, 296),
    "M3": (37, 461),
    "M4": (37, 570),
    "L1": (558, 570),
    "L2": (403, 557),
    "L3": (226, 571),
    "B1": (463, 87),
    "F1": (204, 101),
    "F2": (190, 128),
    "S1": (917, 488),
    "S2": (809, 492),
    "S3": (722, 488),
}
# Two facing banks. The last two half-width safes from the rear window
# get a full block each at the ends of the rows in the playable layout.
LOCKERS = [(x, z, dx, 0) for x, dx in ((754, 1), (759, -1)) for z in range(269, 274)]
FOX = [
    ("armory", "Z02", 702, 258, 8),
    ("screening", "Z03", 768, 195, 4),
    ("admin", "Z04", 662, 358, 2),
    ("siding", "Z04", 826, 443, 2),
    ("depots", "Z05", 547, 222, 2),
    ("depots", "Z05", 516, 211, 2),
    ("fuel", "Z06", 350, 211, 2),
    ("fork", "Z08", 270, 424, 3),
    ("north", "Z09", 100, 339, 4),
    ("sheds", "Z09", 145, 472, 4),
    ("pier", "Z10", 84, 652, 2),
    ("pier", "Z10", 241, 644, 1),
]
CONTACTS = {
    "armory": "领装后靠近西侧白墙，可能与早到的 Scav 交火",
    "screening": "靠近海运楼，安检两侧夹击，可用手雷",
    "admin": "达到时间条件并靠近 D3 前的卡车",
    "siding": "推进至 S2 旁的铁轨，兼顾分队路线",
    "depots": "双仓铁网两侧各一组，独立激活",
    "fuel": "达到时间条件或队友进入泵房，封锁铁楼梯附近",
    "fork": "靠近黄色叉车，与同区随机 Boss 可能交火",
    "north": "西堆场角落，向两翼展开",
    "sheds": "接近 L 形仓、露天装卸院与白色卡车，守检票口前通路",
    "pier": "检票后激活 T5 和 T7 两处，码头尽头有友军",
}
GARRISON = [(867, 346), (777, 281), (697, 378), (675, 431), (263, 151), (474, 483), (323, 650)]
CIVILIANS = [(626, 355), (264, 151), (307, 649)]
SCAV = [
    (842, 352),
    (786, 257),
    (781, 220),
    (663, 349),
    (540, 320),
    (405, 282),
    (332, 212),
    (323, 464),
    (179, 373),
]

GATES = {
    key: ((x, y, z), (x, y + 1, z))
    for key in ("armory_lock", "d3", "pump_gate", "evac", "evac_exit")
    for x, y, z in [POINTS[key]]
}
GATES["heavy"] = ((494, 65, 264), (494, 69, 272))
GATES["d3"] = ((639, 65, 361), (640, 66, 361))
# Optional three-by-three cut between the last slanted shed and the office.
MESH = (599, 65, 326)
SIDE_GATE = (498, 65, 289)


# Stepped walls of the slanting sump. The drains remove only water, leaving
# the raised pump plinths, dry ledges and the southern safe intact.
def pavement(x, z):
    """Height of the paving block. The long pier descends near the T5 turn."""
    return 63 if 126 <= x <= 349 and 636 <= z <= 659 else 64


def sump_left(z):
    return 250 + round((189 - z) * 0.268)


# All seven motors sit on the lower floor, including the two by the stairs.
PUMP_DRIVES = [(sump_left(z) + 3, z) for z in (153, 158, 163, 169, 174, 179, 184)]
SHAFT = ((250, 63, 153), (268, 64, 189))
ACCESS = ((267, 63, 158), (268, 65, 158))


def sump_span(z):
    """Inside faces of the rails. The short landing widens to the return stairs."""
    x = sump_left(z)
    right = 265 if z <= 158 else 268 if z <= 160 else x + 7
    return x, right


# Surveyed Metal_stairs_01_A landings, grouped by tank bank. Each one
# has a B/C or B/B pair of flights on opposite sides of the bund.
BUND_CROSSINGS = (
    (277, 181, "south"), (297, 194, "east"), (316, 192, "south"),
    (335, 205, "east"), (352, 201, "south"), (379, 216, "east"),
    (371, 253, "south"), (383, 230, "west"), (420, 240, "west"),
    (438, 261, "north"), (411, 279, "east"), (391, 274, "east"),
)

# Seven independently operated pressure doors follow the diagonal loading rack.
SALLY_X = (384, 404, 418, 433, 449, 464, 479)


def fuel_line(x):
    return 276 + ((x - 358) * 4 + 7) // 15


SALLY = [(x, 65, fuel_line(x)) for x in SALLY_X]
FAILURE = "ep2"
RELAYS = {FAILURE: "pump_gate"}
BOSS_STAND = (258, 65, 423)
VIA = {
    "card": [POINTS["armory_a"], (768, 65, 195)],
    "d3": [(725, 65, 230), (715, 65, 237), (712, 65, 275), (678, 65, 288),
           (679, 65, 300), (672, 65, 313), (671, 65, 326), (664, 65, 342), (657, 65, 360)],
    "sz3": [(615, 65, 351), (608, 65, 341), (599, 65, 335), (502, 65, 309), (501, 65, 289)],
    "fork": [(366, 70, 264)],
    "ramp": [POINTS["t5"], POINTS["t7"]],
}
ROUTE = [
    ("整备与钥匙", ["spawn", "key1"]),
    ("军械库与证据", ["armory_lock", "gear", "alpha1"]),
    ("客运安检", ["card"]),
    ("行政楼安全室", ["d3", "second"]),
    ("仓库与油库重门", ["sz3", "heavy"]),
    ("工具包", ["kit"]),
    ("配电检修", [FAILURE]),
    ("排水", ["drain"]),
    ("沟底保险箱", ["pier_key"]),
    ("货场与撤离门", ["fork", "evac"]),
    ("长码头登船", ["ramp", "exit"]),
]
