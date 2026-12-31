const {chromium}=require('playwright'), assert=require('node:assert/strict');
(async()=>{
  const browser=await chromium.launch({channel:'chrome',headless:true,args:['--mute-audio']});
  try {
    const page=await browser.newPage({locale:'pt-BR',viewport:{width:1280,height:780}});
    page.setDefaultTimeout(10000);
    const errors=[],calls=[];
    page.on('pageerror',e=>errors.push(e.message));
    const songs=Array.from({length:8},(_,i)=>({id:'a'+i,title:'Faixa '+i,artist:'Dupla',album:'Disco'}));
    const live=process.env.LUME_CATALOG_METADATA==='1';
    await page.route('**/*',async route=>{
      const u=new URL(route.request().url());
      if(u.hostname!=='127.0.0.1')return live && u.hostname.endsWith('.dzcdn.net') ? route.continue() : route.abort();
      if(!u.pathname.startsWith('/api/'))return route.continue();
      const kind=u.searchParams.get('scope'), q=u.searchParams.get('q');
      if(u.pathname==='/api/events')return route.fulfill({status:204});
      if(live && kind==='albums' && q!=='vazio' && q!=='devagar')return route.continue();
      if(kind || u.pathname==='/api/search') calls.push([kind||'songs',q]);
      const fixtures={albums:Array.from({length:10},(_,i)=>({id:String(1219040+i),title:'Acústico - Ao Vivo',artist:'Bruno & Marrone'})),
        artists:[{id:'1',title:'Bruno & Marrone'}],playlists:[{id:'33',title:'Lista',artist:'DJ',count:8}],
        lyrics:[{track:songs[0],snippet:'trecho de teste'}]};
      if(q==='devagar')await new Promise(resolve=>setTimeout(resolve,900));
      const data={'/api/state':{paired:true,linkVersion:2,access:{hasAccess:true}},'/api/charts':{tracks:songs},
        '/api/search':songs,'/api/catalog':q==='vazio'?[]:fixtures[kind],'/api/catalog/tracks':kind==='playlists'?Array.from({length:305},(_,i)=>({id:'p'+i,title:'Faixa '+i,artist:'Teste'})):songs};
      await route.fulfill({json:data[u.pathname]||[]});
    });
    await page.goto(process.env.LOCAL_URL,{waitUntil:'domcontentloaded'});
    await page.waitForFunction(()=>typeof S!=='undefined'&&S.acc&&!document.body.classList.contains('booting'));
    const input=page.locator('#searchInput'), chip=k=>page.locator('[data-scope="'+k+'"]');
    const focused=selector=>page.evaluate(sel=>document.activeElement.matches(sel),selector);
    const press=key=>page.keyboard.press(key);
    const checkPlayerKeys=async selector=>{
      const initial=await page.evaluate(()=>S.vol);
      await press('Control+ArrowRight');
      await press('Control+ArrowLeft');
      assert.deepEqual(await page.evaluate(()=>window.trackKeys.splice(0)),['next','prev'],selector);
      assert(await focused(selector),'os atalhos do player devem preservar o foco');
      assert.equal(await page.evaluate(()=>S.vol),initial);
    };
    if(!live){
      // Instrumentar apenas as saídas para o player, sem iniciar áudio.
      await page.evaluate(()=>{
        window.actions=[];
        window.trackKeys=[];
        next=()=>window.trackKeys.push('next');
        prev=()=>window.trackKeys.push('prev');
        togglePlay=()=>actions.push('toggle');
        playList=(tracks,i)=>actions.push(['queue',tracks[i].id,tracks.length]);
        playOne=track=>actions.push(['single',track.id]);
        S.vol=.47;
        document.body.classList.add('gated');
      });
      await press('Control+k');
      assert.equal(await focused('#searchInput'),false,'Ctrl+K bloqueado antes da liberação');
      await page.evaluate(()=>document.body.classList.remove('gated'));
    }
    await input.click();
    assert.deepEqual(await page.locator('#searchFilters button').allTextContents(),['Tudo','Músicas','Artistas','Álbuns','Playlists','Letras']);
    await input.fill('Bruno e Marrone');
    await input.press('ArrowDown');
    for(let i=0;i<3;i++) await page.keyboard.press('ArrowRight');
    await page.keyboard.press('Enter');
    await page.locator('[data-results="albums"] .card').first().waitFor();
    assert.equal(await chip('albums').getAttribute('aria-pressed'),'true');
    assert.equal(await page.locator('#view .trow').count(),0);
    assert.match(await page.locator('#view .card-sub').first().innerText(),/Bruno & Marrone/);
    if(live) {
      await page.waitForTimeout(2000);
      await page.screenshot({path:process.env.LUME_CATALOG_SHOT});
    }
    await page.keyboard.press('ArrowDown');
    assert(await page.locator('#view .card').first().evaluate(card=>card===document.activeElement));
    if(!live){
      await checkPlayerKeys('[data-results="albums"] .card[data-i="0"]');
      await press('ArrowRight');
      assert(await focused('.card[data-i="1"]'));
      await press('ArrowLeft');
      assert(await focused('.card[data-i="0"]'));
      await press('ArrowDown');
      assert(!(await focused('.card[data-i="0"]')));
      await press('ArrowUp');
      await press('ArrowUp');
      assert(await focused('#searchFilters .on'));
      await press('ArrowDown');
      await press('Space');
    } else await press('Enter');
    await page.locator('#catalogList .trow').first().waitFor();
    assert((await page.locator('#catalogList .trow').count())>1);
    if(!live){
      const initial=calls.length;
      await press('Control+k');
      assert(await focused('#searchInput'));
      assert.equal(await page.evaluate(()=>route().v),'catalog');
      const rows=page.locator('#catalogList .trow');
      assert.equal(await rows.first().getAttribute('tabindex'),'0');
      await rows.first().focus();
      await checkPlayerKeys('#catalogList .trow[data-i="0"]');
      await input.click();
      await page.waitForTimeout(450);
      assert.equal(await page.evaluate(()=>route().v),'catalog');
      assert.equal(calls.length,initial,'foco não deve iniciar nova busca');
      await rows.first().press('Space');
      await press('ArrowDown');
      assert(await focused('#catalogList .trow[data-i="1"]'));
      await press('Enter');
      await press('ArrowUp');
      await press('ArrowRight');
      assert(await focused('.act-fav'));
      await press('Space');
      assert(await page.evaluate(()=>isFav(rowTrack(document.activeElement))));
      await press('ArrowRight');
      assert(await focused('.act-more'));
      await press('Space');
      await page.locator('#ctx:not(.hidden)').waitFor();
      await press('Escape');
      assert.deepEqual(await page.evaluate(()=>actions),[['queue','a0',8],['queue','a1',8]]);
      assert.equal(await page.evaluate(()=>S.vol),.47);
    }
    await page.locator('#btnBack').click();
    await page.locator('[data-results="albums"] .card').first().waitFor();
    assert.equal(await input.inputValue(),'Bruno e Marrone');
    assert.equal(await chip('albums').getAttribute('aria-pressed'),'true');
    if(live){assert.deepEqual(errors,[]);console.log('Catálogo real, disco e retorno OK');return;}
    await input.fill('');
    await chip('albums').click();
    await page.locator('[data-rq="Bruno e Marrone"]').click();
    await page.locator('[data-results="albums"] .card').first().waitFor();
    assert.equal(await chip('albums').getAttribute('aria-pressed'),'true');
    assert.equal(await page.locator('[data-results]').count(),1);
    await input.fill('vazio'); await input.press('Enter');
    await page.locator('#searchStatus .empty').waitFor();
    await input.fill('devagar'); await input.press('Enter');
    await chip('playlists').click();
    await page.locator('[data-results="playlists"] button').first().waitFor();
    assert.equal(await page.locator('[data-results="albums"]').count(),0);
    await page.locator('[data-results="playlists"] button').first().press('Space');
    await page.locator('#catalogList .trow').first().waitFor();
    assert.equal(await page.locator('#catalogList .trow').count(),300);
    await page.locator('#catalogMore').press('Space');
    assert.equal(await page.locator('#catalogList .trow[tabindex="0"]').count(),305);
    await page.locator('#catalogList .trow').last().focus();
    await checkPlayerKeys('#catalogList .trow[data-i="304"]');
    await page.locator('#catalogList .trow').last().press('Space');
    assert.deepEqual(await page.evaluate(()=>actions.at(-1)),['queue','p304',305]);
    await page.locator('#btnBack').click();
    await input.fill('Janis Joplin');
    await chip('artists').click();
    await page.locator('#sArtists button').first().waitFor();
    assert(calls.some(([scope,q])=>scope==='artists' && q==='Janis Joplin'));
    await page.locator('#sArtists button').first().press('ArrowUp');
    assert(await focused('#searchFilters .on'));
    await chip('lyrics').click();
    await page.locator('.tr-reason').first().waitFor();
    assert.equal(await page.locator('.tr-reason').first().innerText(),'trecho de teste');
    await chip('songs').click();
    await page.locator('[data-results="songs"] .trow').first().waitFor();
    assert(await page.evaluate(()=>LISTS[document.querySelector('#view [data-list]').dataset.list].o.single));
    await chip('all').click();
    await page.locator('#topRes').waitFor();
    await page.waitForFunction(()=>document.querySelectorAll('section[data-results]:not(.hidden)').length===5);
    await page.locator('#topRes').press('Space');
    assert.deepEqual(await page.evaluate(()=>actions.at(-1)),['single','a0']);
    assert.equal(await page.evaluate(()=>actions.includes('toggle')),false);
    assert.equal(await page.evaluate(()=>S.vol),.47);
    await page.evaluate(()=>{LS.set('desktopLanguage','en');LocaleUI=readDesktopLocale();});
    await chip('all').click();
    await page.locator('#sArtists .card-sub').first().waitFor();
    assert.equal(await page.locator('#sArtists .card-sub').first().innerText(),'Artist');
    assert.equal(await page.locator('[data-results="songs"] .sec-link').innerText(),'See everything');
    await page.setViewportSize({width:780,height:580});
    await chip('lyrics').focus(); await page.keyboard.press('Space');
    await page.waitForFunction(()=>document.querySelector('#searchFilters .on').dataset.scope==='lyrics');
    assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
    await input.fill('');
    assert.equal(await chip('all').getAttribute('aria-pressed'),'true');
    assert.deepEqual(errors,[]);
    console.log('6 filtros, Ctrl+setas na grade, álbum e playlist, Ctrl+K, setas, espaço, volume, coleções, ações, recentes, tradução, atraso, fila e mouse OK');
  } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1});
