// Run from the project root. Render the launch mark, adaptive layers and TV banner.
const {chromium}=require('playwright'),fs=require('fs');
(async()=>{
 const browser=await chromium.launch({channel:'chrome',headless:true});
 try{
 const p=await browser.newPage({viewport:{width:1024,height:1024}});
 const svg=fs.readFileSync('design/icon/lume8.svg','utf8');
 await p.setContent('<style>body{margin:0}</style>'+svg);
 const save=async(path,w,h=w)=>p.screenshot({path,omitBackground:true,clip:{x:0,y:0,width:w,height:h}});
 const R='android/app/src/main/res/drawable-nodpi/';
 for(const [id,size,mode] of [['../lume61.png',1024,'all'],[R+'ic_launcher_foreground.png',432,'symbol'],[R+'ic_launcher_monochrome.png',432,'mono'],[R+'ic_launcher_background.png',432,'base'],['windows/web/sigil.png',384,'clear']]){
 await p.evaluate(({size,mode})=>{
 const $=id=>document.getElementById(id),v=document.querySelector('svg');
 v.setAttribute('width',size);v.setAttribute('height',size);
 $('backdrop').style.display=['all','base'].includes(mode)?'':'none';
 $('mark').style.display=mode==='base'?'none':'';
 $('mark').setAttribute('transform',['symbol','mono'].includes(mode)?'translate(158 143) scale(.72)':'translate(25 0)');
 },{size,mode});await save(id,size)
 }
 const mark='data:image/png;base64,'+fs.readFileSync('windows/web/sigil.png').toString('base64');
 await p.setContent('<style>body{margin:0;width:320px;height:180px;background:white;display:flex;align-items:center;justify-content:center;gap:5px;color:black;font:700 33px Arial;letter-spacing:-1.5px}</style><img width="72" src="'+mark+'">Lume Music');
 await save('android/app/src/main/res/drawable-xhdpi/tv_banner.png',320,180)
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
