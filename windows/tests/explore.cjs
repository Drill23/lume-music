const {chromium}=require('playwright'),assert=require('assert');
(async()=>{
 const b=await chromium.launch({channel:'chrome',headless:true,args:['--mute-audio']});
 try {
 const page=await b.newPage({locale:'pt-BR',viewport:{width:1304,height:807}});
 const errors=[],calls=[];
 page.on('pageerror',e=>errors.push(e.message));
 page.on('console',m=>{if(m.type()==='error' && !m.text().includes('Failed to load')) console.log(m.text().slice(0,150))});
 page.setDefaultTimeout(7000);
 await page.route('**/*',async r=>{
   const u=new URL(r.request().url());
   if(u.hostname!=='127.0.0.1')return r.abort();
   if(!u.pathname.startsWith('/api/'))return r.continue();
   if(u.pathname==='/api/events')return r.fulfill({status:204});
   calls.push(u);
   const songs=Array.from({length:95},(_,i)=>({id:'t'+i,title:'Song '+i,artist:'Artist '+i,album:'A'}));
   const payload={'/api/state':{paired:true,linkVersion:2,access:{hasAccess:true}},'/api/charts':{tracks:songs.slice(0,50)},'/api/genre':{tracks:songs},'/api/search':songs};
   return r.fulfill({json:payload[u.pathname]||[]});
 });
 await page.goto(process.env.LOCAL_URL,{waitUntil:'domcontentloaded'});
 await page.waitForFunction(()=>typeof S!=='undefined'&&S.acc&&!document.body.classList.contains('booting'));
 const langs=await page.evaluate(()=>exploreData.languages.map(x=>x.code));
 assert.equal(langs.length,24);
 async function open(v){await page.evaluate(v=>go(v,{}),v)}
 await open('explore');
 await page.locator('#exArtists button').first().waitFor();
 assert.equal(await page.locator('[data-g]').count(),20);
 await page.locator('[data-g="forro"]').click();
 await page.waitForFunction(()=>document.querySelectorAll('#gTop .trow').length===95);
 await page.evaluate(()=>{blockedArtists.add('artist 1');render(false)});
 await page.waitForFunction(()=>document.querySelectorAll('#gTop .trow').length===94);
 await page.evaluate(()=>{S.cache.genre4_br_forro_all.at=0;refreshAt=1;renewDiscovery()});
 await page.waitForFunction(()=>S.cache.genre4_br_forro_all.at>0);
 assert.equal(calls.filter(u=>u.pathname==='/api/genre').length,2);
 await open('settings');
 await page.locator('#desktopLanguage').waitFor();
 assert.equal(await page.locator('#desktopCountry option').count(),251);
 await page.locator('#desktopCountry').selectOption('jp');
 await page.waitForFunction(()=>region()==='jp');
 for (const code of langs) {
    await open('settings');
    await page.locator('#desktopLanguage').selectOption(code);
    await page.waitForFunction(code=>LocaleUI.code===code,code);
    await open('explore');
    await page.locator('[data-g="local_jp_0"]').waitFor();
    assert(await page.evaluate(code=>document.documentElement.lang===code && document.querySelector('#view h1').textContent===(exploreData.strings[code]?.Explorar||'Explorar') && region()==='jp' && !document.querySelector('[data-g="forro"]'),code));
 }
 await page.locator('[data-g="local_jp_0"]').click();
 assert(await page.evaluate(()=>blockedArtists.has("artist 1"))); // language changes preserve player and blocks
 await page.waitForFunction(()=>document.querySelectorAll('#gTop .trow').length===94);
 assert(calls.some(u=>u.pathname==='/api/search'&&u.searchParams.get('country')==='jp'));
 assert.deepStrictEqual(errors,[]);
 console.log('Explore: 24 locales, regional styles, 249 countries, 95 rows, artist block and refresh OK');
 }finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
