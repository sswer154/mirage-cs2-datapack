"""Create the v0.5 rooftop lab, or --roster for v0.6, from a clean v0.4 map."""
from pathlib import Path
import argparse, json, time, shutil, zipfile
import nbtlib as n

def put(root,name,body):
    dest=root/name
    dest.parent.mkdir(parents=True,exist_ok=True)
    dest.write_text(body if isinstance(body,str) else json.dumps(body,ensure_ascii=False,indent=2),'utf8')

ROSTER = {
    'volatile': ('殉爆者', '观察引信倒计时，尝试在引爆前脱离范围。'),
    'bulwark': ('盾卫', '比较盾面、腿部和背后的受击效果。'),
    'hunter': ('捕猎者', '观察侧后接近，在它蓄力后横移躲开飞扑。'),
    'cinder': ('引火者', '留意加速和倒地后的燃烧区域。'),
    'spotter': ('标记者', '利用天台立柱遮断标记视线。'),
    'winch': ('牵引者', '观察抛钩与收索，利用掩体中断牵引。'),
    'breaker': ('装甲破坏者', '装备护甲测试重锤，绕后攻击液压装置。'),
}
CLIPS = [('待机','idle'), ('移动','walk'), ('普攻','attack'), ('蓄力','windup'),
         ('技能','skill'), ('硬直','stun'), ('受击','hit'), ('死亡','death')]


def button(label,command,color='aqua'):
    # Always leave the command in chat for the operator to confirm.
    return {'text':'['+label+']  ','color':color,
            'clickEvent':{'action':'suggest_command','value':'/'+command},
            'hoverEvent':{'action':'show_text','contents':{'text':'/'+command}}}


def row(*parts):
    return 'tellraw @s '+json.dumps(['',*parts],ensure_ascii=False,separators=(',',':'))


def roster_menu(funcs):
    back=button('七敌人','function scorchlab:help','gold')
    clear=button('清场','portmob clear','yellow')
    remove=button('移除灼翼','scorchwing remove','yellow')
    status=button('状态','portmob status')
    kit=button('领补给','function scorchlab:kit','green')
    lines=['tag @s add scorchlab_help',
           row({'text':'港区 0.6  ','color':'gold'},button('七人列队','portmob lineup'),status,clear,
               button('灼翼','function scorchlab:boss','gold')),
           row('实战先',kit,'再',button('切生存','gamemode survival @s','green'),
               button('切创造','gamemode creative @s'),remove)]
    for name,(label,hint) in ROSTER.items():
        spawn=f'portmob spawn {name} 238.5 107 63.5'
        pose=f'portmob pose {name} 238.5 107 63.5 '
        lines.append(row({'text':label+'  ','hoverEvent':{'action':'show_text','contents':{'text':hint}}},
                         button('演示',pose+'skill'),button('实战',spawn,'green'),
                         button('动作与幕次','function scorchlab:mob/'+name,'yellow')))
        details=[row({'text':label+'  /  '+name+'  ','color':'gold'},back,status,clear),row(hint),
                 row('演示  ',*[button(t,pose+k) for t,k in CLIPS[:4]]),
                 row('演示  ',*[button(t,pose+k) for t,k in CLIPS[4:]]),
                 row('实战  ',*[button('第'+str(i)+'幕',spawn+' '+str(i),'green') for i in range(1,5)]),
                 row('召唤点被占用时请先清场。灼翼在场时请先移除。'),
                 row(kit,button('回天台','scorchwing enter'),remove)]
        put(funcs,'mob/'+name+'.mcfunction','\n'.join(details)+'\n')
    lines.append(row({'text':'点击后回车确认。重开  /function scorchlab:help','color':'yellow'}))
    put(funcs,'help.mcfunction','\n'.join(lines)+'\n')


