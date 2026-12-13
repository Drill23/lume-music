const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const path=require('node:path');
const url=process.env.LOCAL_URL;
const capture=process.env.LUME_LYRIC_SHOTS;
(async()=>{
  const b=await chromium.launch({channel:'chrome',headless:true});
  try {
    const p=await b.newPage({locale:'pt-BR'});
    const errors=[];
    p.on('pageerror',e=>errors.push(e.message));
    await p.route('**/*',r=>{
      const u=new URL(r.request().url());
      if(u.pathname.startsWith('/api/'))return r.fulfill({json:u.pathname==='/api/state'?{paired:true,access:{hasAccess:true}}:[]});
      if(u.origin===url)return r.continue();
      return r.abort()
    });
    for(const [dev,width,height,theme] of [['phone',390,844,'Adaptativo'],['phone',320,568,'Pearl'],['tv',1280,720,'Adaptativo'],['win',1366,768,'Pearl']]){
      await p.setViewportSize({width,height});
      await p.goto(url+'/studio.html');
      await p.evaluate(({dev,theme})=>{
        const lines=['No cais, a noite é azul','A maré encosta devagar','Os barcos acendem suas luzes','E a cidade começa a cantar','Um farol atravessa a neblina','O vento desenha caminhos no mar','A manhã espera na esquina','E a cidade começa a cantar','A maré encosta devagar','No cais, a noite é azul'].map((text,i)=>[i*4+2,text,i===3?'And the city starts to sing':'']);
        lume({[dev]:true,id:'letra1',artist:'Lume',title:'Maré Alta',time:15,duration:50,playing:true,synced:true,lines,prefs:JSON.stringify({mode:0,theme}),lang:'pt-BR'});
        lyrics();
      },{dev,theme});
      const row=p.locator('.ly.active[aria-current=true]');
      await p.waitForTimeout(590);
      assert.equal(await row.count(),1);
      assert.equal(await row.evaluate(e=>Array.from(e.parentNode.children).indexOf(e)),3);
      const a=await row.evaluate(e=>{
        const style=getComputedStyle(e),prev=getComputedStyle(e.previousElementSibling),rc=e.getBoundingClientRect(),box=e.parentElement.getBoundingClientRect();
        return [style.color!==prev.color,style.backgroundColor!==prev.backgroundColor,parseFloat(getComputedStyle(e,'::before').width)>0,e.scrollWidth<=e.clientWidth+1,rc.bottom<=box.bottom+1&&rc.top>=box.top-1,!!e.querySelector('span')];
      });
      assert(a.every(Boolean),dev+width+' '+a);
      const panel=await p.locator('#paper').boundingBox();
      assert(panel.x>=0 && panel.x+panel.width<=width+1 && panel.y>=0 && panel.y+panel.height<=height+1);
      if(capture)await p.screenshot({path:path.join(capture,'letra-'+dev+width+'.png')});
      for(const [time,n] of [[18.2,4],[34.3,8],[6.4,1],[0,-1],[38,9]]){
        await p.evaluate(time=>lume({playing:false,time}),time);
        assert.equal(await p.evaluate(()=>[...document.querySelectorAll('.ly')].findIndex(e=>e.classList.contains('active'))),n);
        assert.equal(await row.count(),n<0?0:1);
      }
      await p.evaluate(()=>{hide();lyrics();lume({id:'letra2',time:0,title:'Outra faixa'});});
      assert.equal(await row.count(),0);assert.equal(await p.locator('.ly').count(),0);
      await p.evaluate(()=>lume({time:12,synced:false,lines:[[-1,'A'],[-1,'B']]}));
      assert.equal(await p.locator('.ly').count(),2);assert.equal(await p.locator('.ly.active').count(),0);
      await p.evaluate(()=>lume({reduced:true,opaque:true,synced:true,lines:[[0,'Primeiro'],[8,'Segundo']]}));
      assert.equal(await row.textContent(),'Segundo');
      console.log(dev,width,theme,'ok');
    }
    await p.goto(url,{waitUntil:'domcontentloaded'});
    await p.waitForFunction(()=>typeof S!=='undefined'&&S.acc&&!document.body.classList.contains('booting'));
    await p.evaluate(()=>{
      S.cur={title:'Demo',id:'test'};S.lyricsFor=S.cur.id;S.lyricsSynced=true;S.playing=false;
      S.lyrics=[{t:0,text:'Início'},{t:4,text:'Verso'},{t:10,text:'Fim'}];openSide('lyrics');
    });
    assert.equal(await p.locator('#spBody .lyr-line[aria-current=true]').textContent({timeout:1500}),'Início');
    assert.equal(await p.evaluate(()=>{syncLyrics(5);return document.querySelector('#spBody .lyr-line.on').textContent}),'Verso');
    assert.equal(await p.evaluate(()=>{renderSidePanel();return document.querySelector('#spBody .lyr-line.on').textContent}),'Início');
    assert.deepEqual(errors,[]);console.log('Windows side panel, pause, reopen OK');
  }finally{await b.close()}
})().catch(e=>{console.error(e);process.exit(1)});
