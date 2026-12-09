"""本批专用模拟器的启动、安装、夹具和清理。preflight 只读取本批输入。"""
import json,hashlib,plistlib,shutil,sys,subprocess as sp,time,os
from pathlib import Path
ev=Path(__file__).resolve().parent
base=ev.parent
assert str(base)=='/private/tmp/folderspan-media-run_001fbb7e9d07'
sid=(base/'ios-media-udid').read_text().strip()
assert sid=='2D0F7D0E-BA75-4372-87B6-2D03F22A59EF'
devices=base/'simulators'
device=devices/sid
def meta():return plistlib.loads((device/'device.plist').read_bytes())
v=meta()
assert v['UDID']==sid and v['runtime']=='com.apple.CoreSimulator.SimRuntime.iOS-27-2' and not v['isDeleted']
assert {p.name for p in devices.iterdir() if (p/'device.plist').is_file()}=={sid}
def sim(action,*args):return sp.run(['xcrun','simctl','--set',str(devices),action,sid,*map(str,args)],check=True,capture_output=True,text=True).stdout.strip()
def digest(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def save(name,data):(ev/name).write_text(json.dumps(data,ensure_ascii=False,indent=2))
samples=base/'samples'; package,=samples.glob('*.fsplugin')
assert digest(package)=='c2108fc157801096381ba31c2e9b152fd89a7a53398ea40a7926b93a41c706b8'
method=sys.argv[1]
bundle='com.folderspan.FolderSpan'
if method=='preflight':
 files=[package,*sorted((samples/'fixtures').iterdir()),*sorted((base/'ios-tools').glob('*.sh')),base/'ios-tools'/'ui-step.py',base/'initial/app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/plugin/PluginInlineMedia.kt',base/'initial/app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/plugin/PluginVideoPreviewPanel.kt']
 save('inputs.json',{'device':v,'files':{str(p.relative_to(base)):digest(p) for p in files}})
 print('预检输入',len(files),'项',sid)
elif method=='boot':
 assert v['state']==1,v['state']
 sim('boot'); (ev/'booted-here').write_text(sid)
 print(sim('bootstatus','-b'))
elif method=='install':
 app=base/'DerivedData/Build/Products/Debug-iphonesimulator/FolderSpan.app'
 info=plistlib.loads((app/'Info.plist').read_bytes())
 assert info['CFBundleIdentifier']==bundle and info['DTPlatformName']=='iphonesimulator',info.get('DTPlatformName')
 exe=app/info['CFBundleExecutable']
 artifacts=[exe,app/'Info.plist',*sorted(app.glob('*.debug.dylib')), *(p for p in sorted(app.glob('Frameworks/*.framework/*')) if p.is_file() and p.suffix=='')]
 arch=sp.check_output(['lipo','-archs',str(exe)],text=True).strip()
 assert 'arm64' in arch
 sim('install',app)
 path=Path(sim('get_app_container',bundle,'data')).resolve()
 assert device.resolve() in path.parents and path.parent.parent.name=='Data'
 doc=path/'Documents';doc.mkdir(exist_ok=True)
 dst=doc/'MediaWidgetSamples'; dst.mkdir(exist_ok=True)
 def stage(p,q):
  if q.exists():assert digest(q)==digest(p)
  else:shutil.copy2(p,q)
  assert digest(q)==digest(p)
 for f in (samples/'fixtures').iterdir():stage(f,dst/f.name)
 stage(package,doc/package.name)
 save('app.json',{'app':str(app),'bundle':bundle,'architecture':arch,'artifacts':{str(p.relative_to(app)):digest(p) for p in artifacts},'data':str(path),'samples':str(dst)})
 print(dst)
elif method=='launch':
 pid=sim('launch',bundle,'-AppleLanguages','(zh-Hans)','-AppleLocale','zh_CN')
 save('launch.json',{'id':sid,'launch':pid,'time':time.time()})
 print(pid)
elif method=='shutdown':
 assert (ev/'booted-here').read_text()==sid
 if v['state'] not in (1,4):sim('shutdown')
 for _ in range(60):
  if meta()['state']==1:break
  time.sleep(.5)
 assert meta()['state']==1,meta()['state']
 save('cleanup.json',{'id':sid,'state':meta()['state']});print('专用设备已关机')
else:raise ValueError(method)
