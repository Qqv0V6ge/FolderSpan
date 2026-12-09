from pathlib import Path
import subprocess as sp,json,os,time,sys
p=Path(__file__).resolve().parent;base=p.parent;sid=(base/'ios-media-udid').read_text().strip()
assert sid=='2D0F7D0E-BA75-4372-87B6-2D03F22A59EF' and (p/'booted-here').read_text()==sid
tool=base/'ios-tools/media-sim-input';ev=dict(os.environ,MEDIA_WIDGET_SIM_SET=str(base/'simulators'))
with sp.Popen([str(tool),sid],stdin=sp.PIPE,stdout=sp.PIPE,text=True,env=ev) as proc:
 assert json.loads(proc.stdout.readline())
 for k in sys.argv[1:]:
  if k=='samples':
   path=json.loads((p/'app.json').read_text())['samples'].removeprefix('/private')
   sp.run(['xcrun','simctl','--set',str(base/'simulators'),'pbcopy',sid],input=path,text=True,check=True)
   continue
  if k=='read':
   result=sp.check_output(['xcrun','simctl','--set',str(base/'simulators'),'pbpaste',sid],text=True)
   expected=json.loads((p/'app.json').read_text())['samples']
   if not result.startswith(('/private/tmp/folderspan','/tmp/folderspan')):print('夹具路径未复制',len(result));continue
   print('输入完整',result in [expected,expected.removeprefix('/private')],repr(result));continue
  cmd={'id':k,'cmd':'button','button':'home'} if k=='home' else {'id':k,'cmd':'key','key':k,'modifiers':['meta'] if k in ('a','c','v') else []}
  proc.stdin.write(json.dumps(cmd)+'\n');proc.stdin.flush();assert json.loads(proc.stdout.readline())['ok'];time.sleep(.35)
 proc.stdin.close()
