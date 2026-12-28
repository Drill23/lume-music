const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const path=require('path');
const url=process.env.LOCAL_URL;
const out=process.env.LUME_LYRIC_SHOTS;
(async()=>{
 const b=await chromium.launch({channel:'chrome',headless:true});
 try {
 const p=await b.newPage({locale:'pt-BR',hasTouch:true,viewport:{width:390,height:844}});
 const c=await p.context().newCDPSession(p);
 p.setDefaultTimeout(4500);
 const errors=[];p.on('pageerror',e=>errors.push(e.message));
 await p.route('**/*',r=>{
  const u=new URL(r.request().url());
  if(u.pathname.startsWith('/api/'))return r.fulfill({json:u.pathname==='/api/state'?{paired:true,linkVersion:2,access:{hasAccess:true}}:[]});
  if(u.origin===url)return r.continue();
  return r.abort()
 });
 async function init(dev='phone',size=[390,844]){
  await p.setViewportSize({width:size[0],height:size[1]});await p.goto(url+'/studio.html');
  await p.evaluate(dev=>{
   window.testQueue=Array.from({length:19},(_,i)=>[i+4,['Primavera','Chuva de verão','Cores do mar','Dois rios','Amanhecer','Entre montanhas','Quintal','Um lugar ao sol'][i%8],'Lume Teste','']);
   window.msgs=[];
   window.LumeNative={send(data){window.msgs.push(JSON.parse(data))}};
   lume({[dev]:true,id:'song',lang:'pt-BR',title:'Lume',artist:'Teste',duration:150,time:18,queue:window.testQueue,queueRev:12,playing:false});queue();
  },dev);
  await p.waitForTimeout(395);
 }
 const at=async(sel,n=0)=>{const r=await p.locator(sel).nth(n).boundingBox();return {x:Math.round(r.x+r.width/2),y:Math.round(r.y+r.height/2)}};
 async function gesture(a,dx,dy,hold=0,abort=false){
  const point=(type,x,y)=>c.send('Input.dispatchTouchEvent',{type,touchPoints:type==='touchEnd'||type==='touchCancel'?[]:[{x,y}]});
  await point('touchStart',a.x,a.y);
  for(let j=1;j<=9;j++)await point('touchMove',a.x+dx*j/9,a.y+dy*j/9);
  if(hold)await p.waitForTimeout(hold);
  await point(abort?'touchCancel':'touchEnd');await p.waitForTimeout(90)
 }
 const msgs=()=>p.evaluate(()=>window.msgs.map(m=>[m.name,m.arg]));
 const reset=async()=>{await p.evaluate(()=>{hide();window.msgs=[];lume({queue:window.testQueue,queueRev:12});queue()});await p.waitForTimeout(380)};
 await init();
 assert.equal(await p.locator('.grip').count(),19);
 assert.equal(await p.locator('.discard:visible').count(),0);
 if(out)await p.screenshot({path:path.join(out,'fila-celular.png')});
 const a=await at('.grip'),d=(await at('.grip',1)).y-a.y;
 await gesture(a,0,d*3);assert.deepEqual(await msgs(),[['move','4,7,12']]);
 await reset();await gesture(await at('.grip',3),0,-3*d);assert.deepEqual(await msgs(),[['move','7,4,12']]);
 await reset();await gesture(await at('.grip',1),0,d*2,0,true);assert.deepEqual(await msgs(),[]);
 await reset();await gesture(await at('.songName',2),0,-d*1.35);assert.deepEqual(await msgs(),[]);
 for(const dir of [-1,1]){
  await reset();const q=await at('.songName',1);q.x=dir<0?262:62;
  await gesture(q,dir*195,2);
  // Both gestures are non-destructive. Left asks for a playlist, right queues next.
  assert.deepEqual(await msgs(),[[dir<0?'queueList':'queueNext','5,5,12']])
 }
 await reset();await gesture(await at('.songName'),-67,0);
 assert.deepEqual(await msgs(),[]);assert.equal(await p.locator('.discard:visible').count(),0);
 await p.waitForTimeout(420);await p.locator('.grip').first().tap();
 assert.equal(await p.locator('.discard:visible').count(),1);
 await p.locator('.discard:visible').tap();
 assert.deepEqual(await msgs(),[['remove','4,4,12']]);
 await reset();const box=await p.locator('#content').boundingBox();const top=await at('.grip');
 await gesture(top,0,box.y+box.height-8-top.y,360);
 assert(await p.evaluate(()=>$('content').scrollTop>0));assert.equal((await msgs()).length,1);
 console.log('touch up/down, cancel, scroll, swipe left/right, short swipe, auto-scroll passed');
 await init('tv',[1280,720]);
 const key=key=>p.evaluate(key=>lumeKey(key),key);
 await key('ArrowDown');
 assert.equal(await p.evaluate(()=>document.activeElement.className),'grip');
 await key('Enter');await key('ArrowDown');await key('ArrowDown');
 if(out)await p.screenshot({path:path.join(out,'fila-tv.png')});
 await key('Enter');assert.deepEqual(await msgs(),[['move','4,6,12']]);
 await reset();await key('ArrowDown');await key('Enter');await key('ArrowDown');await key('Escape');
 assert.deepEqual(await msgs(),[]);assert.equal(await p.evaluate(()=>sheet),'queue');
 await key('Enter');await key('ArrowLeft');await key('Enter');assert.deepEqual(await msgs(),[['remove','4,4,12']]);
 await reset();await key('ArrowDown');await key('Enter');await key('ArrowDown');
 await p.evaluate(()=>lume({queue:window.testQueue.slice(1),queueRev:13}));
 assert.equal(await p.locator('.grabbed').count(),0);assert.deepEqual(await msgs(),[]);
 console.log('TV pick, move, confirm, cancel, trash and queue change passed');
 await p.goto(url,{waitUntil:'domcontentloaded'});await p.waitForFunction(()=>typeof S!=='undefined'&&S.acc&&!document.body.classList.contains('booting'));
 await p.evaluate(()=>{
  const items=['A','B','C','D','E'].map((title,i)=>({id:'demo'+i,title,artist:'local',duration:120,artworkURL:''}));
  S.queue=items.slice();S.idx=0;S.cur=S.queue[0];S.playing=false;S.wantPlay=false;openSide('queue');openStudio()
 });
 const frame=p.frameLocator('#lumeStudio');await frame.locator('#queue').click();
 await frame.locator('.grip').first().waitFor();
 const x=await frame.locator('.grip').first().boundingBox(),y=await frame.locator('.grip').nth(3).boundingBox();
 await p.mouse.move(x.x+20,x.y+22);await p.mouse.down();await p.mouse.move(y.x+20,y.y+22,{steps:12});await p.mouse.up();
 await p.waitForTimeout(500);
 const order=()=>p.evaluate(()=>S.queue.map(t=>t.title).join('')+S.idx);
 assert.equal(await order(),'ACDEB0');
 await frame.locator('#close').click();await frame.locator('#back').click();
 await p.locator('#spBody .row-grip').nth(2).press('ArrowUp');
 assert.equal(await order(),'ACEDB0');
 console.log('Windows mouse via native host, side panel arrow and current index passed');
 assert.deepEqual(errors,[])
 } finally {await b.close()}
})().catch(e=>{console.error(e);process.exit(1)})
