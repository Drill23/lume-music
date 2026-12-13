// LOCAL_URL points to a local server rooted at windows/web.
const { chromium, webkit }=require('playwright');
const assert=require('node:assert/strict');
(async()=>{
const engine=process.argv[2]||'chromium';
const b=engine==='webkit'?await webkit.launch():await chromium.launch({channel:'chrome'});
try{
 const p=await b.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true,locale:'pt-BR'});
 const errors=[];
 p.on('pageerror',err=>errors.push(err.message));
 p.setDefaultTimeout(3500);
 await p.goto(process.env.LOCAL_URL+'/studio.html');
 await p.evaluate(()=>{
  window.playerCalls=[];
  window.immediate=[];
  document.addEventListener('click',ev=>{
   if(!ev.target.closest('#play,#readPlay'))return;
   const before=window.playerCalls.length;
   // A listener on the same event must see the command before any timeout could run.
   window.addEventListener('click',()=>window.immediate.push(window.playerCalls.length===before+1),{once:true});
  },true);
  window.LumeNative={send:raw=>{const m=JSON.parse(raw);if(m.name==='play')window.playerCalls.push(m.name)}};
  lume({id:'tap',title:'Teste de toque',artist:'Lume',lang:'pt-BR',appearance:'light',time:1.2,duration:180,playing:true,synced:true,lines:[[0,'Um',''],[5,'Dois','']],reduced:true});
 });
 const count=()=>p.evaluate(()=>window.playerCalls.length);
 const geometry=()=>p.evaluate(()=>[visualViewport.scale,visualViewport.offsetLeft,visualViewport.offsetTop,scrollX,scrollY]);
 const initial=await geometry();
 for(const id of ['#play','#readPlay']){
  if(id==='#readPlay') await p.locator('#lyrics').tap();
  await p.waitForTimeout(400);
  const target=p.locator(id);
  const r=await target.boundingBox();
  assert(r&&r.height>=44);
  const x=Math.floor(r.x+r.width/2),y=Math.floor(r.y+r.height/2);
  assert.equal(await target.evaluate(e=>getComputedStyle(e).touchAction),'none');
  for(const playing of [true,false]){
   await p.evaluate(playing=>lume({playing,appearance:playing?'light':'dark'}),playing);
   let before=await count();
   for(const n of [2,3,5,1]){
    for(let k=0;k<n;k++){
     await p.touchscreen.tap(x+k%2,y);
     before++;await p.waitForFunction(n=>window.playerCalls.length>=n,before,{timeout:950});
     if(k<n-1)await p.waitForTimeout(65)
    }
    await p.waitForTimeout(75);
    assert.deepEqual(await geometry(),initial,id+' zoom x'+n);
    assert.equal(await count(),before,id+' x'+n+' playing='+playing);
   }
   console.log(engine,id,playing,'single / double / triple / 5 taps OK',initial)
  }
  if(engine==='chromium'){
   const c=await p.context().newCDPSession(p),before=await count();
   await c.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:x-10,y,id:1},{x:x+10,y,id:2}]});
   await c.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
   await p.waitForTimeout(75);assert.deepEqual(await geometry(),initial);assert.equal(await count(),before);
   console.log(engine,id,'two fingers OK');await c.detach()
  }
  const n=await count();await target.evaluate(b=>b.click());assert.equal(await count(),n+1);
  const trace=await p.evaluate(()=>window.immediate);
  assert.equal(trace.length,await count());
  assert(trace.every(Boolean),'deferred transport command');
  console.log(id,'all play/pause commands synchronous',trace.length)
 }
 assert.deepEqual(errors,[]);
}finally{await b.close()}
})().catch(e=>{console.error(e);process.exit(1)})
