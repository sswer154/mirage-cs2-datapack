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
SAMPLES = [*range(1, 12), 15, 20, 30]


def read_game_json(source):
    text = source.decode('utf-8-sig')
    text = re.sub(r'(?s)/\*.*?\*/', '', text)
    text = re.sub(r'(?m)\s*//[^\n]*$', '', text)
    return json.loads(re.sub(r',\s*([}\]])', r'\1', text))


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
        model = resolve('guns', entry['display']['components']['minecraft:custom_data']['GunId'])
        text = (DATA / ('function/deathmatch/shop/items/' + key + '.mcfunction')).read_text('utf8')
        template = next(s for s in text.splitlines() if 'cs2shop buy_gun ' in s)
        mods = [resolve('attachments', k) for k in re.findall(r'AttachmentId:"([^"]+)"', template)]

        def offset(field):
            return sum(m.get(field, {}).get('addend', 0) for m in mods)

        extra = model['bullet']['extra_damage']
        def damage(blocks):
            return next(step['damage'] for step in extra['damage_adjust']
                        if step['distance'] == 'infinite' or float(step['distance']) >= blocks) + offset('damage')

        level = max([0] + [int(m.get('extended_mag_level', 0)) for m in mods])
        mag = model['extended_mag_ammo_amount'][level - 1] if level else model['ammo_amount']
        start = int(re.search(r'GunCurrentAmmoCount:(\d+)', template)[1])
        cooldown = model['reload']['cooldown']
        row = dict(item, name=entry['name'], rpm=model['rpm'], mag=mag, start=start,
                   reload=cooldown['empty'], tactical=cooldown['tactical'], near=damage(8), mid=damage(20),
                   far=damage(36), head=extra['head_shot_multiplier'] + offset('head_shot'),
                   pierce=max(0, min(1, extra['armor_ignore'] + offset('armor_ignore'))),
                   custom=any('huanmeng:' in k for k in re.findall(r'AttachmentId:"([^"]+)"', template)))
        row['peak'] = row['mid'] * row['rpm'] / 60
        row['sustain'] = row['mid'] * mag / (mag * 60 / row['rpm'] + row['reload'])
        rows.append(row)
    return rows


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
    return hp, armor, attack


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
    hp, armor, _ = unit
    # A reproducible game-only proxy. No claims about real clients or server lag.
    bypass = row['mid'] * row['pierce']
    guarded = row['mid'] - bypass
    hit = bypass + guarded * (1 - min(20, max(armor / 5, armor - guarded / 2)) / 25)
    fractions = [.30, .30, .25, .15] if boss else [1]
    count = sum(ceil(hp * f / hit - 1e-9) for f in fractions)
    return (count-1) * 60 / row['rpm'] + (count-1) // row['mag'] * row['reload'] + (3 if boss else 0)


def cash(wave, initial, valid, assisted=False, doubled=False):
    if assisted:
        return wave['reward'] * valid // (2 * initial)
    return (2 if doubled else 1) * wave['reward'] + wave['shared'] * valid // initial


def scenario(rules):
    bank = 1200
    for w, spec in enumerate(rules['waves'], 1):
        shared = 100 if w <= 2 else 60 if w <= 4 else 40 if w <= 7 else 20
        yield w, bank, spec['reward'], shared
        bank += cash(dict(spec, shared=shared), 1, 1)


def table(header, lines):
    return '\n'.join('| ' + ' | '.join(str(v) for v in row) + ' |' for row in [header, ['---'] * len(header), *lines])


def fingerprint(path):
    return sha256(path.read_bytes()).hexdigest()


