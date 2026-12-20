"""Specialist actions, in rig-space angles. actions.make handles floor contact."""


def pitch(deg):
    return (deg, 0, 0)


def rest(k):
    lean = {'volatile': -7, 'cinder': -9, 'spotter': -3}[k]
    return dict(torso=pitch(lean), head=pitch(-lean), arm_l=pitch(9),
                fore_l=pitch(17), arm_r=pitch(12), fore_r=pitch(20))


def legs(r, s, l, t):
    return dict(thigh_r=pitch(r), shin_r=pitch(s), thigh_l=pitch(l), shin_l=pitch(t))


def drift(x=0, z=0):
    return {'pelvis@': (x, 0, z)}


def special(cl, k):
    initial = rest(k)
    {'volatile': pressure, 'cinder': spill, 'spotter': designate}[k](cl, initial)


def pressure(cl, start):
    # Double-knee impact, arms catch the body's weight. Successive pairs of
    # pressure pulses accelerate towards the detonation event.
    brace = dict(**drift(0, -4), **legs(24, -94, 31, -101), pelvis=pitch(-31),
                 torso=(-50, 0, 1), head=(8, 3, -3), tank=pitch(-3),
                 arm_r=(67, 0, 10), arm_l=(63, 0, -14),
                 fore_r=pitch(15), fore_l=pitch(18))
    poses = {
        0: start,
        .10: dict(**legs(6, -8, 8, -11), torso=pitch(9), head=pitch(13),
                  arm_l=(-8, 0, -23), arm_r=(-12, 0, 20), tank=pitch(-5)),
        .25: dict(**drift(0, -1), **legs(7, -57, 20, -46), pelvis=pitch(-9),
                  torso=(-22, 0, 3), head=pitch(-8), tank=pitch(4),
                  arm_l=(38, 0, -27), arm_r=(47, 0, 24)),
        .35: dict(**drift(0, -3), **legs(20, -92, 26, -96), pelvis=pitch(-27),
                  torso=pitch(-35), head=pitch(12), tank=pitch(-7),
                  arm_l=(76, 0, -17), arm_r=(83, 0, 13)),
        .45: dict(brace, torso=pitch(-55), head=pitch(1), tank=pitch(3)),
        .55: brace,
    }
    for i, t in enumerate((.65, 1.10, 1.50, 1.85, 2.10, 2.30, 2.45)):
        side = 1 if i % 2 else -1
        poses[t] = dict(torso=(-46, side, 2*side), head=(11, -side*5, -3*side),
                        tank=(-7, 3*side, 5*side), fore_r=pitch(21), fore_l=pitch(22))
        poses[round(t+.05, 2)] = dict(brace, tank=(2, -side, -side*3))
    cl('windup', 2.5, poses)

    # Tank rupture can also trigger on a live target. The chest snaps open
    # first, then the body buckles low over the countdown display.
    surge = dict(**legs(22, -25, 26, -33), pelvis=pitch(-4), torso=pitch(-24),
                 head=(3, 8, -4), arm_l=(34, 0, -40), arm_r=(41, 0, 37),
                 fore_l=pitch(21), fore_r=pitch(15), tank=pitch(-6))
    cl('skill', .8, {
        0: start,
        .10: dict(torso=pitch(12), head=pitch(11), arm_l=(-22, 0, -23),
                  arm_r=(-16, 0, 29), tank=(5, 0, -2)),
        .25: dict(surge, torso=(-17, 3, 5), tank=(-7, 0, 6)),
        .40: dict(surge, torso=(-31, -4, -5), tank=(2, 0, -5)),
        .50: dict(surge, head=(11, -2, 3), tank=(-6, 0, 4)),
        .60: dict(surge, torso=pitch(-30), tank=(3, 1, -5)),
        .70: dict(surge, tank=(-7, 1, 4)),
        .75: dict(surge, tank=(2, -1, -4)),
        .80: dict(surge, torso=pitch(-10), head=pitch(13), tank=pitch(-8)),
    })

    # Defused. Fall face down, keeping the vessel visible and intact.
    prone = dict(**drift(.55, -8.1), **legs(-2, -11, 5, -15),
                 pelvis=pitch(-84), torso=pitch(6), head=(0, -29, 1),
                 arm_l=(5, -3, -23), arm_r=(8, 2, 36),
                 fore_l=pitch(11), fore_r=pitch(9), tank=pitch(-2))
    cl('death', .8, {
        0: start,
        .15: dict(**legs(14, -24, 20, -27), torso=(-18, 4, 3),
                  head=(-13, -9, 6), arm_l=(-15, 0, -14), arm_r=(4, 0, 20)),
        .30: dict(**drift(.2, -2), **legs(13, -49, 19, -68), pelvis=pitch(-14),
                  torso=pitch(-34), arm_l=(5, 0, -33), arm_r=(28, 0, 34)),
        .45: dict(**drift(.4, -5), **legs(7, -44, 9, -51), pelvis=pitch(-49),
                  torso=pitch(-19), arm_l=(13, 0, -26), arm_r=(24, 0, 43)),
        .60: dict(prone, torso=pitch(4), head=(1, -20, 0), tank=pitch(4)),
        .70: dict(prone, head=(5, -26, 1), tank=pitch(-6)),
        .80: prone,
    })


