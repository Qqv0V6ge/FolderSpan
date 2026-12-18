// Started by verify_plugin_media_browser.py. The credential on stdin belongs only to the disposable host.
const assert = require('node:assert/strict');
const {existsSync, readFileSync, unlinkSync, writeFileSync} = require('node:fs');
const {dirname,join} = require('node:path');
const {chromium} = require(process.env.FOLDERSPAN_PLAYWRIGHT || 'playwright');
const [origin, out, port, pin, pkg, pluginId, pageId] = process.argv.slice(2);
const secret = readFileSync(0, 'utf8');
assert(new URL(origin).hostname === '127.0.0.1', 'Expected isolated loopback host');
const report = {origin, checks:[], resources:[], pageErrors:[]};
function match(page,label) {
  return page.getByRole('button',{name:label,exact:true}).or(page.getByRole('menuitem',{name:label,exact:true})).or(page.getByRole('tab',{name:label,exact:true})).or(page.getByText(label,{exact:true})).first();
}
function pluginTitle(page) {
  return page.getByText(/^(媒体 Widget 合成样例|插件开发示例|Plugin Development Examples)$/).first();
}
async function click(page,label) {
  const control=match(page,label);
  await control.waitFor({timeout:20000});
  await control.scrollIntoViewIfNeeded();
  await page.waitForTimeout(350);
  const box=await control.boundingBox();
  assert(box,label+' has no bounds');
  await page.mouse.click(box.x+box.width/2,box.y+box.height/2,{delay:100});
  console.log('clicked',label);
}
async function waitForState(page,pattern) {
  const deadline=Date.now()+20000;
  while(Date.now()<deadline){
    if(pattern.test(await page.locator('body').ariaSnapshot()))return;
    await page.waitForTimeout(150);
  }
  throw Error('Missing signed sample state '+pattern);
}
async function waitForSignedPage(page) {
  const sample=match(page,'HTTPS 样片');
  const stopped=page.getByRole('heading',{name:/The plugin stopped before it could finish/});
  await Promise.race([sample.waitFor({timeout:90000}),stopped.waitFor({timeout:90000})]);
  if(await stopped.isVisible()){
    report.startupReloads=(report.startupReloads||0)+1;
    await click(page,'Reload');
    console.log('retried signed page using the visible runtime recovery action');
  }
  await sample.waitFor({timeout:90000});
}
async function login(page) {
  const signIn=match(page,'Sign in');
  if (!await signIn.isVisible()) await Promise.race([signIn.waitFor({timeout:80000}),match(page,'Toolbox').waitFor({timeout:80000}),match(page,'HTTPS 样片').waitFor({timeout:80000})]);
  if (await signIn.isVisible()) {
    const password=page.getByRole('textbox',{name:'Access secret'});
    const render=()=>page.evaluate(()=>new Promise(resolve=>{
      let remaining=8; const frame=()=>--remaining?requestAnimationFrame(frame):resolve(); requestAnimationFrame(frame);
    }));
    await page.bringToFront();
    const bounds=await password.boundingBox();
    const editable=()=>page.evaluate(()=>{
      let el=document.activeElement; while(el?.shadowRoot?.activeElement)el=el.shadowRoot.activeElement;
      return el && (el.isContentEditable || ['INPUT','TEXTAREA'].includes(el.tagName));
    });
    for(const [x,y] of [[bounds.x+36,bounds.y+bounds.height/2],[600,541],[620,552],[610,532]]){
      await page.mouse.click(x,y,{delay:100}); await render();
      if(await editable())break;
    }
    await page.keyboard.press('Control+A'); await page.keyboard.insertText(secret.trim()); await render();
    if(!await page.getByRole('button',{name:'Sign in',exact:true}).isEnabled()) {
      await password.click({force:true}); await render(); await page.keyboard.press('Control+A'); await page.keyboard.type(secret.trim(),{delay:10}); await render();
    }
    await click(page,'Sign in');
    await signIn.waitFor({state:'hidden',timeout:30000});
  }
}
(async()=>{
  const browser=await chromium.launch({executablePath:process.env.FOLDERSPAN_CHROMIUM,args:['--enable-unsafe-swiftshader','--use-gl=angle','--use-angle=swiftshader','--disable-background-timer-throttling','--disable-renderer-backgrounding','--no-proxy-server',
    '--host-resolver-rules=MAP media.example.test 127.0.0.1:'+port,'--ignore-certificate-errors-spki-list='+pin]});
  let page;
  try{
    report.browser=browser.version();
    const context=await browser.newContext({locale:'en-US',viewport:{width:1280,height:960}});
    await context.addInitScript(()=>{
      const refs=[];
      const audioNodes=[];
      for(const method of ['createGain','createBiquadFilter','createAnalyser']){
        const prototype=globalThis.BaseAudioContext?.prototype;
        const original=prototype?.[method];
        if(!original)continue;
        prototype[method]=function(...args){
          const node=original.apply(this,args);
          audioNodes.push(new WeakRef(node));
          return node;
        };
      }
      globalThis.readAudioEffects=()=>audioNodes.map(ref=>ref.deref()).filter(node=>node&&node.context.state!=='closed').map(node=>{
        if(node instanceof GainNode)return {gain:node.gain.value};
        if(node instanceof BiquadFilterNode)return {bandHz:node.frequency.value,bandDb:node.gain.value};
        const values=new Float32Array(node.fftSize);
        node.getFloatTimeDomainData(values);
        return {rms:Math.sqrt(values.reduce((sum,x)=>sum+x*x,0)/values.length)};
      });
      const create=Document.prototype.createElement;
      Document.prototype.createElement=function(...args){
        const element=create.apply(this,args);
        if(element instanceof HTMLMediaElement) refs.push(new WeakRef(element));
        return element;
      };
      globalThis.readMediaProbe=()=>refs.map(ref=>ref.deref()).filter(Boolean).map(el=>({
        tag:el.tagName,paused:el.paused,ready:el.readyState,time:el.currentTime,
        rate:el.playbackRate,volume:el.volume,muted:el.muted,loop:el.loop,
        width:el.videoWidth,height:el.videoHeight,frames:el.getVideoPlaybackQuality?.().totalVideoFrames,
        audioBytes:el.webkitAudioDecodedByteCount,
      }));
      globalThis.playingBlob=()=>refs.map(ref=>ref.deref()).find(el=>el&&!el.paused&&el.currentSrc.startsWith('blob:'))?.currentSrc;
    });
    // Same disposable onboarding fixture as the client's registered Web route tests.
    await context.addInitScript(origin=>{
      if(location.origin!==origin)return;
      const prefix='runtime:'+origin.length+':'+origin+':';
      localStorage.setItem(prefix+'settings.app.onboarding.completed','true');
      localStorage.setItem(prefix+'settings.app.welcomeAgreement.accepted.2.0','true');
    },origin);
    report.onboarding='preconfigured for this disposable browser profile';
    context.on('request',r=>{if(r.url()===origin+'/api/web-ui/login') console.log('login sent expected fixture credential',r.postDataJSON()?.secret===secret.trim());});
    context.on('response',r=>{if(r.url()===origin+'/api/web-ui/login') console.log('login status',r.status());});
    await context.route(/^https?:\/\//,route=>{
      const u=new URL(route.request().url());
      if(u.origin===origin){
        if(u.pathname==='/api/web-ui/login' && route.request().method()==='POST') {
          // Log in normally to this disposable host with its own ephemeral credential.
          const payload=route.request().postDataJSON();
          report.credentialProvidedAtLoginRequest ||= payload.secret!==secret.trim();
          return route.continue({postData:JSON.stringify({...payload,secret:secret.trim()})});
        }
        return route.continue();
      }
      if(u.origin==='https://media.example.test'){report.resources.push(u.pathname);return route.continue();}
      return route.abort();
    });
    page=await context.newPage();
    page.on('pageerror',e=>report.pageErrors.push(String(e).slice(0,400)));
    await page.goto(origin,{waitUntil:'domcontentloaded',timeout:90000});
    await login(page);
    for(const label of ['Use local features only','Skip']){
      await Promise.race([match(page,label).waitFor({timeout:10000}),match(page,'Toolbox').waitFor({timeout:10000})]).catch(()=>{});
      if(await match(page,label).isVisible())await click(page,label);
    }
    await click(page,'Toolbox'); await click(page,'Plugins');
    for(let attempt=0; attempt<3; attempt++){
      await click(page,'More actions');
      if(await match(page,'Install from file').waitFor({timeout:2500}).then(()=>true,()=>false))break;
    }
    const chooser=page.waitForEvent('filechooser');
    await click(page,'Install from file'); await (await chooser).setFiles(pkg);
    const allow=match(page,'Allow');
    await Promise.race([allow.waitFor({timeout:30000}),pluginTitle(page).waitFor({timeout:30000})]);
    if(await allow.isVisible())await click(page,'Allow');
    await pluginTitle(page).waitFor();
    report.checks.push('signed package installed');
    const management=page;
    page=await context.newPage(); page.on('pageerror',e=>report.pageErrors.push(String(e).slice(0,400)));
    await page.goto(`${origin}/?pluginWindow=1&pluginId=${encodeURIComponent(pluginId)}&pageId=${encodeURIComponent(pageId)}`,{waitUntil:'domcontentloaded',timeout:90000});
    await login(page);
    await waitForSignedPage(page);
    report.checks.push('registered plugin.web-window reached the signed media page');
    await page.screenshot({path:join(out,'signed-page.png')});
    for(const mode of ['video','audio']) {
      if(mode==='audio') await click(page,'音频模式');
      await click(page,'HTTPS 样片');
      await match(page,'自绘控件').or(match(page,'内置控件')).first().waitFor({timeout:20000});
      const nativePlay=mode==='video'&&await match(page,'Play').isVisible();
      if(!nativePlay&&await match(page,'自绘控件').isVisible())await click(page,'自绘控件');
      for(let n=0;n<3;n++){
        await click(page,nativePlay?'Play':'播放');
        if(await page.waitForFunction(tag=>globalThis.readMediaProbe().some(el=>el.tag===tag&&!el.paused&&el.time>.05),mode.toUpperCase(),{timeout:2000}).then(()=>true,()=>false))break;
      }
      report[mode+'Decoder']=await page.evaluate(()=>globalThis.readMediaProbe());
      const active=report[mode+'Decoder'].find(el=>el.tag===mode.toUpperCase()&&!el.paused&&el.time>0);
      assert(active,mode+' did not advance');
      if(mode==='video') assert(active.width===320&&active.height===180&&active.frames>0,'Expected decoded video frames');
      if(mode==='audio') assert(active.audioBytes>0,'Expected decoded audio bytes');
      await page.screenshot({path:join(out,mode+'.png')});
      if(nativePlay) {await click(page,'Pause'); await click(page,'自绘控件');}
      else await click(page,'暂停');
      await click(page,'定位 1 秒');
      await page.waitForFunction(tag=>globalThis.readMediaProbe().some(el=>el.tag===tag&&el.ready>0&&el.paused&&Math.abs(el.time-1)<.25),mode.toUpperCase(),{timeout:10000});
      report.checks.push(mode+' playback progress, pause and seek');
      if(mode==='video'){
        await click(page,'页内放大'); await click(page,'退出页内放大');
        assert.equal(context.pages().length,2);
        report.checks.push('video expansion in same page');
      }else{
        await click(page,'静音');
        await page.waitForFunction(()=>readMediaProbe().some(el=>el.tag==='AUDIO'&&(el.volume===0||el.muted)));
        await click(page,'取消静音');
        await click(page,'音量 50%'); await click(page,'1.25 倍速');
        await page.waitForFunction(()=>readMediaProbe().some(el=>el.tag==='AUDIO'&&el.volume===.5&&el.rate===1.25));
        await click(page,'增益 +2 dB'); await click(page,'EQ 440 Hz'); await click(page,'循环'); await click(page,'播放');
        await page.waitForFunction(()=>{
          const nodes=readAudioEffects();
          return nodes.some(n=>Math.abs(n.gain-Math.pow(10,2/20))<.001)&&
                 nodes.some(n=>n.bandHz===440&&n.bandDb===3)&&nodes.some(n=>n.rms>.001);
        },null,{timeout:10000});
        report.audioEffects=await page.evaluate(()=>readAudioEffects());
        await page.waitForFunction(()=>readMediaProbe().some(el=>el.tag==='AUDIO'&&el.time>4&&!el.paused));
        await page.waitForFunction(()=>readMediaProbe().some(el=>el.tag==='AUDIO'&&el.time<2&&!el.paused));
        await click(page,'停止'); await waitForState(page,/stopped · 0\//);
        report.checks.push('mute, volume, playback rate, loop, stop, +2 dB gain and 440 Hz/+3 dB filter with a nonzero audio signal');
      }
    }
    assert(report.resources.includes('/pattern.mp4') && report.resources.includes('/tone.mp3'));
    await click(page,'视频模式');
    const manifestLoaded=page.waitForResponse(r=>r.url()==='https://media.example.test/stream.m3u8'&&r.status()===200);
    await click(page,'HTTPS HLS'); await manifestLoaded;
    await waitForState(page,/ready · 0\/[1-9]\d* ms/);
    await click(page,'播放');
    await page.waitForFunction(()=>globalThis.readMediaProbe().some(el=>el.tag==='VIDEO'&&!el.paused&&el.frames>1&&el.time>.05));
    report.checks.push('authorized fMP4 HLS decoded in the inline video widget');
    await click(page,'暂停');
    const captionLoaded=page.waitForResponse(r=>r.url()==='https://media.example.test/captions.vtt'&&r.status()===200);
    await click(page,'WebVTT'); await captionLoaded;
    await waitForState(page,/paused · /);
    writeFileSync(join(out,'delay-segment'),'');
    try{
      await click(page,'下载'); await waitForState(page,/downloading · /);
      const deadline=Date.now()+5000;
      while(!existsSync(join(out,'segment-in-flight'))&&Date.now()<deadline)await page.waitForTimeout(50);
      assert(existsSync(join(out,'segment-in-flight')),'Expected an in-flight HTTPS segment');
      await click(page,'取消下载'); await waitForState(page,/none · 0\//);
    }finally{unlinkSync(join(out,'delay-segment'));}
    await click(page,'使用离线副本'); await waitForState(page,/not_found/);
    report.checks.push('in-flight HTTPS segment download cancelled and partial copy unavailable offline');
    await click(page,'使用在线来源'); await waitForState(page,/ready · 0\/[1-9]\d* ms/);
    await click(page,'下载');
    await waitForState(page,/available · /);
    const mediaRequests=()=>report.resources.filter(path=>/\.(m3u8|m4s|mp4)$/.test(path)).length;
    const beforeOffline=mediaRequests();
    await click(page,'使用离线副本');
    await waitForState(page,/ready · 0\/[1-9]\d* ms/);
    await click(page,'播放');
    await page.waitForFunction(()=>globalThis.readMediaProbe().some(el=>el.tag==='VIDEO'&&!el.paused&&el.frames>1&&el.time>.05));
    assert.equal(mediaRequests(),beforeOffline,'Offline playback requested media from the fixture server');
    await click(page,'暂停');
    await click(page,'删除下载');
    await waitForState(page,/none · 0\//);
    report.checks.push('authorized HLS decoded, original segments cached and played offline without a media request, copy deleted');
    const folder=page.getByRole('textbox',{name:'样片目录（本地绝对路径）'});
    await page.mouse.move(600,400);
    await page.mouse.wheel(0,-10000);
    await page.waitForTimeout(500);
    for(let attempt=0;attempt<3;attempt++){
      const bounds=await folder.boundingBox();
      await page.mouse.click(bounds.x+24,bounds.y+bounds.height/2,{delay:120});
      await page.waitForTimeout(300);
      await page.keyboard.press('Control+A');
      if(attempt===1) await page.keyboard.type('/browser-media',{delay:120}); else await page.keyboard.insertText('/browser-media');
      await page.waitForTimeout(400);
      await click(page,'授权样片目录');
      if(await match(page,'Grant access').waitFor({timeout:2500}).then(()=>true,()=>false))break;
    }
    await click(page,'Grant access');
    for(const [mode,name] of [['video','pattern.mp4'],['audio','tone.mp3']]){
      await click(page,mode==='video'?'视频模式':'音频模式');
      await click(page,'选择本地样片');
      const open=page.waitForEvent('filechooser');
      await click(page,'Choose local media');
      await (await open).setFiles(join(dirname(pkg),'fixtures',name));
      await waitForState(page,/ready · 0\/[1-9]\d* ms/);
      if(await match(page,'自绘控件').isVisible()) await click(page,'自绘控件');
      await click(page,'播放');
      await page.waitForFunction(tag=>globalThis.readMediaProbe().some(el=>el.tag===tag&&!el.paused&&el.time>.05),mode.toUpperCase());
      await page.screenshot({path:join(out,'local-'+mode+'.png')});
      await click(page,'暂停');
      report.checks.push('browser picker grant and local '+name+' playback');
    }
    // Keep the observer in the management tab so its checks survive navigation and tab closure.
    async function playingAddress() {
      await page.waitForFunction(()=>!!globalThis.playingBlob());
      const address=await page.evaluate(()=>globalThis.playingBlob());
      assert(await management.evaluate(async url=>(await fetch(url,{headers:{Range:'bytes=0-0'}})).ok,address));
      return address;
    }
    async function released(address) {
      await management.waitForFunction(async url=>{
        try { const response=await fetch(url,{headers:{Range:'bytes=0-0'}}); return !response.ok; }
        catch { return true; }
      },address,{timeout:10000,polling:200});
    }
    await click(page,'播放');
    const localAddress=await playingAddress();
    await click(page,'HTTPS 样片');
    await released(localAddress);
    await waitForState(page,/ready · 0\/[1-9]\d* ms/);
    assert.equal(await page.evaluate(()=>!!globalThis.playingBlob()),false);
    report.checks.push('replacing a playing local source revokes its Blob and leaves the new source paused');
    await click(page,'播放');
    const route=page.url();
    const leaveAddress=await playingAddress();
    await page.goto('about:blank');
    await released(leaveAddress);
    report.checks.push('leaving the signed page invalidates the playing media address');
    async function reopenAndPlay() {
      await page.goto(route,{waitUntil:'domcontentloaded',timeout:90000});
      await login(page);
      await waitForSignedPage(page);
      await click(page,'HTTPS 样片');
      await waitForState(page,/ready · 0\/[1-9]\d* ms/);
      await click(page,await match(page,'Play').isVisible()?'Play':'播放');
      return playingAddress();
    }
    const closeAddress=await reopenAndPlay();
    await page.close();
    await released(closeAddress);
    report.checks.push('closing the playing plugin tab invalidates its media address');
    page=await context.newPage();
    page.on('pageerror',e=>report.pageErrors.push(String(e).slice(0,400)));
    const grantAddress=await reopenAndPlay();
    await management.bringToFront();
    const grant='Send HTTPS requests to declared hosts';
    if(!await match(management,grant).isVisible()) {
      const installedShowcase=pluginTitle(management);
      await installedShowcase.waitFor({timeout:20000});
      await installedShowcase.click();
      await management.mouse.move(950,700);
      for(let n=0;n<6&&!await match(management,grant).isVisible();n++){
        await management.mouse.wheel(0,420); await management.waitForTimeout(250);
      }
    }
    await click(management,grant);
    await released(grantAddress);
    await page.bringToFront();
    await page.waitForFunction(()=>globalThis.readMediaProbe().every(el=>el.paused||el.ready===0));
    report.checks.push('revoking the network grant in the management UI invalidates the mounted media address and stops its decoder');
    const deniedAt=report.resources.length;
    await page.reload({waitUntil:'domcontentloaded'});
    await login(page);
    await click(page,'HTTPS 样片');
    await waitForState(page,/permission_denied/);
    assert.equal(report.resources.length,deniedAt,'A revoked origin received a media or artwork request');
    report.checks.push('a fresh plugin window reports permission_denied without a request to the revoked host');
  }catch(error){
    report.error=String(error).replaceAll(secret,'[redacted]').slice(0,800);
    if(page) {
      report.lastDecoder=await page.evaluate(()=>globalThis.readMediaProbe?.()).catch(()=>null);
      const snapshot=(await page.locator('body').ariaSnapshot().catch(()=>'' )).replaceAll(secret,'[redacted]');
      writeFileSync(join(out,'last-page.txt'),snapshot);
      if(!snapshot.includes('Sign in to FolderSpan'))await page.screenshot({path:join(out,'last-page.png')}).catch(()=>{});
    }
    process.exitCode=1;
  }finally{
    writeFileSync(join(out,'receipt.json'),JSON.stringify(report,null,2));
    await browser.close();
  }
})();