def report(sources, old, new, rows):
    sections = ['''# 合作挑战 1.0 · 潮汐补给站与波次平衡

对照版本为 a65d9f9。表中只使用 Minecraft 游戏配置与本地游戏资源。队伍规模按开局人数锁定，默认不计事件、强化、失误和服务器延迟。第 11 波起按无尽计算。全部时间为模型值，隔离服实测需单独记录。

## 14 件商品

界面名称取自死斗实际分类页，A06 保留该页括号内的后缀。按发货模板及游戏包 index → data 引用合并属性，星号表示用到仓库平衡包。伤害列按游戏距离 8 / 20 / 36 格给出。容量列为初始数量 / 配置容量，装填为普通 / 空仓冷却秒数。倍率和护甲忽略取游戏自定义数据。''']
    sections.append(table(['商品','分类页名称','波 / 分','伤害 HP','RPM','初始 / 容量','装填 s','爆头倍率','忽略护甲','瞬时 / 持续 DPS'],
        [[r['sku'] + ('★' if r['custom'] else ''), r['name'], f"{r['unlock']} / {r['cost']}",
          f"{r['near']:g} / {r['mid']:g} / {r['far']:g}", r['rpm'], f"{r['start']} / {r['mag']}",
          f"{r['tactical']:g} / {r['reload']:g}", f"{r['head']:g}×", f"{r['pierce']:.0%}",
          f"{r['peak']:.1f} / {r['sustain']:.1f}"] for r in rows]))
    sections.append('''以 20 格基础命中计算。瞬时 DPS = 伤害 × RPM / 60，持续 DPS = 伤害 × 容量 / (容量 × 60 / RPM + 空仓冷却)。不将头部倍率计入基准。使用配置标称速率，不包含输入间隔、连发组间隔、手动动作、动画、延迟或额外初始弹。因此持续 DPS 是理论预算，尤其要实测 A06、A10、A12。''')
    sections.append('''## 各档中位数与目标耗时

各档单独对照同一组敌人，便于比较解锁后的收益。每件商品独立计算，再取该档中位数。表中为单人面对新版普通 W3、重装 W8、精英 W5、首领 W10。首领按 30% / 30% / 25% / 15% 四段逐段向上取整，附加 3 秒转阶段保护。旧版首领用于对照。''')
    groups = []
    for start in ('A01','A04','A07','A10','B01','B02'):
        i = next(i for i, r in enumerate(rows) if r['sku'] == start)
        pool = rows[i:i+(3 if start.startswith('A') else 1)]
        def duration(k, w, rules):
            return f"{median(ttk(r, enemy(rules,k,w,1), k=='boss') for r in pool):.2f}"
        groups.append([start + ('–'+pool[-1]['sku'] if len(pool)>1 else ''),
                       f"{median(r['sustain'] for r in pool):.1f}", duration('normal',3,new), duration('heavy',8,new),
                       duration('elite',5,new), duration('boss',10,old), duration('boss',10,new)])
    sections.append(table(['档位','持续 DPS','普通 s','重装 s','精英 s','旧首领 s','新首领 s'], groups))
    sections.append('''TTK 从首次命中起算。游戏护甲估算将伤害按忽略比例拆分，未忽略部分 D 乘以 1 − min(20, max(护甲 / 5, 护甲 − D / 2)) / 25，最后加回忽略部分。采用零韧性代理，按击败所需次数向上取整，跨容量加空仓冷却。不计回复、易伤窗口、移动、空击和保护与装填重叠。0.00 秒表示模型首击即可清除。不能直接据此预测整局耗时。''')
    sections.append('''## 敌人属性变化

每格为旧值 → 新值。HP 给出单人 / 四人，攻击是基础属性，实际扣血还会受游戏难度和玩家状态影响。荧光孢子使用独立投射物伤害上限。减伤率取 8 HP、不忽略护甲、零韧性的模型参考。''')
    comparisons = []
    for key, name in NAMES.items():
        w = 5 if key == 'elite' else 10
        def show(rules):
            u = rules['enemies'][key]
            h,a,t = enemy(rules,key,w,1)
            return [f"{h:g}/{enemy(rules,key,w,4)[0]:g}", f"{a:g}", f"{100*min(20,max(a/5,a-4))/25:.1f}%",
                    f"{t:.2f}",f"{u['health']}+{u['perWave']}g+{u['perPlayer']}p"]
        comparisons.append([name,w,*[f'{l} → {r}' if l != r else l for l,r in zip(show(old),show(new))]])
    sections.append(table(['类型','参考波','HP 单/四','护甲','参考减伤','攻击','倍率前生命式'], comparisons))
    sections.append('''p 为开局人数，单人至四人生命倍率从 1 / 1.5 / 2 / 2.4 调为 1 / 1.48 / 1.9 / 2.25。前十波 g 为波次减一，精英与首领使用波次平方。生命最高 1024。每周生命词缀乘 1.2 再封顶。近战攻击为基础值加波次平方根，新版最多加 5。首领特殊攻击沿用基础 8，狂奔基础攻击由 3 降至 2，其余基础攻击不变。保留移速、治疗频率、孢子投射与首领转阶段机制。''')
    curves = []
    for key, name in NAMES.items():
        def formula(rules):
            a = rules['enemies'][key]['armor']
            return f"{a['initial']:g} + {a['perWave']:g} × (波次−1)，上限 {a['cap']:g}"
        curves.append([name,formula(old),formula(new),new['enemies'][key]['speed']])
    sections.append(table(['类型','旧护甲','新护甲','移速属性'],curves))
    sections.append('''## 数量和人均负担

人数顺序均为 1 / 2 / 3 / 4。基础波含精英或首领，满增援按本波全部有效条件估算。无事件和每周词缀。尖啸每波最多两次，分裂每只最多追加两只，首领首阶段追加人数 + 1。增援从原每波 12 改为前十波 6 / 8 / 10 / 12，首领先预留人数 + 1 个位置。第 11 波起上限 12。增援不改变原始轮转顺序或结算分母。''')
    nums, loads, stress = [], [], []
    def quantities(counts):
        return '/'.join(str(k) for k in counts)
    for w in SAMPLES:
        def counts(rules, full, weekly=False, outbreak=False):
            return quantities(composition(rules,w,t,weekly,outbreak)[full].total() for t in TEAMS)
        nums.append([w,counts(old,0),counts(new,0),counts(old,1),counts(new,1)])
        def cost(rules, t, full, weekly=False, outbreak=False, tough=False):
            wave = composition(rules,w,t,weekly,outbreak)[full]
            return round(sum(enemy(rules,k,w,t,tough)[0] * n for k,n in wave.items()) / t)
        def load(rules, full):
            return quantities(cost(rules,t,full) for t in TEAMS)
        loads.append([w,load(old,0),load(new,0),load(old,1),load(new,1)])
        if w <= 10:
            stress.append([w,counts(new,1,True,True),
                           quantities(cost(new,t,1,True,True) for t in TEAMS),
                           quantities(cost(new,t,1,False,True,True) for t in TEAMS)])
    sections.append(table(['波','旧基础','新基础','旧满增援','新满增援'],nums))
    sections.append('''前 3 波新增队员数分别乘 1.5、2、2.5，总增量四舍五入。第 4 波起每多一人增加 3 只，循环不重用早期减免。第 6–10 波单人基数各加 1。场上并发 8 / 11 / 14 / 17，生成间隔 12 tick，均保持不变。以下为各队员均摊的敌方总 HP，按未取整生命求和后取最近整数，未含护甲与治疗。''')
    sections.append(table(['波','旧基础 HP/人','新基础 HP/人','旧满增援 HP/人','新满增援 HP/人'],loads))
    sections.append('''### 每周压力上界

两种每周词缀分别计算。增员先加四分之一，感染爆发再按当时人数加四分之一，两次增量各向下取整且至少一只。爆发只在第 2、5、8 波分别考虑，事件不放回，同局不会在三波同时爆发。每周半额开局只影响预算。''')
    sections.append(table(['波','增员 + 可能爆发 + 满增援数量','增员版 HP/人','生命版 HP/人'],stress))
    sections.append('''### 无尽

循环次数 C = floor((波次−1)/10)。原版所有类型按绝对波次成长，再乘 1 + 0.15C。新版普通及特殊类型第 10 波以后每波只增加半级，精英、首领的平方项按第 10 波封顶，统一再乘 1 + 0.12C。每循环增加 4 只，额外上限由 80 调到 60。护甲沿绝对波次走到各自上限。以循环加压替代后期生命、攻击和场上数量同时无界增长。''')
    sections.append('''## 经济路线

下表以全部原始敌人均归属本队、无强化与事件为基准。入波余额包含之前各波，有限模式第 10 波结束不再付款。双倍只作用于常规部分，异常清波另按 floor(基础分 × K / (2N))，不叠加任何发奖。''')
    sections.append(table(['波','入波余额','半额周','基础','共享上限','正常到账','半进度异常'],
        [[w,bank,bank-600,b,c,b+c if w<10 else '仅无尽 '+str(b+c),b//4 if w<10 else '仅无尽 '+str(b//4)]
         for w, bank,b,c in scenario(new)]))
    sections.append('''示例按每次主槽换购七折向下取到十位、最高抵新价，每个休整每槽只买一次。预算路线选 A02 → A05 → A08 → A10，分别在 1 / 3 / 5 / 8 波开局前交易。支援路线同时计入第 1 波代付常规、第 3 波重抽、第 5 波代付护甲、第 8 波代付医疗。假设目标有需求且有有效重抽候选。''')
    services = {1:100,3:600,5:280,8:180}
    path = {1:'A02',3:'A05',5:'A08',8:'A10'}
    prices = {r['sku']:r['cost'] for r in rows}
    route, spent, old_price, extra = [], 0, 0, 0
    for w,bank,b,c in scenario(new):
        key = path.get(w)
        discount = min(prices[key], old_price * 7 // 100 * 10) if key else 0
        pay = prices[key] - discount if key else 0
        if key:
            old_price = prices[key]
        spent += pay
        extra += services.get(w,0)
        route.append([w,key or '—', discount,pay,bank-spent,services.get(w,0),bank-spent-extra])
    sections.append(table(['波','商品','折抵','实付','仅换购后','服务/重抽','含服务后'],route))
    sections.append('''标准第 3 波入波 2510，A02 换 A05 实付 860。若先花 700 和 100，再换购并重抽，余 250。半额周第 1 波只有 600，改选 A01 后余 100，仍可代付一次常规补给。每周不可重抽。异常波补偿不计入上述正常收入路线。

## 为什么这样调整

- 多人原先同时增加数量和生命。首波四人从 15 只降至 11 只，人均从 171 降到约 118 HP，接近单人的 114 HP。第三波后恢复常规人数增量，队员离线不动态调低难度。
- 商品价格包含容量、可持续性和使用门槛，理论输出不保证按价格递增。第 3 波主槽持续 DPS 中位数由 33.4 升至 38.7，第 5 波为 49.8，第 8 波为 42.0，末档对单体与重装的模型耗时更短。第 3 波重抽与换购争用余额，第 5 波精英和第 8 波支援会进一步分流预算。后半段只在每波增加一只基础敌人，同时降低重装、精英和首领的护甲，避免高防目标强迫全队选同一档。
- 让单人末波首领保留 285 HP，四人由 1008 变为 911.25 HP。首领阶段保留，精英单人略加强，控制四人首领碰到 1024 上限的频率。孢子体起始生命增加 1，投射物仍最多 2 HP。快速近身类型适当降伤，维持优先处理特殊感染体的价值。
- 隔离服按队伍人数记录首次倒地波次、清波时长、消耗、购买率、代付成功率、重抽后选择、无尽第 11/20 波和首领各阶段耗时。20 TPS 下 20 tick = 1 秒。将双倍、紧急补给、异常波与普通样本分开。''')
    sections.append('## 数据来源与复算\\n\\n仓库保留平衡包与菜单。基础游戏资源取自配套本地测试环境，未复制进仓库。使用与下列 SHA-256 相同的来源以便复现。'.replace('\\n','\n'))
    sections.append(table(['文件','SHA-256'], [[p.name,fingerprint(p)] for p in sources]))
    sections.append('从 a65d9f9 取出旧的 waves.json。运行 '+chr(96)+'python 工具/challenge_balance.py --previous 旧waves.json --game TaCZ.jar Apocalypse.zip --check'+chr(96)+' 进行复核。生成文档时将最后一个参数改成 '+chr(96)+'--write'+chr(96)+'。')
    return '\n\n'.join(sections) + '\n'


def verify(old, new, rows):
    assert len(rows) == 14
    assert all(r['mag'] == r['start'] and r['mid'] > 0 and r['sustain'] < r['peak'] for r in rows)
    assert [r['sku'] for r in rows if r['custom']] == ['A05', 'A06', 'A09', 'B01']
    assert next(r['name'] for r in rows if r['sku'] == 'A06') == 'M16A4（全息）'
    assert [b for w,b,_,_ in scenario(new)] == [1200,1820,2510,3230,4020,4860,5770,6750,7780,8880]
    assert cash(dict(reward=590, shared=100),8,7,True,True) == 258
    assert cash(dict(reward=590, shared=100),8,8,False,True) == 1280
    assert enemy(old,'boss',10,4)[0] == 1008 and enemy(new,'boss',10,4)[0] == 911.25
    for w in range(1,101):
        for t in TEAMS:
            for weekly in ([False, True] if w <= 10 else [False]):
                for outbreak in [False, True]:
                    base, full = composition(new,w,t,weekly,outbreak)
                    assert base['spore'] <= 1 and base['boss'] + base['elite'] <= 1
                    assert 0 <= full.total() - base.total() <= (4+2*t if w <= 10 else 12)
                    assert not base['boss'] or full.total() - base.total() >= t+1
                    assert all(0 < enemy(new,k,w,t)[0] <= 1024 for k in full)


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
        print('Balance passed: 14 products, economic progression, waves 1-100, 1-4 players, weekly and event bounds')


if __name__ == '__main__':
    main()
