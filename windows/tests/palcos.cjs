const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const origin = process.env.LOCAL_URL;
const names = ['CD Prisma','CD Carpas','Espiral','Água-viva','Betta','Íris','Álbum','Capa','Vinil','Cassete'];
const ids = [15,16,17,18,19,20,13,0,1,3];

async function check(software) {
  const browser = await chromium.launch({channel:'chrome', args:software?['--disable-webgl']:['--enable-unsafe-swiftshader']});
  try {
    const page = await browser.newPage({locale:'pt-BR',viewport:{width:1280,height:720}});
    const errors = [];
    page.on('pageerror',e=>errors.push(e.message));
    page.on('response',r=>{if (r.status()>=400&&r.url().includes('palcos/'))errors.push(r.url())});
    await page.goto(origin+'/studio.html');
    await page.evaluate(()=>window.lume({id:'qa',time:22,artist:'Lume',title:'Test',lang:'pt-BR',tv:true,
      prefs:JSON.stringify({mode:14,theme:'Adaptativo',auto:false}),duration:210,playing:true}));
    assert.equal(await page.evaluate(()=>pref.mode),17);
    assert.deepEqual(await page.evaluate(()=>Array.from({length:15},(_,i)=>resolveStage(i,1))),[0,1,15,3,15,0,0,17,17,18,17,17,15,13,17]);
    const chips=page.locator('[data-stage]');
    for(const [index,id] of ids.entries()){
      await page.evaluate(()=>scenes());
      assert.deepEqual(await chips.allTextContents(),names);
      await chips.nth(index).click();
      await page.waitForFunction(n=>pref.mode===n&&!artPending&&(artFiles[n]?texImage?.naturalWidth>0:true),id,{timeout:7000});
      if(id>14){
        assert.equal(await page.evaluate(()=>canvas.width===canvas.height),true);
        if(software)assert.equal(await page.evaluate(()=>glCanvas.hidden),true);
        const a=await page.locator('#frame').screenshot({animations:'disabled'});
        await page.evaluate(()=>lume({playing:true,level:.7,bands:Array.from({length:24},(_,j)=>j%3===0?1:.56)}));
        await page.waitForTimeout(270);
        const b=await page.locator('#frame').screenshot({animations:'disabled'});
        assert(!a.equals(b),'Stationary scene '+id);
      }
    }
    await page.evaluate(()=>{
      for(let k of [20,19,15,17,16,15,18])set('mode',k);
      $('next').focus();cinema(true);lumeKey('ArrowDown');
      if(document.activeElement.id!=='next')throw Error('TV did not return focus');
    });
    await page.waitForFunction(()=>texImage?.naturalWidth===600&&artMode===18);
    // Flush the two pending cinema layout callbacks before measuring animation.
    await page.evaluate(()=>new Promise(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done()))));
    await page.evaluate(()=>{lume({reduced:true,opaque:true});window.frameCount=0;const orig=draw;draw=()=>{window.frameCount++;orig()}});
    await page.waitForTimeout(340);
    assert.equal(await page.evaluate(()=>window.frameCount),0);
    for(const {code} of JSON.parse(fs.readFileSync(path.join(__dirname,'../../i18n/languages.json')))){
      const values=await page.evaluate(l=>{lume({lang:l});scenes();const a=[...document.querySelectorAll('[data-stage]')].map(v=>v.textContent);hide();return a},code);
      assert.equal(new Set(values).size,10,code);assert(values.every(Boolean));
    }
    console.log(software?'Canvas':'Auto',await page.evaluate(()=>({gpu:!!engine&&!unsupported,active:artMode})), '10 choices, 6 moving, 24 languages, restore, reduced motion and rapid swaps OK');
    assert.deepEqual(errors,[]);
  } finally {await browser.close()}
}
(async()=>{await check(false);await check(true)})().catch(e=>{console.error(e);process.exitCode=1});
