"""在已获放行的本批设备上执行一项动作，并从其截图保存 OCR 和定位回执。"""
from pathlib import Path
import json,os,re,shutil,subprocess as sp,sys,time
out=Path(__file__).resolve().parent; base=out.parent
sid=(base/'ios-media-udid').read_text().strip()
assert sid=='2D0F7D0E-BA75-4372-87B6-2D03F22A59EF'
assert (out/'booted-here').read_text()==sid
seq,kind,*args=sys.argv[1:];assert re.fullmatch(r'[A-Za-z0-9_-]+',seq)
label='iosd-'+seq
shared=base/'ios-evidence'; shot=shared/(label+'.png')
assert not shot.exists(),shot
if kind=='type-samples':
 kind='type';args=[json.loads((out/'app.json').read_text())['samples']]
res=sp.run(['/usr/bin/python3',str(base/'ios-tools/ui-step.py'),label,kind,*args],capture_output=True,text=True)
if res.returncode:raise RuntimeError(res.stdout+res.stderr)
for ext in ('.json','.png'):shutil.copy2(shared/(label+ext),out/(label+ext))
if os.getenv('IOS_VIEW_ONLY')=='1':
 sp.run(['sips','-s','format','jpeg','-Z','874',str(shot),'--out',str(out/(label+'-preview.jpg'))],check=True,stdout=sp.DEVNULL)
 sys.exit()
ocr=sp.check_output([str(base/'ios-tools/read-screen'),str(shot)],text=True,timeout=12)
(out/(label+'.txt')).write_text(ocr)
print(ocr)
