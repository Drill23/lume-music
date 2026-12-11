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
const state=await p.evaluate(()=>[S.idx,S.cur.title,S.playing,document.querySelectorAll('#toasts .toast').length]);console.log('offline',fails,state);assert.equal(fails,2);assert.deepEqual(state,[0,'Into It',false,1]);
real=true;await p.evaluate(()=>togglePlay());await p.waitForFunction(()=>activeDeck().currentTime>1.1,null,{timeout:30000});
console.log('real audio',await p.evaluate(()=>[S.cur.title,activeDeck().currentTime,activeDeck().duration,AC.state]));
await p.evaluate(()=>{S.acc.preferences.crossfadeSeconds=3;activeDeck().currentTime=activeDeck().duration-8});
await p.waitForFunction(()=>S.idx===1&&activeDeck().currentTime>4,null,{timeout:25000});
console.log('crossfade',await p.evaluate(()=>[S.idx,S.cur.title,S.deck,S.xfading,activeDeck().currentTime,standbyDeck().paused]));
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
console.log('pageerrors',errors);assert.equal(errors.length,0);
}finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
