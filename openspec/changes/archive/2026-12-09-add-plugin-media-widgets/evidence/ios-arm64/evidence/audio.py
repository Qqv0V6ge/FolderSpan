"""仅查询该设备的应用/媒体服务 PID；无命中时不采集。"""
import json,subprocess as sp,sys,re
from pathlib import Path
ev=Path(__file__).resolve().parent;base=ev.parent
sid=(base/'ios-media-udid').read_text().strip()
assert sid=='2D0F7D0E-BA75-4372-87B6-2D03F22A59EF' and (ev/'booted-here').read_text()==sid
label=sys.argv[1];assert re.fullmatch('[a-zA-Z0-9_-]+',label)
pids={}
s=sp.check_output(['xcrun','simctl','--set',str(base/'simulators'),'spawn',sid,'launchctl','list'],text=True)
for row in s.splitlines():
 cols=row.split()
 if len(cols)==3 and cols[0].isdecimal() and (cols[2]=='com.apple.mediaserverd' or re.fullmatch(r'UIKitApplication:com\.folderspan\.FolderSpan\[.*',cols[2])):
  pids[cols[2]]=cols[0]
assert pids,'指定设备中未找到可归属的进程'
p=sp.run([str(ev/'audio-levels'),'2',*pids.values()],text=True,capture_output=True,timeout=10)
v={'sid':sid,'pids':pids,'exitCode':p.returncode,'out':p.stdout,'err':p.stderr}
with (ev/('audio-'+label+'.json')).open('x') as f:json.dump(v,f)
print(json.dumps(v,ensure_ascii=False))
