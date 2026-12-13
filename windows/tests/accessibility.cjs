// Check computed styles, not just class names. Stacked glass rules once hid the remote focus.
const {chromium} = require('playwright');
const assert = require('node:assert/strict');

(async () => {
  const browser = await chromium.launch({channel:'chrome', headless:true});
  try {
    const p = await browser.newPage({locale:'pt-BR',viewport:{width:1280,height:720}});
    const errors = [];
    p.on('pageerror', e => errors.push(e.message));
    await p.route('**/*', r => {
      const u = new URL(r.request().url());
      if(u.pathname.startsWith('/api/')) return r.fulfill({json:u.pathname==='/api/state'?{paired:true,access:{hasAccess:true}}:[]});
      return u.origin===process.env.LOCAL_URL?r.continue():r.abort();
    });
    for(const theme of ['Adaptativo','Pearl']) {
      await p.goto(process.env.LOCAL_URL + '/studio.html');
      const failures = await p.evaluate(theme=>{
        const problems=[];
        const check=(ok,msg)=>{if(!ok) problems.push(msg)};
        const target=id=>document.getElementById(id);
        const solid=el=>getComputedStyle(el).backgroundColor.startsWith('rgb(');
        const light=c=>c.match(/[\d.]+/g).map(Number).slice(0,3).reduce((l,x,i)=>{
          const n=x/255;
          return l+[.2126,.7152,.0722][i]*(n<=.04045?n/12.92:((n+.055)/1.055)**2.4);
        },.05);
        lume({tv:true,id:'tv',title:'Maré',artist:'Lume',playing:false,duration:120,time:16,
          xf:3,sleep:0,queue:[[1,'Título','Artista','']],synced:true,lines:[[1,'A'],[12,'B']],
          prefs:JSON.stringify({theme,mode:1})});
        for(const id of ['back','love','scenes','tune','random','prev','play','next','repeat','lyrics','queue','more']){
          const el=target(id);
          el.focus();
          const cs=getComputedStyle(el), ink=light(cs.color), bg=light(cs.backgroundColor);
          check(document.activeElement===el && el.getBoundingClientRect().width>0,id+' unavailable');
          check(solid(el) && cs.color.startsWith('rgb(') && Math.max(ink/bg,bg/ink)>=4.5,id+' focus contrast');
          check(parseFloat(cs.outlineWidth)>=2,id+' outline');
        }
        studio();
        const chips=target('content').querySelector('.grid').querySelectorAll('.chip');
        chips[1].click();chips[3].click();
        check(!document.querySelector('lg-lens,.lg-travel'),'TV decoration while moving');
        check(chips[3].matches('[aria-pressed=true].selected') && chips[1].matches('[aria-pressed=false]'),'selection');
        hide();
        lume({opaque:true});lume({reduced:true});
        check(document.body.matches('.solid.calm'),'partial native accessibility update');
        for(const open of [queue,lyrics,more,studio,customize,scenes]){
          open();
          for(const id of ['paper','sheet']){
            const el=target(id);
            check(solid(el)&&getComputedStyle(el).backdropFilter==='none',open.name+' '+id+' glass');
          }
          hide();
        }
        return problems;
      },theme);
      assert.deepEqual(failures,[],theme+' '+failures.join(', '));
    }
    await p.goto(process.env.LOCAL_URL+'/studio.html');
    await p.evaluate(()=>{
      lume({win:true,title:'Abril',id:'1',artist:'Lume',xf:0,sleep:0,playing:false,lowPower:true});
      studio();document.querySelector('.grid .chip:nth-child(2)').click();
    });
    assert.equal(await p.locator('lg-lens').count(),0);
    await p.goto(process.env.LOCAL_URL);
    await p.waitForFunction(()=>typeof S!=='undefined' && S.acc && !document.body.classList.contains('booting'));
    for (const theme of ['light','dark']) for(const lite of [true,false]){
      const result=await p.evaluate(({theme,lite})=>{
        const root=document.documentElement;
        root.dataset.theme=theme;root.classList.toggle('solid',!lite);document.body.classList.toggle('lite',lite);
        const style=getComputedStyle(document.querySelector('.shell .player'));
        return [style.backgroundColor.startsWith('rgb('),style.backdropFilter];
      },{theme,lite});
      assert.deepEqual(result,[true,'none'],theme+' lite='+lite);
    }
    assert.deepEqual(errors,[]);
    console.log('Light/dark · TV focus on 12 controls, 6 solid panels, low power, Windows Lite and opaque OK');
  }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
