"""Build the V0.9 map from a clean V0.4 map, keeping the server directory name. Python 3.10+, nbtlib.

    python tools/campaign_world.py <path/to/Rainport-v04> <new output parent>
    python tools/campaign_world.py --check <path/to/Rainport-Campaign-07>

Reads the marked pads and gates directly from PortMap. Never opens an active save.
"""
import argparse
import gzip
import io
import json
from pathlib import Path
import re
import shutil
import struct
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo
import zlib

import nbtlib as n

JAVA = Path(__file__).resolve().parents[1] / 'src/main/java/com/sandrone/scorchwing/PortMap.java'
SOURCE = JAVA.read_text('utf8')
POINTS = {k: tuple(map(int, xyz)) for k, *xyz in
          re.findall(r'(\w+)=p\((\d+),(\d+),(\d+)\)', SOURCE)}
GATES = [tuple(map(int, g.split(','))) for g in re.findall(r'new Gate\(([^)]*)\)', SOURCE)]
PADS = [tuple(map(int, g.split(','))) for g in re.findall(r'pads\((\d+,[0-9,]+)\)', SOURCE)]
WORLD = 'Rainport-Campaign-07'
TITLE = 'Mirage · 雨夜临港 0.9 · 四幕战役'
SIGNS = {
    'SHOP1': ('泊位终端', 'shop'), 'SHOP2': ('吊装终端', 'shop'),
    'SHOP3': ('二号仓终端', 'shop'), 'SHOP4': ('天台终端', 'shop'),
    'AMMO1': ('弹药', 'ammo'), 'AMMO2': ('弹药', 'ammo'), 'AMMO3': ('弹药', 'ammo'),
    'VALVE': ('液压阀', 'main'), 'CRANE': ('吊机控制', 'main'), 'AUX': ('保全吊机设备', 'side'),
    'RELAY_A': ('北侧诱导器', 'main'), 'RELAY_B': ('南侧诱导器', 'main'), 'BEACON': ('破障信标', 'main'),
    'SUPPLY': ('摧毁导弹补给', 'side'), 'AA': ('启动防空炮', 'side'),
    'AMMO': ('广场弹药补给', 'ammo'), 'LIFT': ('登顶电梯', 'main'), 'ROOF_AMMO': ('天台弹药补给', 'ammo'),
}
MARKS = {'main': ('ochre_froglight', 'gold', '◆ 主线'),
         'side': ('pearlescent_froglight', 'light_purple', '◇ 支援'),
         'shop': ('sea_lantern', 'aqua', '▣ 整备'),
         'ammo': ('verdant_froglight', 'green', '＋ 补给')}
SENTINELS = {(34, 63, 283): 'lodestone', (35, 63, 283): 'chiseled_tuff', (208, 65, 199): 'lodestone'}


