"""Embed the actual glTF and its maps. The resulting viewer works via file://."""
from pathlib import Path
from base64 import b64encode
import json, os
root=Path(os.environ.get('RAINPORT_OUT',Path(__file__).resolve().parents[1]))
models=root/'models'
records=json.loads((models/'index.json').read_text('utf8'))
images=''
for r in records:
    k=r['id']
    r['glb']=b64encode((models/k/(k+'.glb')).read_bytes()).decode()
    for a in (k,k+'_emissive'):
        images+=f'<img hidden id="{a}" src="data:image/png;base64,'+b64encode((models/k/(a+'.png')).read_bytes()).decode()+'">'
(root/'Rainport-Roster.html').write_text(Path(__file__).with_name('index.html').read_text('utf8').replace('/*RECORDS*/',json.dumps(records,ensure_ascii=False,separators=(',',':'))).replace('<!--PNG-->',images),'utf8')