def lab(src,folder,roster=False):
    out=folder/('Rainport-Roster-06' if roster else 'Rainport-Scorchwing-05')
    out.mkdir(parents=True,exist_ok=False)
    assert src!=out and (src/'datapacks/rainport').is_dir()
    shutil.copytree(src/'region',out/'region')
    shutil.copytree(src/'datapacks/rainport',out/'datapacks/rainport')
    dat=n.load(src/'level.dat');d=dat['Data']
    assert d['DataVersion']==3955
    d.pop('Player',None)
    title='Mirage · 雨夜临港 0.6 · 七敌人试验场' if roster else 'Mirage · 灼翼 0.5 · 天台试验场'
    d.update(LevelName=n.String(title),GameType=n.Int(1),Difficulty=n.Byte(2),
             SpawnX=n.Int(238),SpawnY=n.Int(107),SpawnZ=n.Int(78),SpawnAngle=n.Float(180),
             LastPlayed=n.Long(int(time.time()*1000)),allowCommands=n.Byte(1),raining=n.Byte(0),
             clearWeatherTime=n.Int(999999),DayTime=n.Long(3000))
    d['GameRules'].update({k:n.String(v) for k,v in {
        'keepInventory':'true','doMobSpawning':'false','spawnRadius':'0','doDaylightCycle':'false',
        'doFireTick':'false','mobGriefing':'false','doWeatherCycle':'false','doInsomnia':'false'}.items()})
    d['DataPacks']['Enabled']=n.List[n.String](['vanilla','file/rainport','file/scorchlab'])
    dat.save(out/'level.dat',gzipped=True)
    pack=out/'datapacks/scorchlab'
    put(pack,'pack.mcmeta',{'pack':{'pack_format':48,'description':title if roster else '灼翼 0.5 · 天台训练操作'}})
    put(pack,'data/minecraft/tags/function/tick.json',{'values':['scorchlab:tick']})
    funcs=pack/'data/scorchlab/function'
    put(funcs,'tick.mcfunction','execute as @a[tag=!scorchlab_help] run function scorchlab:help\n')
    lines=['tag @s add scorchlab_help']
    for msg,color in [('▰  灼翼  0.5   /   天台试验场','gold'),('初始为创造模式。测试伤害时可自行切换生存模式。','white'),('点击下方文字填入命令，确认后回车。','gray')]:
        lines.append('tellraw @s '+json.dumps({'text':msg,'color':color},ensure_ascii=False))
    for buttons in [[('召唤待机','scorchwing spawn'),('安全演示','function scorchlab:practice'),('自动战斗','scorchwing start')],
                    [('冲撞','scorchwing cast charge'),('齐射','scorchwing cast salvo'),('黑闪','scorchwing cast flash'),('龙息','scorchwing cast breath')],
                    [('过热','scorchwing cast overheat'),('处决','scorchwing cast execute'),('测试补给','function scorchlab:kit')],
                    [('显示碰撞盒','scorchwing debug on'),('关闭显示','scorchwing debug off'),('重置','scorchwing reset'),('移除','scorchwing remove')]]:
        lines.append('tellraw @s '+json.dumps(['']+[{'text':'[ '+t+' ]  ','color':'aqua','clickEvent':{'action':'suggest_command','value':'/'+cmd}} for t,cmd in buttons],ensure_ascii=False))
    if roster:
        lines.append(row('召唤灼翼前请先',button('清场','portmob clear','yellow'),
                         button('返回七敌人','function scorchlab:help','gold')))
        roster_menu(funcs)
    else:
        lines.append('tellraw @s {"text":"重新打开面板  /function scorchlab:help","color":"yellow"}')
    put(funcs,'boss.mcfunction' if roster else 'help.mcfunction','\n'.join(lines)+'\n')
    practice=['scorchwing enter','execute unless entity @e[type=cs2scorchwing:scorchwing] run scorchwing spawn']
    if roster:
        practice.append('execute unless entity @e[type=cs2scorchwing:scorchwing] run return 0')
    practice.extend(['scorchwing reset','scorchwing safe on',
                     'tellraw @s {"text":"安全演示已开启。重置会恢复伤害开关。","color":"green"}'])
    put(funcs,'practice.mcfunction','\n'.join(practice)+'\n')
    kit='give @s minecraft:bow[minecraft:enchantments={levels:{"minecraft:power":5,"minecraft:infinity":1}}]\ngive @s minecraft:arrow\ngive @s minecraft:iron_sword\ngive @s minecraft:cooked_beef 16\n'
    if roster:
        kit+=''.join('give @s minecraft:iron_'+piece+'\n' for piece in ('helmet','chestplate','leggings','boots'))
        kit+=row('请自行穿戴铁甲。',button('切生存','gamemode survival @s','green'),button('返回','function scorchlab:help'))+'\n'
    put(funcs,'kit.mcfunction',kit)
    with zipfile.ZipFile(out.with_suffix('.zip'),'w',zipfile.ZIP_DEFLATED,compresslevel=9) as z:
        for f in sorted(out.rglob('*')):
            if f.is_file():z.write(f,f.relative_to(folder))
if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('source',type=Path)
    parser.add_argument('destination',type=Path)
    parser.add_argument('--roster',action='store_true',help='Build the seven-enemy lab with the boss submenu')
    args=parser.parse_args()
    lab(args.source.resolve(),args.destination.resolve(),args.roster)
