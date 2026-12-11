const {chromium}=require('playwright'),assert=require('assert');
(async()=>{
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--autoplay-policy=no-user-gesture-required','--mute-audio']})
try{
const p=await browser.newPage({viewport:{width:390,height:844}});p.setDefaultTimeout(7000);const errors=[];
p.on('pageerror',e=>errors.push(e.message));
let fails=0,real=false;
await p.route('**/*',async r=>{
const u=new URL(r.request().url());
if(u.pathname==='/api/stream'){
if(real)return r.continue();
fails++;return r.fulfill({status:502,body:"offline"})}
if(u.pathname.startsWith('/api/'))return r.fulfill({json:u.pathname==='/api/state'?{paired:true,access:{hasAccess:true}}:[]})
if(u.hostname==='127.0.0.1')return r.continue()
return r.abort()
});
await p.setViewportSize({width:1304,height:807});
await p.goto(process.env.LOCAL_URL,{waitUntil:'domcontentloaded'});await p.waitForFunction(()=>typeof S!=='undefined' && S.acc && document.body && !document.body.classList.contains('booting'));
await p.evaluate(()=>{playList([{id:"a",title:"Into It",artist:"Chase Atlantic"},{id:"b",title:"Friends",artist:"Chase Atlantic"}],0)});
await p.waitForFunction(()=>S.wantPlay===false);
await p.waitForTimeout(1200);
const state=await p.evaluate(()=>[S.idx,S.cur.title,S.playing,document.querySelectorAll('#toasts .toast').length]);console.log('offline',fails,state);assert.equal(fails,2);assert.deepEqual(state,[0,'Into It',false,0]);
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
await p.route('**/api/app/update',r=>r.fulfill({json:{ok:true,available:true,versionName:'7.3.0',build:58,url:'https://github.com/Drill23/lume-music/releases/download/v7.3.0/Lume-Music-Windows-Instalador.exe'}}));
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
