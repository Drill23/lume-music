const {chromium}=require('playwright'),assert=require('assert');
(async()=>{
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--autoplay-policy=no-user-gesture-required','--mute-audio']})
try{
const p=await browser.newPage({locale:'pt-BR',viewport:{width:390,height:844}});p.setDefaultTimeout(7000);const errors=[];
p.on('pageerror',e=>errors.push(e.message));
let fails=0,real=false;
await p.route('**/*',async r=>{
const u=new URL(r.request().url());
if(u.pathname==='/api/stream'){
if(real)return r.continue();
fails++;return r.fulfill({status:502,body:"offline"})}
if(u.pathname.startsWith('/api/'))return r.fulfill({json:u.pathname==='/api/state'?{paired:true,linkVersion:2,access:{hasAccess:true}}:[]})
if(u.hostname==='127.0.0.1')return r.continue()
return r.abort()
});
await p.setViewportSize({width:1304,height:807});
await p.goto(process.env.LOCAL_URL,{waitUntil:'domcontentloaded'});await p.waitForFunction(()=>typeof S!=='undefined' && S.acc && document.body && !document.body.classList.contains('booting'));
const response = await p.evaluate(()=>{
  initAudio();
  const prefs = S.acc.preferences, original = prefs.customEQGains, curves = {};
  for (const [profile,gains] of Object.entries(EQ_PRESETS)){
    prefs.customEQGains=gains;applyEQ();
    const f=new Float32Array(EQ_FREQS),mag=new Float32Array(f.length),ph=new Float32Array(f.length);
    const db=Array(f.length).fill(0);
    for(const node of eqNodes){node.getFrequencyResponse(f,mag,ph);mag.forEach((m,i)=>db[i]+=20*Math.log10(m))}
    curves[profile]=db.map(v=>+v.toFixed(2));
  }
  prefs.customEQGains=original;applyEQ(); return curves;
});
console.log('EQ dB', JSON.stringify(response));
assert(response.Natural.every(db=>Math.abs(db)<.1));
assert(response['Voz & Karaokê'][2]>3.5);
assert(response['Grave Intenso'][0]>3.0);
assert(response['Cinema 3D'][4]>2.0);
assert(new Set(Object.values(response).map(x=>x.join(','))).size===Object.keys(response).length);
const nightCheck = await p.evaluate(()=>{
  const prev = S.acc.preferences.soundProfile;
  S.acc.preferences.soundProfile = 'Natural'; const gNat = effectiveMasterGain();
  S.acc.preferences.soundProfile = 'Modo Noite'; const gNight = effectiveMasterGain();
  S.acc.preferences.soundProfile = prev; applyEQ();
  return { gNat, gNight, hasRawAnalyser: !!rawAnalyser };
});
assert(nightCheck.hasRawAnalyser && nightCheck.gNight < nightCheck.gNat * 0.75);
await p.evaluate(()=>{playList([{id:"a",title:"Into It",artist:"Chase Atlantic"},{id:"b",title:"Friends",artist:"Chase Atlantic"}],0)});
await p.waitForFunction(()=>S.wantPlay===false);
await p.waitForTimeout(1200);
const state=await p.evaluate(()=>[S.idx,S.cur.title,S.playing,document.querySelectorAll('#toasts .toast').length]);console.log('offline',fails,state);assert.equal(fails,3);assert.deepEqual(state,[0,'Into It',false,0]);
assert(await p.locator('#playNotice').isVisible());
await p.evaluate(()=>{
 const el=activeDeck();
 window.realPlay=el.play;
 el.play=()=>Promise.reject(new DOMException('Playback denied','NotAllowedError'));
 togglePlay()
});
await p.waitForFunction(()=>!S.wantPlay && document.getElementById('playNotice').textContent.includes('liberar'));
assert.equal(await p.locator('#toasts .toast').count(),0);
await p.evaluate(()=>{const a=activeDeck();a.play=window.realPlay;const real=a.canPlayType;a.canPlayType=t=>t.includes('webm')?'probably':'';
 if(!streamURL(S.cur).includes('fmt=webm'))throw Error('no codec fallback');a.canPlayType=real});
console.log('Blocked autoplay: same song, inline notice, no popup. WebM fallback OK');
await p.evaluate(()=>openStage());
const studio=p.frameLocator('#lumeStudio');
await studio.getByText('Into It',{exact:true}).waitFor();
await studio.getByRole('button',{name:'Álbum',exact:true}).waitFor();
await studio.locator('#gain').evaluate(el=>{el.value='35';el.dispatchEvent(new Event('input'))});
await p.waitForFunction(()=>S.vol===.35);
await studio.locator('#mute').click();await p.waitForFunction(()=>S.muted);
await studio.locator('#mute').click();await p.waitForFunction(()=>!S.muted);
await studio.locator('#scenes').click();
await studio.getByRole('button',{name:'Cassete',exact:true}).click();
await p.waitForFunction(()=>LS.get('studio8',{}).mode===3);
await studio.locator('#queue').click();
await studio.getByRole('button',{name:'Friends · Chase Atlantic'}).waitFor();
await studio.locator('#close').click();
await studio.locator('#back').click();
await p.waitForFunction(()=>!document.querySelector('#lumeStudio'));
// 1-click Palcos button opens Studio directly on the Palcos picker sheet
await p.locator('#btnPalcos').click();
await studio.getByRole('button',{name:'Íris',exact:true}).waitFor();
await studio.locator('#close').click();
await studio.locator('#back').click();
await p.waitForFunction(()=>!document.querySelector('#lumeStudio'));
// Theme toggle switches dark <-> light cleanly
const themeBefore = await p.evaluate(()=>document.documentElement.getAttribute('data-theme'));
await p.locator('#btnTheme').click();
const themeAfter = await p.evaluate(()=>document.documentElement.getAttribute('data-theme'));
assert.notEqual(themeBefore, themeAfter);
await p.locator('#btnTheme').click();
console.log('Studio, 1-click Palcos, Light/Dark theme, scene persistence, queue and return OK');
real=true;await p.evaluate(()=>togglePlay());await p.waitForFunction(()=>activeDeck().currentTime>1.1,null,{timeout:30000});
console.log('real audio',await p.evaluate(()=>[S.cur.title,activeDeck().currentTime,activeDeck().duration,AC.state]));
await p.evaluate(()=>{S.acc.preferences.crossfadeSeconds=3;activeDeck().currentTime=activeDeck().duration-8});
await p.waitForFunction(()=>S.idx===1&&activeDeck().currentTime>4,null,{timeout:25000});
console.log('crossfade',await p.evaluate(()=>[S.idx,S.cur.title,S.deck,S.xfading,activeDeck().currentTime,standbyDeck().paused]));
await p.evaluate(()=>playList([{id:'swim',title:'Swim',artist:'Chase Atlantic'}],0));
await p.waitForFunction(()=>S.cur.title==='Swim'&&activeDeck().currentTime>1&&S.playing,null,{timeout:30000});
assert.equal(await p.locator('#toasts .toast').count(),0);
console.log('Swim playing',await p.evaluate(()=>[activeDeck().currentTime,activeDeck().duration,AC.state]));
await p.evaluate(()=>{go('artist',{name:'Marcos & Belutti'})});
await p.locator('#arBlock').click();
await p.waitForFunction(()=>blockedSong({artist:'Marcos e Belutti'}) && !blockedSong({sourceService:'Radio',artist:'Marcos & Belutti'}));
await p.locator('#arBlock').click();
await p.waitForFunction(()=>!blockedSong({artist:'Marcos e Belutti'}));
await p.evaluate(()=>{S.acc.playlists.push({id:'test-cover',trackIds:[],name:'Capa'});go('playlist',{id:'test-cover'})});
await p.locator('#plMore').click();
const [chooser]=await Promise.all([p.waitForEvent('filechooser'),p.getByText('Escolher capa',{exact:true}).click()]);
await chooser.setFiles({name:'test.png',mimeType:'image/png',buffer:await p.screenshot({clip:{x:0,y:0,width:120,height:120}})});
await p.waitForFunction(()=>document.querySelector('img.coll-art')?.src.startsWith('data:image/jpeg'));
await p.locator('#plMore').click();
await p.getByText('Restaurar capa original',{exact:true}).click();
await p.waitForFunction(()=>!customArt('playlist:test-cover'));
await p.route('**/api/app/update',r=>r.fulfill({json:{ok:true,available:true,versionName:'8.0.1',build:59,url:'https://github.com/Drill23/lume-music/releases/download/v8.0.1/Lume-Music-Windows-Instalador.exe'}}));
let staged=false;
await p.route('**/api/app/update/install',r=>{staged=r.request().postDataJSON().prepareOnly===true;return r.fulfill({json:{ok:true,ready:true}})});
await p.evaluate(()=>checkAppUpdate(false));
assert(staged);assert((await p.locator('#updStatus').innerText()).includes('verificada'));
console.log('Block / restore, photo / restore, panel / prefetch OK');
await p.locator('#updLater').click();
let manual=false;staged=false;
await p.route('**/api/app/update?manual=1',r=>{manual=true;return r.fulfill({json:{ok:true,available:true,versionName:'9.0.1',build:299,url:'https://github.com/Drill23/lume-music/releases/download/v9.0.1/Lume-Music-Windows-Instalador.exe'}})});
await p.evaluate(()=>go('settings'));
await p.locator('#setCheckUpdate').click();
await p.waitForFunction(()=>document.querySelector('#updTitle').textContent.includes('9.0.1') && !document.querySelector('#updateModal').classList.contains('hidden') && document.querySelector('#updStatus').textContent.includes('verificada'));
assert(manual&&staged);console.log('manual check and stage OK');
console.log('pageerrors',errors);assert.equal(errors.length,0);
}finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
