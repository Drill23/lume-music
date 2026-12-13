// Run with Node and Playwright. Feed the packaged Android sizing script the real CSS,
// including the embedded webfont and preview images, at phone and Fire TV sizes.
const { chromium } = require('playwright');
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../..');
const kotlin = fs.readFileSync(path.join(root,'android/app/src/main/java/com/adriano/lumemusic/ui/screens/Studio.kt'),'utf8');
const source = fs.readFileSync(path.join(root,'windows/web/studio.html'),'utf8');
const script = kotlin.match(/val page = template\?\.replace\("<\/body>", """\s*<script>([\s\S]*?)<\/script>/);
assert(script, 'missing Android sizing script');
(async () => {
  const b = await chromium.launch({channel:'chrome',headless:true});
  try {
    const errors=[];
    for(const tv of [false,true]){
      const p=await b.newPage();
      p.on('pageerror',e=>errors.push(e.message));
      await p.setContent(source.replace('</body>',()=>'<script>'+script[1]+'</script></body>'));
      await p.evaluate(tv=>{
        lume({tv,id:'stages',title:'Palco',artist:'Lume',duration:118,playing:false,
          lang:'pt-BR',prefs:JSON.stringify({mode:1,theme:'Adaptativo'})});
        scenes();
      },tv);
      for(const [width,height] of tv?[[1280,720],[1920,1080]]:[[390,844],[844,390],[320,568]]){
        await p.setViewportSize({width,height});
        await p.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))));
        const result=await p.evaluate(async()=>{
          const css=[...document.querySelectorAll('head style')].map(x=>x.textContent);
          const assets=s=>s.match(/data:[\w/.-]+;base64,[a-zA-Z0-9+/=]+/g)||[];
          const expected=assets(css[0]),actual=assets(css.at(-1));
          const mismatches=expected.map((asset,i)=>asset===actual[i]?null:i).filter(i=>i!==null);
          const tiles=[...document.querySelectorAll('.stageGrid .sample')];
          const previews=tiles.map(t=>getComputedStyle(t).backgroundImage).filter(x=>x.startsWith('url('));
          const decoded=await Promise.all(previews.map(async image=>{
            const img=new Image();img.src=image.slice(5,-2);
            try{await img.decode();return img.naturalWidth>0}catch{return false}
          }));
          const font=await document.fonts.load('16px "Lume Inter"').catch(()=>[]);
          return {assets:expected.length,mismatches,tiles:tiles.length,images:decoded.filter(Boolean).length,
            font:font.some(f=>f.status==='loaded'),resized:css.at(-1)!==css[0]};
        });
        assert.deepEqual(result,{assets:9,mismatches:[],tiles:10,images:8,font:true,resized:true});
        console.log(width,height,'All 9 resources unchanged, 10 choices, 8 embedded previews and Inter decoded');
      }
      await p.close();
    }
    assert.deepEqual(errors,[]);
  } finally { await b.close() }
})().catch(e=>{console.error(e);process.exitCode=1});