def spill(cl, start):
    # Right knee hits first. A ruptured hose bucks twice, then slumps
    # towards the puddle. The flame plane is spawned by gameplay logic.
    sink = dict(**drift(.75, -3.25), **legs(9, -102, 75, -66),
                pelvis=pitch(-8), torso=(-38, 1, -6), head=(1, 5, -6),
                arm_r=(23, 2, 17), fore_r=pitch(4), nozzle=pitch(-9),
                arm_l=(11, -1, -19), fore_l=pitch(37), tank=pitch(-3))
    cl('windup', 1.5, {
        0: start,
        .15: dict(**legs(6, -21, 22, -15), torso=(5, -5, -6), head=pitch(9),
                  arm_r=(28, -7, 30), arm_l=(-11, 0, -25), nozzle=pitch(10)),
        .30: dict(**drift(.45, -2), **legs(7, -73, 47, -29), pelvis=pitch(-6),
                  torso=(-16, 0, -3), head=(1, 5, -6), arm_r=(36, 0, 31),
                  arm_l=(12, 0, -34), fore_r=pitch(12), tank=pitch(-7)),
        .45: sink,
        .55: dict(sink, torso=(-33, -4, -4), head=(-4, -4, -1),
                  arm_r=(30, 5, 22), fore_r=pitch(10), nozzle=pitch(5), tank=pitch(1)),
        .75: dict(sink, arm_r=(17, 9, 25), nozzle=(-13, 7, 1)),
        .90: dict(sink, torso=(-34, 0, -5), arm_r=(32, 1, 25),
                  fore_r=pitch(8), nozzle=pitch(6), tank=pitch(-5)),
        1.10: dict(sink, arm_r=(23, -5, 22), nozzle=(-9, -8, 0)),
        1.25: dict(sink, head=(-8, 6, 1), nozzle=pitch(-14)),
        1.50: dict(sink, torso=(-49, 1, -4), arm_r=(18, 1, 15),
                   arm_l=(22, 1, -22), head=(-11, -4, -2), nozzle=pitch(-17)),
    })

    # Four footfalls. Breeching speed is controlled by the AI, so a stride
    # has no forward translation. Alternate the pressure hose's swing.
    run = {}
    for i in range(4):
        side = 1 if i % 2 == 0 else -1
        a, b = ('r', 'l') if side == 1 else ('l', 'r')
        for n, (lift, knee, trailing, recovery, drive, back, lean) in enumerate((
            (39, -26, -21, -33, 58, -15, -21),
            (20, -21, -16, -60, 41, -4, -25),
            (-4, -12, 20, -75, 6, 34, -20),
        )):
            run[round(i*.30 + n*.10, 2)] = {
                'torso': (lean, -side*(9-6*n), -side*(2-n)),
                'head': (-lean-2, side*(8-6*n), side*(3-n)),
                'pelvis@': (.34*side, 0, 0),
                'thigh_'+a: pitch(lift), 'shin_'+a: pitch(knee),
                'thigh_'+b: pitch(trailing), 'shin_'+b: pitch(recovery),
                'arm_'+b: (drive, -side*5, -side*13),
                'arm_'+a: (back, side*3, side*11),
                'fore_'+b: pitch(41+4*n), 'fore_'+a: pitch(40-2*n),
                'nozzle': (5-n*5, side*4, (3 if i < 2 else 6)*side),
                'tank': (-4+2*n, -side*2, side*4),
            }
    run[1.20] = run[0]
    cl('skill', 1.2, run, loop=True)

    # Collapse over the left shoulder. The nozzle comes to rest on top.
    side = dict(**drift(-6.3, 1), **legs(16, -31, -5, -19),
                pelvis=(0, 0, 73), torso=(-12, 0, 20), head=(3, 7, 7),
                arm_r=(11, 9, 5), fore_r=pitch(35), nozzle=pitch(-4),
                arm_l=(96, -1, 1), fore_l=pitch(23), tank=pitch(-3))
    cl('death', .8, {
        0: start,
        .15: dict(**legs(18, -23, 21, -31), torso=(-7, -7, 12),
                  head=(3, 15, -6), arm_l=(17, 1, -22), arm_r=(24, 0, 20)),
        .30: dict(**drift(-1.8, .45), **legs(24, -35, 9, -41),
                  pelvis=(0, 0, 17), torso=(-15, 0, 15),
                  arm_l=(48, -1, -18), arm_r=(17, 0, 27)),
        .50: dict(**drift(-4, .8), **legs(19, -32, 1, -31),
                  pelvis=(0, 0, 53), torso=(-16, 0, 11),
                  arm_l=(86, -8, 0), arm_r=(22, 0, 17)),
        .65: dict(side, head=(9, -7, 1), nozzle=pitch(-14)),
        .75: dict(side, torso=(-10, 0, 18), nozzle=pitch(4)),
        .80: side,
    })