class Region:
    """Read only the authored +X/+Z region and retain untouched chunks verbatim."""
    def __init__(self, path):
        raw = path.read_bytes()
        self.timestamps = raw[4096:8192]
        self.data = {}
        self.chunks = {}
        self.dirty = set()
        for i in range(1024):
            offset = int.from_bytes(raw[i*4:i*4+3], 'big') * 4096
            if not offset:
                continue
            size, fmt = struct.unpack_from('>IB', raw, offset)
            assert fmt == 2
            self.data[i] = raw[offset+5:offset+size+4]
        self.sections = {}

    def address(self, pt):
        x, y, z = pt
        i = x//16 + 32*(z//16)
        key = (i, y//16)
        if key not in self.sections:
            if i not in self.chunks:
                tag = n.File.parse(io.BytesIO(zlib.decompress(self.data[i])))
                assert tag['DataVersion'] == 3955 and tag['xPos'] == x//16 and tag['zPos'] == z//16
                self.chunks[i] = tag
            section = next(s for s in self.chunks[i]['sections'] if s['Y'] == key[1])
            block = section['block_states']
            palette = block['palette']
            indices = [0] * 4096
            if len(palette) > 1:
                bits = max(4, (len(palette)-1).bit_length())
                group = 64 // bits
                data = list(map(int, block['data']))
                indices = [(data[j//group] >> (bits*(j % group))) & ((1 << bits)-1)
                           for j in range(4096)]
            self.sections[key] = (block, indices)
        return key, (y%16)*256+(z%16)*16+x%16

    def get(self, pt):
        key, idx = self.address(pt)
        block, indices = self.sections[key]
        return str(block['palette'][indices[idx]]['Name']).removeprefix('minecraft:')

    def set(self, pt, name):
        key, idx = self.address(pt)
        block, indices = self.sections[key]
        state = n.Compound({'Name': n.String('minecraft:'+name)})
        if name.endswith('froglight'):
            state['Properties'] = n.Compound({'axis': n.String('y')})
        palette = block['palette']
        if state not in palette:
            palette.append(state)
        indices[idx] = palette.index(state)
        self.dirty.add(key)

    def write(self, path):
        for key in self.dirty:
            block, indices = self.sections[key]
            bits = max(4, (len(block['palette'])-1).bit_length())
            group = 64 // bits
            data = [sum(v << (j*bits) for j, v in enumerate(indices[i:i+group]))
                    for i in range(0, 4096, group)]
            block['data'] = n.LongArray([v if v < 1 << 63 else v - (1 << 64) for v in data])
        buf = bytearray(4096) + self.timestamps
        for i, chunk in sorted(self.data.items()):
            if i in {p[0] for p in self.dirty}:
                out = io.BytesIO()
                self.chunks[i].write(out)
                chunk = zlib.compress(out.getvalue(), 7)
            record = struct.pack('>IB', len(chunk)+1, 2) + chunk
            sectors = (len(record)+4095)//4096
            struct.pack_into('>I', buf, 4*i, (len(buf)//4096)*256+sectors)
            buf.extend(record.ljust(sectors*4096, b'\0'))
        path.write_bytes(buf)


def write(path, obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    if not isinstance(obj, str):
        obj = json.dumps(obj, ensure_ascii=False, separators=(',', ':'))
    path.write_text(obj+'\n', encoding='utf8', newline='\n')


def button(title, command, colour='aqua'):
    return dict(text='[ '+title+' ]  ', color=colour,
                clickEvent=dict(action='suggest_command', value='/'+command),
                hoverEvent=dict(action='show_text', contents=dict(text='/'+command)))


def tell(*parts):
    return 'tellraw @s '+json.dumps(['', *parts], ensure_ascii=False, separators=(',', ':'))


def pack(src, dest):
    original = src/'datapacks/rainport'
    output = dest/'datapacks/rainport'
    write(output/'pack.mcmeta', {'pack': {'pack_format': 48, 'description': TITLE}})
    # Keep all V0.4 containment zones, recoveries and ambient steam. No tour TPs.
    for item in ('function/bounds', 'predicate/bounds'):
        shutil.copytree(original/'data/rainport'/item, output/'data/rainport'/item)
    funcs = output/'data/rainport/function'
    shutil.copyfile(original/'data/rainport/function/plumes.mcfunction', funcs/'plumes.mcfunction')
    normalize(output)
    tick = output/'data/minecraft/tags/function'
    write(tick/'load.json', {'values': ['rainport:bounds/load','rainport:plumes','rainport:signs']})
    write(tick/'tick.json', {'values': ['rainport:tick']})
    write(funcs/'tick.mcfunction', '\n'.join([
        'execute as @a[tag=!rp_intro] at @s if dimension minecraft:overworld run function rainport:help',
        'execute as @a[gamemode=!spectator] at @s if dimension minecraft:overworld run function rainport:bounds/check']))
    write(funcs/'help.mcfunction', '\n'.join([
        'tag @s add rp_intro',
        tell(dict(text='▰  雨夜临港  /  四幕战役    ', color='gold'), button('战役进度','rainport status')),
        tell('多人先入队，再由管理员开战。单人可直接开始。'),
        tell(button('加入','rainport join','green'),button('离队','rainport leave'),button('吊机支援','rainport support')),
        tell('开战  ',button('普通','rainport start normal'),button('困难','rainport start hard','yellow'),
             button('地狱','rainport start hell','red'),button('中止','rainport stop','gray')),
        tell('开局后  ',button('重开选枪','rainport loadout'),button('到店购物','rainport shop')),
        tell('战斗中  ',button('用针','rainport heal','green'),button('投雷','rainport frag','yellow'),
             button('持券自救','rainport revive','green')),
        tell(*[dict(text=label+'    ', color=colour) for _, colour, label in MARKS.values()]),
        tell('协作  ',button('集合','rainport rally','green'),button('查看投票','rainport vote'),
             button('全队放弃','rainport abandon','red')),
        tell('联调  ',button('最近战报','rainport result','gold'),button('当前数值','rainport balance')),
        tell('整备期靠近终端并保持无遮挡，右键海晶灯或用 /rainport shop。'),
        tell('在其他发光地标上按住潜行交互。躲避龙息请从青色避难龛侧面进入。'),
        tell(dict(text='点击按钮填入命令，按回车确认。重开菜单  /function rainport:help', color='gray'))]))
    signs = []
    for key, (name, group) in SIGNS.items():
        x,y,z = POINTS[key]
        _, colour, badge = MARKS[group]
        tag = 'rp_sign_'+key.lower()
        # Adjacent ammo and shop labels remain legible looking down the lane.
        height = 2.98 if group == 'shop' else 2.22
        caption = badge+' · '+name+(' [右键海晶灯]' if group == 'shop' else '')
        label = json.dumps(dict(text=caption, color=colour, bold=True), ensure_ascii=False)
        # Fixed, localised labels. Keep vanilla depth testing, never reveal through walls.
        signs.append(f'execute in minecraft:overworld positioned {x+.5} {y+height:.2f} {z+.5} '
                     f'if loaded ~ ~ ~ if entity @a[distance=..36] '
                     f'unless entity @e[type=minecraft:text_display,tag={tag},distance=..1] '
                     'run summon minecraft:text_display ~ ~ ~ '
                     f'{{Tags:["{tag}"],billboard:"center",alignment:"center",shadow:1b,view_range:0.28f,'
                     f'see_through:0b,background:-955374320,text:\'{label}\'}}')
    signs.append('schedule function rainport:signs 20t replace')
    write(funcs/'signs.mcfunction','\n'.join(signs))


def normalize(output):
    # Archive and tracked datapack files must have identical bytes on all hosts.
    for path in output.rglob('*'):
        if path.suffix in ('.mcfunction', '.json', '.mcmeta'):
            path.write_bytes(path.read_bytes().replace(b'\r\n', b'\n'))


def build(src, parent):
    out = parent / WORLD
    assert src != out and not out.exists() and not out.with_suffix('.zip').exists()
    level = n.load(src/'level.dat')
    data = level['Data']
    assert data['DataVersion'] == 3955 and str(data['LevelName']) == 'Mirage · 雨夜临港 0.4'
    assert 'Player' not in data and not (src/'session.lock').exists()
    data.update(LevelName=n.String(TITLE), Difficulty=n.Byte(2), GameType=n.Int(1),
                SpawnX=n.Int(34), SpawnY=n.Int(65), SpawnZ=n.Int(283), SpawnAngle=n.Float(180))
    data['GameRules'].update({k:n.String(v) for k,v in {
        'mobGriefing':'false','keepInventory':'true','doFireTick':'false','doMobSpawning':'false',
        'naturalRegeneration':'false','doImmediateRespawn':'true',
        'doDaylightCycle':'false','doWeatherCycle':'false','spawnRadius':'0','doInsomnia':'false'}.items()})
    data['DataPacks']['Enabled'] = n.List[n.String](['vanilla','file/rainport'])
    terrain = Region(src/'region/r.0.0.mca')
    for pos, state in SENTINELS.items():
        assert terrain.get(pos) in ('polished_deepslate','stone_bricks')
        terrain.set(pos, state)
    for key, (_, group) in SIGNS.items():
        x,y,z = POINTS[key]
        assert terrain.get((x,y,z)) == 'air'
        terrain.set((x,y-1,z), MARKS[group][0])
        if group == 'shop':
            # Recess the click target and its dark bezel into the pavement.
            # Preserve the yellow lane stripes, the gate line and all headroom.
            for dx in (-1, 1):
                edge = x+dx,y-1,z
                assert terrain.get(edge) in ('polished_andesite', 'smooth_stone')
                terrain.set(edge, 'dark_prismarine')
    out.mkdir(parents=True)
    buf = io.BytesIO()
    level.write(buf)
    (out/'level.dat').write_bytes(gzip.compress(buf.getvalue(), mtime=0))
    (out/'region').mkdir()
    for name in ('r.-1.0.mca','r.0.-1.mca','r.-1.-1.mca'):
        shutil.copyfile(src/'region'/name,out/'region'/name)
    terrain.write(out/'region/r.0.0.mca')
    pack(src,out)
    return out


def archive(world):
    with ZipFile(world.with_suffix('.zip'),'w',ZIP_DEFLATED,compresslevel=9) as zipout:
        for f in sorted(world.rglob('*')):
            if f.is_file():
                info = ZipInfo(f.relative_to(world.parent).as_posix())
                info.external_attr = 0o100644 << 16
                zipout.writestr(info,f.read_bytes(),compress_type=ZIP_DEFLATED,compresslevel=9)


def check(world):
    """Read the packaged terrain back, including collision and mission-order checks."""
    level = n.load(world/'level.dat')['Data']
    assert level['LevelName']==TITLE and 'Player' not in level
    assert len(GATES)==10 and len(PADS)==11
    assert not (world/'session.lock').exists() and not (world/'playerdata').exists()
    data = world/'datapacks/rainport/data'
    assert all(not (data/f'rainport/function/{name}.mcfunction').exists()
               for name in ('guide','lights','trail','roof','start','tanks','plaza','gantry'))
    for file in data.rglob('*.json'):
        json.loads(file.read_text('utf8'))
    layer = Region(world/'region/r.0.0.mca')
    assert all(layer.get(pt)==state for pt,state in SENTINELS.items())
    assert layer.get((238,106,52))=='white_concrete'
    for x,z,h in [(221,39,10),(254,38,9),(211,56,8),(264,57,10),(251,72,8)]:
        assert layer.get((x,106+h,z))=='red_stained_glass'
    for key, (_, group) in SIGNS.items():
        x,y,z = POINTS[key]
        assert layer.get((x,y-1,z)) == MARKS[group][0]
        if group == 'shop':
            assert all(layer.get((x+dx,y-1,z))=='dark_prismarine' for dx in (-1,1))
            assert all(layer.get((x,y+dy,z))=='air' for dy in range(4))
    def distance_sq(a,b):
        return sum((u-v)**2 for u,v in zip(POINTS[a],POINTS[b]))
    for i,rally in enumerate(('YARD','LOADING','SORTING','ENTRY'),1):
        assert distance_sq(f'SHOP{i}',rally)>49
        if i<4:
            assert 0<distance_sq(f'SHOP{i}',f'AMMO{i}')<=9
    gates = {}
    cells = 0
    for opened,axis,y,lo,hi in GATES:
        for k in range(lo,hi+1):
            x,z = (axis,k) if axis>0 else (k,-axis)
            gates[(x,y,z)]=opened
            for h in range(y,y+3):
                current = layer.get((x,h,z))
                assert current not in {'red_stained_glass','orange_stained_glass','tinted_glass'}
                cells += current=='air'
    # Scan the exact legal floor areas defined by the bounds datapack. Keep a
    # three-block vertical margin. Only the two eastbound ramps change levels.
    legal = set()
    for area in range(1,16):
        pred = json.loads((data/f'rainport/predicate/bounds/zone_{area}.json').read_text('utf8'))
        for term in pred['terms']:
            box = term['predicate']['position']
            for x in range(box['x']['min'],int(box['x']['max'])+1):
                for z in range(box['z']['min'],int(box['z']['max'])+1):
                    y = (65 if area<=4 else 67 if area<=9 else 71 if area<=13 else 107)
                    if area==5 and z>=241:
                        y=65+(x>=284)+(x>=290)
                    if area==10:
                        y=67+sum(x>=t for t in [198,208,218,228])
                    if box['y']['min']<=y<=box['y']['max']:
                        legal.add((x,y,z))
    surfaces = set()
    for pos in legal:
        x,y,z = pos
        floor = layer.get((x,y-1,z))
        if floor.endswith(('_concrete','_terracotta','_froglight','_planks','_bricks',
                           '_grate','_cut_copper','_stained_glass')) or floor in {
            'stone','smooth_stone','sea_lantern','andesite','polished_andesite','iron_block',
            'polished_blackstone','polished_deepslate','deepslate_tiles','shroomlight',
            'waxed_cut_copper','oxidized_copper','waxed_oxidized_copper','dark_prismarine',
            'smooth_quartz','polished_basalt','smooth_basalt','glass','polished_andesite_stairs'}:
            if all(layer.get((x,y+d,z))=='air' for d in range(3)):
                surfaces.add(pos)

    def flood(start, permitted):
        assert start in permitted,start
        distances={start:0}
        queue=[start]
        for pt in queue:
            x,y,z=pt
            for dx,dz in ((1,0),(-1,0),(0,1),(0,-1)):
                dest=(x+dx,y,z+dz)
                if dx and dest not in permitted:
                    dest=(x+dx,y+dx,z)
                    if dest not in permitted:
                        continue
                    sx,sy,sz=max(pt,dest)
                    key,idx=layer.address((sx,sy-1,sz))
                    block,ix=layer.sections[key]
                    state=block['palette'][ix[idx]]
                    if not str(state['Name']).endswith('_stairs') or state['Properties']['facing']!='east':
                        continue
                if dest in permitted and dest not in distances:
                    distances[dest]=distances[pt]+1
                    queue.append(dest)
        return distances

    targets = {
        0: ('SPAWN','PIER'), 1: ('YARD','VALVE','SHOP1','AMMO1'), 4: ('DOCK','OUTPOST'),
        5: ('GANTRY','CRANE','AUX'), 7: ('LOADING','SHOP2','AMMO2'), 8: ('BEND','DEPOT'),
        9: ('TANKS','RELAY_A','RELAY_B','BEACON','SUPPLY'),
        10: ('SORTING','SHOP3','AMMO3'), 12: ('TRAILER',), 13: ('RAMP','PLAZA','AMMO','AA'),
        15: ('LIFT',), 16: ('PLATFORM','ENTRY','ROOF','ROOF_AMMO','SHOP4')}
    assert set(POINTS)==set(sum(targets.values(),()))
    waves = ('PIER','YARD','OUTPOST','GANTRY','LOADING','DEPOT','TANKS',
             'SORTING','TRAILER','PLAZA','ROOF')
    refs = {name:limit for limit,items in targets.items() for name in items}
    pads = {}
    for name,(y,*coords) in zip(waves,PADS):
        assert len(coords)==24
        pads[name]={(x,y,z) for x,z in zip(coords[::2],coords[1::2])}
        assert len(pads[name])==12
    safe = {(x+dx,65,z) for x in (182,192,206,214)
            for dx in range(3) for z in (235,236,252,253)}
    assert all(layer.get((x,y-1,z))=='waxed_oxidized_copper' for x,y,z in safe)
    base = {pt for pt in surfaces if pt[1]<107}
    for opened in targets:
        permitted = {pt for pt in base if gates.get(pt,0)<=opened}
        if opened==16:
            permitted = surfaces-base
        reach = flood(POINTS['PLATFORM' if opened==16 else 'SPAWN'],permitted)
        for name,needed in refs.items():
            if (needed==16)!=(opened==16):
                continue
            assert (POINTS[name] in reach)==(opened>=needed), (name,opened,needed)
        if opened==5:
            assert safe.issubset(reach)
        for name in targets[opened]:
            if name not in pads:
                continue
            wide = {pt for pt in reach if all((pt[0]+u,pt[1],pt[2]+v) in reach
                    for u in (-1,0,1) for v in (-1,0,1))}
            def distance(pt):
                return sum((a-b)**2 for a,b in zip(pt,POINTS[name]))
            closest=min(wide,key=distance)
            assert distance(closest)<=9,(name,closest)
            wide_reach=flood(closest,wide)
            for pt in pads[name]:
                assert pt in wide_reach and distance(pt)>64,(name,pt)
    print(f'Checked {len(POINTS)} anchors, {len(pads)*12} clear spawn pads, {len(safe)} refuge cells, '
          f'{len(GATES)} gate lines ({cells} reversible panes), {len(surfaces)} walkable cells')


def verify(world):
    check(world)
    with ZipFile(world.with_suffix('.zip')) as packaged:
        files={p.relative_to(world.parent).as_posix():p for p in world.rglob('*') if p.is_file()}
        assert set(files)==set(packaged.namelist())
        for name,file in files.items():
            assert packaged.read(name)==file.read_bytes(),name
        print(f'Archive matches {len(files)} files')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source',type=Path)
    parser.add_argument('destination',type=Path,nargs='?')
    parser.add_argument('--check',action='store_true')
    args=parser.parse_args()
    if args.check:
        verify(args.source.resolve())
    elif args.destination:
        built=build(args.source.resolve(),args.destination.resolve())
        archive(built)
        print(f'Created {built} and zip. Run --check on the world directory to verify both.')
    else:
        parser.error('pass a clean V0.4 map and an output directory, or use --check')
