const {chromium}=require('playwright'),fs=require('fs'),path=require('path'),url=require('url');
(async()=>{
const b=await chromium.launch({channel:'chrome',headless:true}),p=await b.newPage({locale:'pt-BR'});
let errors=[],checks=0;
p.on('pageerror',e=>{if(errors.length<8)errors.push(e.stack.slice(0,250))});
const src=url.pathToFileURL(path.resolve(__dirname,"../web/studio.html")).href;
async function init(w,h,dev='phone',mode=17){
 await p.setViewportSize({width:w,height:h});await p.goto(src);
 await p.evaluate(({dev,mode})=>window.lume({[dev]:true,id:'x',artist:'Luna Salles',title:'Entre Dois Mares',album:'Maré Alta',duration:184,buffer:120,time:46,lang:'pt-BR',playing:true,prefs:JSON.stringify({mode,theme:'Adaptativo'}),bands:Array.from({length:24},(_,i)=>.25+.23*Math.sin(i)),level:.57,queue:[[1,'Todo o Azul','Aurora Mar','']]}),{dev,mode});
 await p.waitForTimeout(400)
}
for(const [w,h,dev] of [[390,844],[320,568],[844,390],[960,540,'tv'],[1280,720,'win'],[640,360,'win'],[800,600,'win'],[1920,1080,'tv']]){
 await init(w,h,dev);if(process.env.LUME_GLASS_SHOTS)await p.screenshot({path:path.join(process.env.LUME_GLASS_SHOTS,'n'+w+'.png')});
 for(const m of [15,16,17,18,19,20,13,0,1,3]){
 const e=await p.evaluate(m=>{set('mode',m);
 const a=Array.from(document.querySelectorAll('#shell button,#shell input,#title,#artist,#wall')).filter(x=>x.offsetWidth&&x.offsetHeight);
 const out=[];for(const x of a){const r=x.getBoundingClientRect();if(r.x< -1||r.y< -1||r.bottom>innerHeight+1||r.right>innerWidth+1)out.push(x.id);
 for(const y of a){if(y===x||x.compareDocumentPosition(y)&2)continue;
 const s=y.getBoundingClientRect();if(Math.min(r.right,s.right)-Math.max(r.x,s.x)>2&&Math.min(r.bottom,s.bottom)-Math.max(r.y,s.y)>2)out.push(x.id+'+'+y.id)}
 }return out},m);checks++;if(e.length)errors.push([w,m,e])
 }
 if(dev==='tv')await p.evaluate(()=>{document.getElementById('next').focus();cinema(true);lumeKey('Enter');if(document.activeElement.id!=='next')throw Error('cinema')})
}
await init(390,844);
for(let l of JSON.parse(fs.readFileSync(path.resolve(__dirname,'../../i18n/languages.json')))){
 await p.evaluate(code=>{lume({lang:code});for(const f of [customize,queue,more,scenes,studio,lyrics,loopPanel,credits]){f(); if(!document.getElementById('heading').textContent)throw Error(code);hide()}},l.code);checks+=8
}
await p.evaluate(()=>{lume({opaque:true,reduced:true});if(!body.classList.contains('calm')||!body.classList.contains('solid'))throw Error('sistema')});
console.log({checks,errors:errors.length},JSON.stringify(errors.slice(0,11)));await b.close();if(errors.length)process.exitCode=1
})().catch(e=>{console.error(e);process.exit(1)})
