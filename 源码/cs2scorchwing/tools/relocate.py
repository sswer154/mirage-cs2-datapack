"""Rainport V0.9.2 • python relocate.py X Y Z [--maps maps_relocated_tidal_icebreaker.zip [--icebreaker sea|hull]]
Python 3.9+, standard library. Operates on files only. Never edits a world or an input pack.
"""
import argparse
import json
import math
from pathlib import Path
from zipfile import BadZipFile, ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
ORIGIN = (34, 65, 283)
HELP = 'data/rainport/function/help.mcfunction'


# Both V3 schematics use the same gameplay coordinates. The pack cannot tell
# whether the ocean was pasted, so include it unless the operator opts out.
ICE_TEMPLATES = {
    'sea': ('破冰船 V3（含海域）', 160, 208),
    'hull': ('破冰船 V3（仅船体）', 32, 144),
}


def check_maps(path, rect, icebreaker='sea'):
    """Known V3-Doors and Tidal Station II template footprints including schematic margins."""
    with ZipFile(path) as z:
        ice = json.loads(z.read('data/cs2/icebreaker/raid_v3.json'))
        tidal = json.loads(z.read('data/cs2/cs2_maps/tidal_station.json'))
    if ice['mapId'] != 'Icebreaker-Raid-V3-Doors':
        raise ValueError('不认识此破冰船版本，请核对地图。')
    x, _, z = ice['spawn']['feet']
    # Spawn (0,72,119) is 119 blocks south of the V3-Doors paste anchor.
    label, half_x, half_z = ICE_TEMPLATES[icebreaker]
    z -= 119
    ice_rect = (x-half_x, z-half_z, x+half_x-1, z+half_z-1)
    point = next((p for p in tidal['points'] if p['role'] == 'player' and not p.get('scopes')), None)
    if point is None or point.get('dimension') != 'minecraft:overworld':
        raise ValueError('没有潮汐研究站 II 的主世界玩家点。')
    # First standard player block (39,74,131) from the original positions.json.
    x, z = math.floor(point['x'])-39, math.floor(point['z'])-131
    station = (x-16, z-16, x+255, z+175)
    messages = []
    for name, (left, north, right, south) in [(label, ice_rect), ('潮汐实验室 II', station)]:
        dx = max(left-rect[2]-1, rect[0]-right-1, 0)
        dz = max(north-rect[3]-1, rect[1]-south-1, 0)
        if not (rect[2]<left or rect[0]>right or rect[3]<north or rect[1]>south):
            raise ValueError(f'港区平面与{name}重叠，请换锚点。对方 X {left}..{right}，Z {north}..{south}')
        messages.append(f'{name}估算占地 X {left}..{right}，Z {north}..{south}，两图沿 X / Z 空隙 {dx} / {dz} 格。')
    return messages


def menu():
    for path in (ROOT/'rainport-help.mcfunction', ROOT.parent/'world/Rainport-Campaign-07/datapacks/rainport'/HELP):
        if path.is_file():
            lines = path.read_text(encoding='utf-8').splitlines()
            if lines and all(line.startswith('tellraw @s ') for line in lines):
                return '\n'.join(lines)+'\n'
            raise ValueError('帮助模板异常，请使用本版自带的模板。')
    # A lone copy of the script still produces a self-contained placement pack.
    return 'tellraw @s {"text":"雨夜临港 · /rainport join 入队 · /rainport leave 离队 · /rainport status 进度"}\n'


