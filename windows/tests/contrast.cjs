const {chromium}=require('playwright'),fs=require('fs'),path=require('path'),url=require('url');
(async()=>{
const b=await chromium.launch({channel:'chrome',headless:true}),p=await b.newPage(),q=await b.newPage();
const src=url.pathToFileURL(path.resolve(__dirname,'../web/studio.html')).href;let records=[];
for(const [w,h,dev] of [[390,844,'phone'],[960,540,'tv']]){
await p.setViewportSize({width:w,height:h});await p.goto(src);
await p.addStyleTag({content:'#title,#artist,.brand{visibility:hidden} *{animation:none!important;transition:none!important}'});
for(const theme of await p.evaluate(()=>Object.keys(themes)))for(let solid of [true,false]){
const ranges=await p.evaluate(({theme,dev,solid})=>{
lume({[dev]:true,lang:'pt-BR',id:'test',title:'Entre Dois Mares',artist:'Luna Salles',album:'Cores',playing:false,duration:245,reduced:solid,opaque:solid,prefs:JSON.stringify({theme,mode:17})});
return ['#title','#artist','.brand'].map(sel=>{let x=document.querySelector(sel),r=x.getBoundingClientRect(),style=getComputedStyle(x);return {sel,box:[r.x,r.y,r.width,r.height],rgb:style.color.match(/[\d.]+/g).map(Number),op:Number(style.opacity)}})
},{theme,dev,solid});
const shot=await p.screenshot({animations:'disabled'});
const row=await q.evaluate(async({data,ranges})=>{
const img=new Image();img.src=data;await img.decode();const c=document.createElement('canvas');c.width=img.width;c.height=img.height;const ctx=c.getContext('2d',{willReadFrequently:true});ctx.drawImage(img,0,0);
const lum=v=>v.slice(0,3).map(x=>x/255).reduce((s,x,i)=>s+[.2126,.7152,.0722][i]*(x<=.04045?x/12.92:Math.pow((x+.055)/1.055,2.4)),0);
return ranges.map(({sel,box:[x,y,w,h],rgb,op})=>{
let min=22,alpha=op*(rgb[3]??1);for(let a of [.1,.5,.9])for(let b of [.1,.5,.9]){
let bg=Array.from(ctx.getImageData(Math.floor(x+w*a),Math.floor(y+h*b),1,1).data),fg=rgb.map((v,i)=>v*alpha+(1-alpha)*bg[i]);let l1=lum(fg)+.05,l2=lum(bg)+.05;min=Math.min(min,Math.max(l1/l2,l2/l1))}
return [sel,+min.toFixed(3)]})},{data:'data:image/png;base64,'+shot.toString('base64'),ranges});
for(const [sel,ratio] of row)records.push({dev,theme,solid,sel,ratio});
}}
records.sort((a,b)=>a.ratio-b.ratio);if(process.env.LUME_GLASS_SHOTS)fs.writeFileSync(path.join(process.env.LUME_GLASS_SHOTS,'contrast.json'),JSON.stringify(records,null,1));console.log(records.length,records.slice(0,3));if(records[0].ratio<4.5)process.exitCode=1;await b.close()
})().catch(e=>{console.error(e);process.exit(1)})