def designate(cl, start):
    # Roll the tablet face up. Keep the sight's optical axis level by
    # compensating the torso pitch with the head throughout target lock.
    # Slide the shoulder girdle forward as the forearms cross the plate carrier.
    reach = {'arm_l@': (0, 0, -2), 'arm_r@': (0, 0, -2)}
    lock = dict(**legs(11, -11, 15, -16), **reach, torso=pitch(-9), head=pitch(9),
                arm_l=(52, -19, 2), fore_l=(70, -97, -5),
                arm_r=(82, 26, -1), fore_r=(62, 65, -2),
                radio=pitch(-2), aerial=pitch(3), laser=pitch(0))
    tap = dict(lock, arm_r=(74, 26, -1))
    cl('windup', 3, {
        0: start,
        .20: dict(torso=pitch(-6), head=pitch(6), arm_l=(37, -5, -12),
                  arm_r=(44, 6, 18), fore_l=(43, -36, 2),
                  fore_r=(34, 35, -3), aerial=pitch(-8)),
        .45: dict(lock, arm_r=(85, 13, 12), fore_r=(49, 65, -12),
                  aerial=pitch(10), laser=(0, 2, 0)),
        .60: tap,
        .75: lock,
        1.10: dict(lock, torso=pitch(-10), head=pitch(10), aerial=pitch(-3)),
        1.45: dict(tap, laser=(0, -1, 0)),
        1.60: dict(lock, aerial=pitch(4)),
        2.05: dict(lock, torso=pitch(-8), head=pitch(8), aerial=pitch(-3)),
        2.35: dict(tap, radio=pitch(1), aerial=pitch(-5)),
        2.55: dict(lock, aerial=pitch(4)),
        3: lock,
    })
    cl('skill', .6, {
        0: lock,
        .10: dict(tap, laser=pitch(-1), aerial=pitch(-7)),
        .20: dict(lock, arm_r=(91, 5, 9), fore_r=(57, 49, 2), aerial=pitch(7)),
        .35: dict(lock, arm_r=(105, 1, 12), fore_r=(1, 8, 4),
                  arm_l=(51, -3, -8), fore_l=(55, -61, 3), aerial=pitch(-3)),
        .45: dict(lock, arm_r=(96, 1, 8), fore_r=(4, 4, 0),
                  arm_l=(39, 0, -7), fore_l=(46, -39, 0)),
        .60: start,
    })
    # Radio takes the impact, then the sprung aerial oscillates once.
    down = dict(**drift(-.3, 6), **legs(7, -10, 13, -26),
                pelvis=pitch(68), torso=pitch(16), head=(-8, 16, -8),
                arm_l=(-8, -5, -37), arm_r=(-18, 0, 41),
                fore_l=pitch(8), fore_r=pitch(19), laser=pitch(-4),
                radio=pitch(-3), aerial=pitch(-5))
    cl('death', .8, {
        0: start,
        .15: dict(**legs(15, -12, 18, -20), torso=(17, 3, -2), head=pitch(10),
                  arm_l=(16, 0, -26), arm_r=(25, 0, 31), aerial=pitch(9)),
        .35: dict(**drift(-.15, 2), **legs(19, -21, 26, -36), pelvis=pitch(15),
                  torso=pitch(26), head=(-6, 7, -4),
                  arm_l=(12, 2, -49), arm_r=(-3, 0, 57), aerial=pitch(-14)),
        .50: dict(**drift(-.2, 4.6), **legs(22, -16, 20, -34), pelvis=pitch(41),
                  torso=pitch(17), arm_l=(-1, 0, -44), arm_r=(-15, 0, 50)),
        .65: dict(down, head=(1, 10, -3), radio=pitch(-4), aerial=pitch(5)),
        .70: dict(down, head=(-12, 11, -6), aerial=pitch(-12)),
        .80: down,
    })
