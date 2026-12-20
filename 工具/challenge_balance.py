"""从死斗商店和本地 Minecraft 游戏包生成合作挑战数值报告。Python 3.11+，仅依赖标准库。"""
import argparse
from collections import Counter
from hashlib import sha256
import json
from math import ceil, floor, sqrt
from pathlib import Path
import re
from statistics import median
from zipfile import ZipFile

from check_challenge_shop import DATA, ROOT, menu_index, read_json

REPORT = ROOT / '源码/cs2fairplay/挑战平衡.md'
PACK = ROOT / '枪包/幻梦奇谭子弹平衡包1.1.zip'
NAMES = dict(normal='普通', quick='狂奔', heavy='重装', shade='隐匿', screamer='尖啸',
             healer='医疗', splitter='分裂', spore='荧光孢子', elite='精英', boss='首领')
TEAMS = range(1, 5)
SAMPLES = [*range(1, 12), 15, 18, 20, 21, 30]


def read_game_json(source):
    text = source.decode('utf-8-sig')
    text = re.sub(r'(?s)/\*.*?\*/', '', text)
    text = re.sub(r'(?m)\s*//[^\n]*$', '', text)
    return json.loads(re.sub(r',\s*([}\]])', r'\1', text))


# These are the game's own upgrade levels. Rank zero represents an unmodified player.
# Each comparison row equips all four cards, so both fire bonuses are active.
POWER = (0, .18, .26, .34)
PIERCE = (0, .17, .27, .37)
HASTE = (0, .08, .15, .22)
RELOAD = (0, .26, .40, .53)
MINIMUM = {'smg': 150, 'rifle': 90, 'mg': 150, 'shotgun': 32, 'pistol': 60}