def generate(x, y, z, out, maps=None, icebreaker='sea'):
    xmin, ymin, zmin = x-66, y-17, z-315
    xmax, ymax, zmax = x+365, y+51, z+52
    if ymin < -64 or y+78 > 319:
        raise ValueError('含天台飞行净空，原版主世界锚点 Y 必须为 -47 至 241。')
    if min(xmin,zmin)<-29999984 or max(xmax,zmax)>=29999984:
        raise ValueError('港区超出原版世界边界。')
    notes = check_maps(maps, (xmin,zmin,xmax,zmax), icebreaker) if maps else [
        '未提供 --maps，未估算旧地图范围。请先确认选区和上空没有其他建筑。']
    base = f'rainport_points_{x}_{y}_{z}'
    target, instructions = out/(base+'.zip'), out/(base+'.txt')
    content = menu()
    dx, dy, dz = (a-b for a,b in zip((x,y,z), ORIGIN))
    lines = [
        f'雨夜临港 V0.9.2　创世神粘贴锚点 {x} {y} {z}　偏移 {dx:+d} {dy:+d} {dz:+d}',
        f'选区 {xmin} {ymin} {zmin} 至 {xmax} {ymax} {zmax}，含空气与水。',
        f'边缘水面方块 Y={y-4}，天台 Y={y+42}，上方至少净空至 Y={y+78}。',
        *notes,
        '地图按模板估算，请另查现场地形、边界和扩建。先备份，使用主世界创造飞行。',
        '将 ZIP 放入当前世界 datapacks。移出所有旧版雨港包和其他雨港平移包，保留潮汐与破冰船合包。',
        '双端同版模组，重启生效。下列命令逐条执行，不旋转、不镜像、不加 -o 或 -a。',
        f'/tp @s {x+.5} {y} {z+.5} 180 0',
        '//schem load rainport-091', '//paste -n', '//size',
        '确认范围后保持位置，粘贴一次。', '//paste',
        '粘贴完成后在主世界核对。', '/rainport anchor',
        '执行 /save-all flush，确认保存完成后正常停服。备份后重开同档，再次核对 /rainport anchor。',
        f'泊位磁石 {x} {y-2} {z}，雕纹凝灰岩 {x+1} {y-2} {z}，信标磁石 {x+174} {y} {z-84}。',
        f'天台中心下的白色混凝土 {x+204} {y+41} {z-231}。',
        '', '可选分片方案（与整图二选一）',
        '每片均回到上面的同一个 /tp 位置，//schem load 名称，再 //paste -n 和 //size，确认后 //paste。']
    for row in range(4):
        for col in range(4):
            a, b = xmin+col*112, zmin+row*96
            lines.append(f'rp91-{row*4+col+1:02d}   {a} {ymin} {b} 至 {min(xmax,a+111)} {ymax} {min(zmax,b+95)}')
    out.mkdir(parents=True, exist_ok=True)
    if target.exists() or instructions.exists():
        raise FileExistsError(f'{base} 已有同名输出。请改用 --out 指定新目录。')
    # Never merge into the CS2 pack. Only two rainport namespaced resources are needed.
    with ZipFile(target,'x',ZIP_DEFLATED) as dest:
        dest.writestr('pack.mcmeta', json.dumps({'pack':{'pack_format':48,
                       'description':f'Rainport 0.9.2 · ({x}, {y}, {z})'}},ensure_ascii=False))
        dest.writestr('data/rainport/placement.json',json.dumps(dict(version=1,x=x,y=y,z=z)))
        dest.writestr(HELP,content)
    with instructions.open('x', encoding='utf-8-sig') as stream:
        stream.write('\n'.join(lines)+'\n')
    print('\n'.join(lines[:5]))
    print(f'已生成 {target}\n粘贴说明 {instructions}')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description='雨夜临港 · 由创世神粘贴点生成战役平移包')
    for axis in ('X','Y','Z'):
        parser.add_argument(axis,type=int)
    parser.add_argument('--maps',type=Path,help='只读估算原版潮汐 II 与破冰船 V3 合包的占地')
    parser.add_argument('--icebreaker',choices=ICE_TEMPLATES,
                        help='配合 --maps，默认 sea 含海域，确认仅粘贴船体才选 hull')
    parser.add_argument('--out',type=Path,default=ROOT,help='输出目录，默认为脚本所在目录')
    args=parser.parse_args()
    if args.icebreaker and not args.maps:
        parser.error('--icebreaker 需要配合 --maps 两图合包使用')
    try:
        generate(args.X,args.Y,args.Z,args.out,args.maps,args.icebreaker or 'sea')
    except (ValueError,KeyError,TypeError,BadZipFile,OSError) as error:
        parser.error(str(error))
