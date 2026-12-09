from pathlib import Path
import hashlib,json,math
here=Path(__file__).resolve().parent;e=here/'evidence'
if not e.is_dir():e=here/'receipts'
def load(name):return json.loads((e/name).read_text())
def required(ok,why):
 if not ok:raise ValueError(why)
ids=[item for items in load('devices-final.json')['devices'].values() for item in items]
sid='2D0F7D0E-BA75-4372-87B6-2D03F22A59EF'
required(len(ids)==1 and ids[0]['udid']==sid and ids[0]['state']=='Shutdown','专用设备关机')
required(load('cleanup.json')=={'id':sid,'state':1},'清理回执')
build=load('build.json');required([a['exit'] for a in build]==[65,65,65,0],'构建回执')
app=load('app.json');required(app['bundle']=='com.folderspan.FolderSpan' and app['architecture']=='arm64','iOS ARM64')
inputs=load('inputs.json'); ident=next(d for n,d in inputs['files'].items() if n.endswith('.fsplugin'))
required(ident=='c2108fc157801096381ba31c2e9b152fd89a7a53398ea40a7926b93a41c706b8','原签安装包')
shots=load('screenshots.json')
for name,dig in shots.items():required(hashlib.sha256((e/name).read_bytes()).hexdigest()==dig,name)
ocr=load('ocr.json')
need={'45-video-playing':['playing','100/6000'],'46-video-progress':['playing','900/6000'],'48-video-paused':['paused','1417/6000'],
      '56-vtt-at-one-second':['WebVTT','paused','1000/6000'],'65-audio-progress':['playing','850/6034'],'66-audio-later':['playing','2750/6034'],
      '73-audio-paused-seek':['paused','1000/6034','7034'],'75-stopped':['stopped','0/6034'],'89-loop-evidence':['playing','1500/6034'],
      '91-no-autoplay':['stopped'],'114-no-authorized-directories':['未授权任何目录'],'128-final-denied-audio':['目录访问未获授权'],'131-final-denied-video':['目录访问未获授权']}
for shot,words in need.items():required(all(word in ''.join(ocr[shot]) for word in words),shot)
pid=load('launch.json')['launch'].rsplit(' ',1)[-1]
def level(condition):
 data=load('audio-'+condition+'.json');s=json.loads(data['out'])
 required(data['sid']==sid and len(data['pids'])==1 and list(data['pids'].values())==[pid] and data['exitCode']==0 and s['status']==0 and s['samples']>90000,condition)
 return s
conditions=['normal','gain','eq','muted','restored','before_home','after_home','after_foreground','before-home-3','after-home-3','active_pre_exit','plugin_exited','after_scope_removed']
signals={s:level(s) for s in conditions}
delta=lambda a,b:20*math.log10(signals[a]['rms']/signals[b]['rms'])
gain=delta('gain','normal');eq=delta('eq','gain')
required(abs(gain-2)<.15 and abs(eq-3)<.15,'增益及 EQ')
required(signals['before-home-3']['rms']>.01 and signals['active_pre_exit']['rms']>.01,'切换后台和离页前有声')
for k in ['muted','after_foreground','after-home-3','plugin_exited','after_scope_removed']: required(signals[k]['peak']==0,k)
summary={'device':sid,'pluginSha256':ident,'mainDylibSha256':app['artifacts']['FolderSpan.debug.dylib'],'screenshots':len(shots),'inputs':len(load('timeline.json')),'ocrAssertions':len(need),'process':pid,'signals':signals,'gainDb':gain,'eqDb':eq}
(e/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2))
print('已校验 %d 张原图、%d 个界面状态、%d 个音频条件；增益 %.3f dB，附加 EQ %.3f dB。'%(len(shots),len(need),len(conditions),gain,eq))