def timing(row, rank):
    """Milliseconds until the next group, group size and the interval between members."""
    scale = 1 + HASTE[rank]
    if row['mode'] == 'burst':
        # TaCZ starts the cooldown at the first event, not after the last one.
        data = row['burst']
        within = max(38, floor((60000 // data['bpm']) / scale + .5))
        duration = floor(int(1000 * data['min_interval']) / scale + .5)
        return max(duration, data['count'] * within), data['count'], within
    rpm = min(1600 if rank else 1200, floor(row['rpm'] * scale + .5))
    return max(38, 60000 // rpm, int(1000 * row['bolt'])), 1, 0


def elapsed(row, shots):
    """Idealized game clock for a magazine. The first event has timestamp zero."""
    group, size, within = row['timing']
    cycles, remainder = divmod(shots, size)
    return (cycles * group + remainder * within) / 1000


def upgrade(raw, rank):
    row = dict(raw, timing=timing(raw, rank),
               mid=raw['mid'] * (1 + POWER[rank]),
               pierce=min(1, raw['pierce'] + PIERCE[rank]),
               reload=raw['reload'] / (1 + RELOAD[rank]))
    group, size, _ = row['timing']
    row['effective'] = 60000 * size / group
    row['peak'] = row['mid'] * row['effective'] / 60
    row['sustain'] = row['mid'] * row['mag'] / (elapsed(row, row['mag']) + row['reload'])
    return row


def catalogue(sources):
    # The index can point to a differently named resource. Resolve both levels.
    assets = {}
    for path in sources:
        with ZipFile(path) as archive:
            for item in archive.namelist():
                m = re.search(r'(?:^|/)data/([^/]+)/(index|data)/(guns|attachments)/([^.]*)\.json$', item)
                if m:
                    assets[m[2], m[3], m[1] + ':' + m[4]] = read_game_json(archive.read(item))

    def resolve(group, key):
        return assets['data', group, assets['index', group, key]['data']]

    menus = menu_index()
    rows = []
    for item in read_json(DATA / 'challenge/shop.json')['stock']:
        key = item['source']
        entry = menus[key][2]
        text = (DATA / ('function/deathmatch/shop/items/' + key + '.mcfunction')).read_text('utf8')
        template = next(s for s in text.splitlines() if 'cs2shop buy_gun ' in s and not s.startswith('#'))
        gun_id = re.search(r'GunId:"([^"]+)"', template)[1]
        model = resolve('guns', gun_id)
        category = 'mg' if gun_id == 'tacz:qbz_95' else assets['index', 'guns', gun_id]['type']
        attachments = re.findall(r'AttachmentId:"([^"]+)"', template)
        mods = [resolve('attachments', k) for k in attachments]
        mode = re.search(r'GunFireMode:"([^"]+)"', template)[1].lower()
        adjustment = model.get('fire_mode_adjust', {}).get(mode, {})

        def offset(field):
            label = 'head_shot_multiplier' if field == 'head_shot' else field
            return adjustment.get(label, 0) + sum(m.get(field, {}).get('addend', 0) for m in mods)

        extra = model['bullet']['extra_damage']

        def damage(blocks):
            # EntityKineticBullet uses a strict distance comparison.
            return next(step['damage'] for step in extra['damage_adjust']
                        if step['distance'] == 'infinite' or float(step['distance']) > blocks) + offset('damage')

        level = max([0] + [int(m.get('extended_mag_level', 0)) for m in mods])
        mag = model['extended_mag_ammo_amount'][level - 1] if level else model['ammo_amount']
        start = int(re.search(r'GunCurrentAmmoCount:(\d+)', template)[1])
        cooldown = model['reload']['cooldown']
        reload, tactical = cooldown['empty'], cooldown['tactical']
        if model.get('script') == 'tacz:xmag_reload_logic':
            suffix = f'_xmag_{level}' if level else ''
            reload = model['script_param'][f'empty{suffix}_cooldown']
            tactical = model['script_param'][f'reload{suffix}_cooldown']
        row = dict(item, name=entry['name'], rpm=model['rpm'] + offset('rpm'), mag=mag, start=start,
                   mode=mode, burst=model.get('burst_data'), pellets=model['bullet']['bullet_amount'],
                   bolt=model.get('bolt_action_time', 0) if model.get('bolt') == 'manual_action' else 0,
                   supply=max(2*mag, MINIMUM.get(category, 90)), ammo=model['ammo'],
                   reload=reload, tactical=tactical, near=damage(8), mid=damage(20), far=damage(36),
                   head=extra['head_shot_multiplier'] + offset('head_shot'),
                   pierce=max(0, min(1, extra['armor_ignore'] + offset('armor_ignore'))),
                   custom=any(k.startswith('huanmeng:') for k in attachments))
        rows.append(upgrade(row, 0))
    return rows


def resistance(rules, kind, wave, team):
    group = kind if kind in ('heavy', 'elite', 'boss') else 'regular'
    for row in reversed(rules.get('pacing', {}).get('resistance', [])):
        if wave >= row['fromWave']:
            return row[group][team - 1]
    return 0


def ehp(unit):
    hp, _, _, tier = unit
    return hp / (1 - .2 * tier)


def enemy(rules, kind, wave, team, weekly=False):
    unit = rules['enemies'][kind]
    leader = kind in ('elite', 'boss')
    p = rules.get('pacing')
    period = len(rules['waves'])
    cycle = (wave - 1) // period
    level = wave
    if p and cycle:
        level = period + (0 if leader else (wave - period) * p['lateGrowth'])
    growth = level ** 2 if leader else level - 1
    base = unit['health'] + team * unit['perPlayer'] + unit['perWave'] * growth
    bonus = 1.2 if weekly else 1 + cycle * (p['endlessHealthStep'] if p else .15)
    hp = min(1024, base * rules['teamHealth'][team-1] * bonus)
    curve = unit['armor']
    armor = min(curve['cap'], curve['initial'] + curve['perWave'] * (wave-1))
    attack = unit['damage'] + (0 if kind == 'spore' else sqrt(min(wave, p['attackCapWave']) if p else wave))
    return hp, armor, attack, resistance(rules, kind, wave, team)


def composition(rules, wave, team, weekly=False, outbreak=False):
    cycle, slot = divmod(wave - 1, len(rules['waves']))
    spec, p = rules['waves'][slot], rules.get('pacing')
    growth = p['earlyGrowth'][wave-1] if p and wave <= 3 else rules['growthPerPlayer']
    n = spec['count'] + floor(growth * (team-1) + .5)
    if weekly:
        n += max(1, n // 4)
    n += min(p['endlessExtraCap'] if p else 80, cycle * (p['endlessExtraPerCycle'] if p else 4))
    if outbreak and slot in (1, 4, 7):
        n += max(1, n // 4)
    rotation = spec['rotation']
    original = Counter()
    for i in range(n):
        k = spec['leader'] if i == 0 and spec['leader'] else rotation[i % len(rotation)]
        if k == 'spore' and i != rotation.index('spore'):
            k = 'normal'
        original[k] += 1
    cap = 12 if not p else (p['reinforcementCaps'][team-1] if wave <= 10 else p['endlessReinforcements'])
    summons = 2 * (original['splitter'] + min(2, original['screamer'])) + (team + 1 if original['boss'] else 0)
    full = original.copy()
    full['normal'] += min(summons, cap)
    return original, full


def ttk(row, unit, boss=False):
    # The game divides the damage budget into individual projectiles before armor.
    armor = unit[1]
    bypass = row['mid'] * row['pierce']
    guarded = (row['mid'] - bypass) / row['pellets']
    hit = bypass + row['pellets'] * guarded * (1 - min(20, max(armor / 5, armor - guarded / 2)) / 25)
    fractions = [.30, .30, .25, .15] if boss else [1]
    count = sum(ceil(ehp(unit) * f / hit - 1e-9) for f in fractions)
    full, last = divmod(count - 1, row['mag'])
    return full * (elapsed(row, row['mag']) + row['reload']) + elapsed(row, last) + (3 if boss else 0)


def cash(wave, initial, valid, assisted=False, doubled=False):
    if assisted:
        return wave['reward'] * valid // (2 * initial)
    return (2 if doubled else 1) * wave['reward'] + wave['shared'] * valid // initial


def scenario(rules):
    bank = rules['credits']
    for w, spec in enumerate(rules['waves'], 1):
        shared = 100 if w <= 2 else 60 if w <= 4 else 40 if w <= 7 else 20
        yield w, bank, spec['reward'], shared
        bank += cash(dict(spec, shared=shared), 1, 1)


def table(header, lines):
    return '\n'.join('| ' + ' | '.join(str(v) for v in row) + ' |' for row in [header, ['---'] * len(header), *lines])


def fingerprint(path):
    return sha256(path.read_bytes()).hexdigest()


def route(rules, rows):
    path = {1: 'A01', 3: 'A04', 5: 'A07', 8: 'A10'}
    prices = {r['sku']: r['cost'] for r in rows}
    services = {2: ('医疗代付', 180), 3: ('重抽', 300), 5: ('重抽', 300),
                6: ('额外抽选', 1200), 9: ('额外抽选', 1200), 10: ('额外抽选', 1200)}
    spent, old_price = 0, 0
    for w, bank, _, _ in scenario(rules):
        key = path.get(w)
        discount = min(prices[key], old_price * 7 // 100 * 10) if key else 0
        pay = prices[key] - discount if key else 0
        if key:
            old_price = prices[key]
        action, fee = services.get(w, ('—', 0))
        opening = bank - spent
        spent += pay + fee
        yield w, opening, key or '—', discount, pay, action, fee, bank - spent


def quantities(values):
    return '/'.join(str(k) for k in values)


def report(sources, old, new, rows):
    sections = ['''# 合作挑战 0.7.0 · 潮汐补给站与波次平衡

对照版为 `1593b87`。以下只描述 Minecraft 里的挑战模式。默认全员在场，人数按开局锁定，第 11 波起为无尽。输出和耗时来自配置模型，未计入网络、服端延迟、客户端输入和寻路。

## 14 件商品

名称来自死斗实际分类页。★ 表示商品使用了仓库平衡包。属性按死斗发货模板中的模式与配件、游戏包索引和对应数据合并。伤害取 8 / 20 / 36 格，装填取普通 / 空仓冷却秒数。未选任何强化。''']
    sections.append(table(['编号','分类页原名','波 / 分','伤害 HP','模式 RPM / 等效 RPM','容量','装填 s','爆头倍率','忽略护甲','瞬时 / 持续 DPS'],
        [[r['sku'] + ('★' if r['custom'] else ''), r['name'], f"{r['unlock']} / {r['cost']}",
          f"{r['near']:g} / {r['mid']:g} / {r['far']:g}", f"{r['rpm']} / {r['effective']:.1f}", r['mag'],
          f"{r['tactical']:g} / {r['reload']:g}", f"{r['head']:g}×", f"{r['pierce']:.0%}",
          f"{r['peak']:.1f} / {r['sustain']:.1f}"] for r in rows]))
    sections.append('''- 即时输出取 20 格身体命中的整次伤害 × 等效 RPM ÷ 60。持续输出取一整份容量的总伤害除以消耗这份容量的理想时间与空仓冷却之和。起始额外弹、热量、散布和输入间隔未计入，因此 A10、A12 尤其需要联机核对。
- 常规间隔使用 TaCZ 整数毫秒。手动模式额外受 `bolt_action_time` 限制，这批 14 件均无此项。只对发货模式为 BURST 的 A01 应用 `burst_data`。每组 3 次，组内 64 ms，组首之间至少 400 ms，理想连续触发为 450 RPM。其他商品即使有备用连发配置，也按实际发货模式计算。
- A06 计入 AUTO 修正。A07 等脚本商品按扩容等级读取 `xmag_reload_logic` 参数。TaCZ 距离判断为严格小于，B01 在正好 20 格时进入下一档。A10 的一次总伤害拆为 8 份分别过护甲，表内按全数命中估算。''')

    sections.append('''## 四项强化与补给

单卡伤害 +10/18/26%，穿甲 +12/22/32 个百分点，射速 +8/15/22%，装填速度 +18/32/45%。火力专精两件额外加 5 个百分点穿甲和 8% 装填速度。四件或总等级达到 6 后额外加 8% 伤害。下表比较四张同级卡，已计入两档羁绊。高频扳机的属性上限为 1600，实际间隔向上保底 38 ms。战术快手的冷却除以速度倍率。破甲弹头按百分点累加到 100%，仍然受抗性影响。''')
    sections.append(table(['等级','火力压制','破甲弹头','高频扳机','战术快手','耗时缩短'],
        [[i, f'{POWER[i]:+.0%}', f'+{PIERCE[i]*100:.0f} 个百分点', f'{HASTE[i]:+.0%}',
          f'{RELOAD[i]:+.0%}', f'{1-1/(1+RELOAD[i]):.1%}'] for i in (1, 2, 3)]))
    sections.append('''下表按无强化、四项均 I、均 II、均 III 计算持续 DPS。最后一列用单人第 10 波首领比较无强化与四项全满的理论耗时。全满列供边界核对，十波正常流程无法同时点满四项。''')
    lines = []
    for r in rows:
        series = [upgrade(r,i) for i in range(4)]
        duration = [ttk(series[i], enemy(new,'boss',10,1), True) for i in (0,3)]
        lines.append([r['sku'],r['mag'] * 2,r['supply'],r['supply'] * 3,
                      *[f"{p['sustain']:.1f}" for p in series],f'{duration[0]:.2f} → {duration[1]:.2f}'])
    sections.append(table(['编号','赠送备弹','常规一次','持有上限','无','I','II','III','首领 s'],lines))
    sections.append('''购入赠送两份实际容量的备弹。常规补给 100 分，每名接收者每次休整最多两次，每种弹药按两份实际容量与分类下限中的较大值计算。冲锋和机枪下限 150，步枪 90，霰弹 32，手枪 60。A11 按机枪计。常规补给的同口径上限按单次额度三倍计算，相同口径取大值。表中列单件、空背包时的配额。''')

    sections.append('''## 各档对照

每件商品单独计算后取档内中位数。使用同一批新商品比较两个版本的敌人，避免把换池影响算入抗性变化。除末列外均为单人、无强化。目标为第 3 波普通、第 8 波重装、第 5 波精英和第 10 波首领。末列为一个人单独面对四人局目标的时间。''')
    groups = []
    for start in ('A01','A04','A07','A10','B01','B02'):
        i = next(i for i, r in enumerate(rows) if r['sku'] == start)
        pool = rows[i:i+(3 if start.startswith('A') else 1)]

        def duration(k, w, rules, team=1):
            return f"{median(ttk(r, enemy(rules,k,w,team), k=='boss') for r in pool):.2f}"

        groups.append([start + ('–'+pool[-1]['sku'] if len(pool)>1 else ''),
                       f"{median(r['sustain'] for r in pool):.1f}", duration('normal',3,new), duration('heavy',8,new),
                       duration('elite',5,new), duration('boss',10,old), duration('boss',10,new), duration('boss',10,new,4)])
    sections.append(table(['档位','持续 DPS','普通 s','重装 s','精英 s','旧首领 s','新首领 s','四人首领 s'], groups))
    sections.append('''TTK 从首次命中起算，按次数向上取整并计入跨容量的空仓冷却。零韧性时，未忽略护甲部分 D 乘以 1 − min(20, max(护甲 / 5, 护甲 − D / 2)) / 25，再加回忽略部分。首领分 30% / 30% / 25% / 15% 四段，额外计入 3 秒阶段保护。忽略治疗、易伤、转阶段时残余连发与装填重叠，不能直接预测整局时长。''')

    sections.append('''## 抗性与有效生命

旧版无抗性。每级减伤 20%，EHP = 原始 HP ÷ (1 − 0.2 × 等级)。I、II、III 分别对应 1.25、约 1.67、2.5 倍。此处 EHP 只反映抗性，护甲另在 TTK 中结算。每格按 1 / 2 / 3 / 4 人顺序列等级，0 为没有效果。''')
    tiers = []
    for start, label in ((1,'1–3'),(4,'4–7'),(8,'8–10'),(11,'11–17'),(18,'18–20'),(21,'21+')):
        tiers.append([label, *[quantities(resistance(new,k,start,t) for t in TEAMS)
                               for k in ('normal','heavy','elite','boss')]])
    sections.append(table(['波','普通及其他特感','重装','精英','首领'],tiers))
    sections.append('''常规增援随本波普通怪。无尽的 3–4 人高波从第 18 波起按 II，21 波起精英与首领按 III。表中只列效果规则，精英和首领仍按原轮转出现。数据包按绝对波次升序配置，等级只能为 0–3。缺省时无抗性。''')
    sections.append(table(['波','首领旧 HP','新 HP','新 EHP','新每人均摊 EHP'],
        [[w, quantities(f'{enemy(old,"boss",w,t)[0]:g}' for t in TEAMS),
          quantities(f'{enemy(new,"boss",w,t)[0]:g}' for t in TEAMS),
          quantities(f'{ehp(enemy(new,"boss",w,t)):.1f}' for t in TEAMS),
          quantities(f'{ehp(enemy(new,"boss",w,t))/t:.1f}' for t in TEAMS)] for w in (10,20,30)]))
    sections.append('''## 敌人属性对照

每格为旧值 → 新值，相同处只列一次。精英取第 5 波，其余类型取第 10 波。攻击显示基础值加波次成长，实际扣血还取决于游戏难度和玩家状态。荧光孢子使用单独的投射伤害。''')
    comparisons = []
    curves = []
    for key, name in NAMES.items():
        w = 5 if key == 'elite' else 10

        def show(rules):
            u = rules['enemies'][key]
            single, team = (enemy(rules,key,w,t) for t in (1,4))
            return [f"{single[0]:g}/{team[0]:g}", f"{ehp(single):.1f}/{ehp(team):.1f}", f"{single[1]:g}",
                    f"{single[2]:.2f}",f"{u['health']}+{u['perWave']}g+{u['perPlayer']}p"]

        def formula(rules):
            a = rules['enemies'][key]['armor']
            return f"{a['initial']:g} + {a['perWave']:g} × (波次−1)，上限 {a['cap']:g}"

        comparisons.append([name,w,*[f'{l} → {r}' if l != r else l for l,r in zip(show(old),show(new))]])
        curves.append([name,formula(old),formula(new),new['enemies'][key]['speed']])
    sections.append(table(['类型','波','HP 单/四','EHP 单/四','护甲','攻击','倍率前生命式'], comparisons))
    sections.append('''p 为开局人数，生命倍率从 1 / 1.48 / 1.90 / 2.25 调为 1 / 1.48 / 1.95 / 2.40。前十波 g 为波次减一，精英与首领使用波次平方。每周生命词缀乘 1.2，原始 HP 封顶 1024。狂奔、重装、精英基础攻击分别从 2、5、7 升至 3、6、8。近战攻击另加波次平方根，最多加 5。''')
    sections.append(table(['类型','旧护甲','新护甲','移速属性'],curves))

    sections.append('''## 刷怪与人均负担

按开局人数列出旧值与新值。第 1–3 波将新增人数分别乘 2、2.5、3.5 后四舍五入，第 4 波起每多一人增加 5 只。第 6–10 波的单人基数回调至 16、18、20、22、24。''')

    def pacing(rules, t):
        p = rules['pacing']
        return (rules['baseLimit'] + t * rules['limitPerPlayer'],
                p.get('spawnIntervals', [rules['spawnInterval']]*4)[t-1], p['reinforcementCaps'][t-1])

    sections.append(table(['人数','首波同场上限','首波间隔 tick','前十波增援上限'],
                           [[t, *[f'{a} → {b}' if a != b else str(a)
                                  for a,b in zip(pacing(old,t), pacing(new,t))]] for t in TEAMS]))
    ramp = new['pacing'].get('spawnRamp')
    if ramp:
        rows_at_cap = []
        for t in TEAMS:
            limit, ticks, _ = pacing(new, t)
            rows_at_cap.append([t, limit + ramp['extraLimit'], ticks - ramp['intervalReduction'][t-1]])
        sections.append(f"第 {ramp['capWave']} 波起按下表封顶。无尽模式轮换后保持封顶值。")
        sections.append(table(['人数', '封顶同场上限', '封顶间隔 tick'], rows_at_cap))
    nums, loads, stress = [], [], []
    for w in SAMPLES:
        def counts(rules, full, weekly=False, outbreak=False):
            return quantities(composition(rules,w,t,weekly,outbreak)[full].total() for t in TEAMS)

        def cost(rules, t, full, weekly=False, outbreak=False, tough=False):
            wave = composition(rules,w,t,weekly,outbreak)[full]
            return round(sum(ehp(enemy(rules,k,w,t,tough)) * n for k,n in wave.items()) / t)

        def load(rules, full):
            return quantities(cost(rules,t,full) for t in TEAMS)

        nums.append([w,counts(old,0),counts(new,0),counts(old,1),counts(new,1)])
        loads.append([w,load(old,0),load(new,0),load(old,1),load(new,1)])
        if w <= 10:
            stress.append([w,counts(new,1,True,True),
                           quantities(cost(new,t,1,True,True) for t in TEAMS),
                           quantities(cost(new,t,1,False,True,True) for t in TEAMS)])
    sections.append('''基础波含精英或首领。满增援表示该波全部召唤条件都满足时可以出现的数量，受可召唤来源和增援上限共同约束。尖啸每波最多两次，分裂每只最多追加两只，首领转阶段预留人数 + 1 个名额。第 11 波起增援上限仍为 12。额外增援不改变轮转与奖励分母。''')
    sections.append(table(['波','旧基础','新基础','旧满增援','新满增援'],nums))
    sections.append('''以下为每名队员均摊的敌方总 EHP，按未取整有效生命求和后取最近整数，未含护甲和治疗。''')
    sections.append(table(['波','旧基础 EHP/人','新基础 EHP/人','旧满增援 EHP/人','新满增援 EHP/人'],loads))
    sections.append('''### 每周压力上界

两种词缀分开计算。增员先加四分之一，感染爆发再按当时数量加四分之一，各自向下取整且至少一只。爆发只在第 2、5、8 波考虑，事件不放回，同局不会在三波同时爆发。每周半额开局只影响预算。''')
    sections.append(table(['波','增员 + 可能爆发 + 满增援数量','增员版 EHP/人','生命版 EHP/人'],stress))
    sections.append('''### 无尽

循环次数 C = floor((波次−1)/10)。第 10 波后普通及特殊类型每波只增加半级，精英、首领的平方项按第 10 波封顶，生命再乘 1 + 0.12C。每循环增加 4 只，额外上限 60。护甲随绝对波次达到各自上限。抗性按上表处理，后续循环不会叠到 IV。''')

    sections.append('''## 十波经济路线

按原始敌人全部由本队击败、无强化和事件计算。有限模式清完第 10 波不再付款。正常过波时，后勤保障增加基础分的 20% / 30% / 40%，双倍与后勤均不放大共享奖励。异常清波仅按 floor(基础分 × K / (2N)) 补偿，须进入休整。K 为有效击败数，N 为原始敌人数。''')
    sections.append(table(['波','未消费余额','半额周','基础','共享上限','正常到账','半进度异常'],
        [[w,bank,bank-600,b,c,b+c if w<10 else '仅无尽 '+str(b+c),b//4 if w<10 else '仅无尽 '+str(b//4)]
         for w, bank,b,c in scenario(new)]))
    sections.append('''这条示例路线未触发战地支援返还，刚好用完标准预算。两件支援代付成功才返还常规 20、医疗 36 或护甲 56 分。首波准备默认 60 秒，后续普通休整 25 秒、强化休整 35 秒，全员准备可压至 3 秒。每次按上件价格的 70% 向下取整到十位，最高抵到新价。假设第 2 波队友有医疗需求，第 3、5 波对未领取的免费强化各重抽一次，第 6、9、10 波各买一次额外抽选。第 9 波先领免费强化再购买。''')
    sections.append(table(['波','消费前','主槽','折抵','换购实付','服务','服务实付','消费后'], list(route(new, rows))))
    sections.append('''额外强化抽选每次 1200 分，按即将开始的波次计数。从第 3 波开放，每次休整本人限一次，每十波最多三次。已有待选项或无可升级候选时不出售。每周挑战允许额外抽选，使用当局固定种子和购买序号派生候选。重抽每次 300 分，每十波最多两次，每次待选最多一次，每周禁用。半额周首轮买 A01 后只余 50 分。正常、重抽和额外抽选均在尚有未满级枪械强化时保底一项。''')

    sections.append('''## 实测重点

- 四档主槽的持续输出按档内中位数比较。价格还反映容量、装填间隔与对不同目标的表现，单件输出可能交叉。注意 A01、A06、A07 的发货模式与脚本差异，以及 A10 的实际命中份数和 A12 的热量变化。
- 四人第 10 波首领由 911.25 HP 调整至 972 HP，抗性 II 使其在护甲前相当于 1620 HP。多人同时提高密度和生存时间，需对照开局人数记录清波耗时、倒地、卡怪、服务器每 tick 耗时及额外抽选使用率。
- 未计入失误的示例路线余款为零。补给、支援或漏奖都可能推迟换购与抽选。单独记录每周半额、双倍、紧急补给及异常清波样本，避免高估一般对局的收入。''')

    sections.append('## 数据来源与复算\n\n表内只使用仓库配置和配套本地游戏资源。建议按 SHA-256 核对输入。')
    sections.append(table(['文件','SHA-256'], [[p.name,fingerprint(p)] for p in sources]))
    sections.append('从 `1593b87` 取出旧的 `waves.json`。运行 `python 工具/challenge_balance.py --previous 旧waves.json --game TaCZ.jar Apocalypse.zip --check` 复核。生成文档时将最后一个参数改成 `--write`。')
    return '\n\n'.join(sections) + '\n'


def verify(old, new, rows):
    assert (new['restSeconds'], new['perkRestSeconds']) == (25, 35)
    for rank in range(1,4):
        assert round(100 * POWER[rank]) == (0,10,18,26)[rank] + 8
        assert round(100 * PIERCE[rank]) == (0,12,22,32)[rank] + 5
        assert round(100 * RELOAD[rank]) == (0,18,32,45)[rank] + 8
    assert len(rows) == 14
    assert all(r['mag'] == r['start'] and r['mid'] > 0 and r['sustain'] < r['peak'] for r in rows)
    assert [r['sku'] for r in rows if r['custom']] == ['A01', 'A07', 'A08', 'B02']
    assert [r['source'] for r in rows] == 'm16 zk383 p90 m249 scar_full fnfal qbz191 aug lewis xm1014_full qbz95 mg42 p320 cz75'.split()
    assert [r['supply'] for r in rows] == [90,150,150,150,90,90,90,90,150,32,150,150,60,60]
    assert not any(r['bolt'] for r in rows)
    assert rows[0]['timing'] == (400, 3, 64) and rows[0]['effective'] == 450
    assert rows[2]['effective'] > 800 and rows[2]['mode'] == 'auto'
    assert rows[5]['rpm'] == 650 and rows[5]['mid'] == 11
    assert rows[6]['reload'] == 2.53 and rows[9]['pellets'] == 8
    assert timing(dict(mode='semi', rpm=200, bolt=.9), 3)[0] == 900
    assert timing(dict(mode='auto', rpm=1500, bolt=0), 3)[0] == 38
    medians = [median(r['sustain'] for r in rows[i:i+3]) for i in (0, 3, 6, 9)]
    assert all(a < b for a,b in zip(medians,medians[1:])), medians
    for row in rows:
        previous = row
        for level in range(1,4):
            boosted = upgrade(row,level)
            assert boosted['sustain'] > previous['sustain'] and boosted['effective'] <= 1600
            assert boosted['reload'] < previous['reload'] and previous['pierce'] <= boosted['pierce'] <= 1
            previous = boosted
    assert [b for w,b,_,_ in scenario(new)] == [1200,1820,2510,3230,4020,4860,5770,6750,7780,8880]
    assert cash(dict(reward=590, shared=100),8,7,True,True) == 258
    assert cash(dict(reward=590, shared=100),8,8,False,True) == 1280
    balances = [entry[-1] for entry in route(new, rows)]
    assert min(balances) == balances[-1] == 0
    assert enemy(old,'boss',10,4)[0] == 911.25 and enemy(new,'boss',10,4)[0] == 972
    assert abs(ehp(enemy(new,'boss',10,4)) - 1620) < 1e-6
    assert new['pacing']['spawnIntervals'] == [12, 10, 8, 7]
    for w in range(1,101):
        for t in TEAMS:
            for weekly in ([False, True] if w <= 10 else [False]):
                for outbreak in [False, True]:
                    base, full = composition(new,w,t,weekly,outbreak)
                    assert base['spore'] <= 1 and base['boss'] + base['elite'] <= 1
                    assert 0 <= full.total() - base.total() <= (2+4*t if w <= 10 else 12)
                    assert not base['boss'] or full.total() - base.total() >= t+1
                    for k in full:
                        unit = enemy(new,k,w,t)
                        assert 0 < unit[0] <= 1024 and 0 <= unit[3] <= 3
                        assert unit[0] <= ehp(unit) <= 2560 + 1e-6
                        if w <= 10:
                            assert 0 < enemy(new,k,w,t,True)[0] <= 1024


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--previous',type=Path,required=True)
    parser.add_argument('--game',nargs='+',type=Path,required=True)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument('--write',action='store_true')
    action.add_argument('--check',action='store_true')
    args = parser.parse_args()
    sources = args.game + [PACK]
    rows = catalogue(sources)
    old, new = read_json(args.previous), read_json(DATA / 'challenge/waves.json')
    content = report(sources, old, new, rows)
    if args.write:
        REPORT.write_text(content,encoding='utf8',newline='\n')
    else:
        if not __debug__:
            raise RuntimeError('需要启用 Python 断言')
        verify(old, new, rows)
        if REPORT.read_text('utf8') != content:
            raise ValueError('挑战平衡.md 与本次计算不一致')
        print('Balance passed: 14 products, cadence, perks, supplies, economic progression, resistance, waves 1-100, 1-4 players, weekly and event bounds')


if __name__ == '__main__':
    main()
