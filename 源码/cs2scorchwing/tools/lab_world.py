"""Create the independent rooftop lab from a clean v0.4 map; never writes into saves."""
from pathlib import Path
import argparse, json, time, shutil, zipfile
import nbtlib as n

def put(root,name,body):
    dest=root/name
    dest.parent.mkdir(parents=True,exist_ok=True)
    dest.write_text(body if isinstance(body,str) else json.dumps(body,ensure_ascii=False,indent=2),'utf8')

def lab(src,folder):
    out=folder/'Rainport-Scorchwing-05'
    out.mkdir(parents=True,exist_ok=False)
    assert src!=out and (src/'datapacks/rainport').is_dir()
    shutil.copytree(src/'region',out/'region')
    shutil.copytree(src/'datapacks/rainport',out/'datapacks/rainport')
    dat=n.load(src/'level.dat');d=dat['Data']
    assert d['DataVersion']==3955
    d.pop('Player',None)
    d.update(LevelName=n.String('Mirage · 灼翼 0.5 · 天台试验场'),GameType=n.Int(1),Difficulty=n.Byte(2),
             SpawnX=n.Int(238),SpawnY=n.Int(107),SpawnZ=n.Int(78),SpawnAngle=n.Float(180),
             LastPlayed=n.Long(int(time.time()*1000)),allowCommands=n.Byte(1),raining=n.Byte(0),
             clearWeatherTime=n.Int(999999),DayTime=n.Long(3000))
    d['GameRules'].update({k:n.String(v) for k,v in {
        'keepInventory':'true','doMobSpawning':'false','spawnRadius':'0','doDaylightCycle':'false',
        'doFireTick':'false','mobGriefing':'false','doWeatherCycle':'false','doInsomnia':'false'}.items()})
    d['DataPacks']['Enabled']=n.List[n.String](['vanilla','file/rainport','file/scorchlab'])
    dat.save(out/'level.dat',gzipped=True)
    pack=out/'datapacks/scorchlab'
    put(pack,'pack.mcmeta',{'pack':{'pack_format':48,'description':'灼翼 0.5 · 天台训练操作'}})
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
    lines.append('tellraw @s {"text":"重新打开面板  /function scorchlab:help","color":"yellow"}')
    put(funcs,'help.mcfunction','\n'.join(lines)+'\n')
    put(funcs,'practice.mcfunction','scorchwing enter\nexecute unless entity @e[type=cs2scorchwing:scorchwing] run scorchwing spawn\nscorchwing reset\nscorchwing safe on\ntellraw @s {"text":"安全演示已开启。重置会恢复伤害开关。","color":"green"}\n')
    put(funcs,'kit.mcfunction','give @s minecraft:bow[minecraft:enchantments={levels:{"minecraft:power":5,"minecraft:infinity":1}}]\ngive @s minecraft:arrow\ngive @s minecraft:iron_sword\ngive @s minecraft:cooked_beef 16\n')
    with zipfile.ZipFile(folder/'Rainport-Scorchwing-05.zip','w',zipfile.ZIP_DEFLATED,compresslevel=9) as z:
        for f in sorted(out.rglob('*')):
            if f.is_file():z.write(f,f.relative_to(folder))
if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('source',type=Path)
    parser.add_argument('destination',type=Path)
    args=parser.parse_args()
    lab(args.source.resolve(),args.destination.resolve())
