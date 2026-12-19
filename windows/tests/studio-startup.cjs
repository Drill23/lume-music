// Run with LOCAL_URL pointing to the local Windows web/ directory.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const host = process.env.LOCAL_URL;
(async () => {
  const browser = await chromium.launch({ channel: 'chrome', headless: true });
  try {
    const p = await browser.newPage({ viewport: { width: 1280, height: 720 } });
    p.setDefaultTimeout(6000);
    const errors = [];
    p.on('pageerror', error => errors.push(error.message));
    await p.addInitScript(() => {
      if (location.pathname === '/studio.html') delete Element.prototype.replaceChildren;
    });
    await p.route('**/*', route => {
      const u = new URL(route.request().url());
      if (u.origin !== host) return route.abort();
      if (u.pathname.startsWith('/api/')) return route.fulfill({json: u.pathname === '/api/state'
        ? { paired:true, linkVersion:2, access:{hasAccess:true}, stage:{mode:1,at:123} } : []});
      return route.continue();
    });
    for (const platform of ['tv','win','phone']) {
      await p.goto(host + '/studio.html');
      const result = await p.evaluate(platform => {
        const empty = lume({time:0});
        const wall = document.getElementById('wall');
        wall.style.display = 'none';
        const hidden = lume({ [platform]:true, id:'a', title:'Teste', artist:'Lume', lang:'pt-BR',
          appearance:'light', stage:{mode:1,at:123}, prefs:'{"mode":0,"theme":"Adaptativo"}' });
        wall.style.display = '';
        const ready = lume({time:1});
        const mode = document.body.dataset.mode;
        const frame = document.getElementById('frame');
        const sized = frame.clientWidth > 4 && frame.clientHeight > 4;
        lume({id:'b',title:'Teste 2',artist:'Lume',stage:{mode:3,at:124}});
        return {empty,hidden,ready,mode,sized,next:document.body.dataset.mode};
      },platform);
      assert.deepEqual(result,{empty:false,hidden:false,ready:true,mode:'1',sized:true,next:'3'});
    }
    await p.goto(host);
    await p.waitForFunction(() => typeof S !== 'undefined' && S.acc && !document.body.classList.contains('booting'));
    await p.evaluate(() => {
      S.cur = {id:'a',title:'Teste',artist:'Lume',artworkURL:''};
      S.queue = [S.cur]; S.idx=0; S.lyrics=[];
      openStudio();
    });
    await p.waitForSelector('#lumeStudio:visible');
    assert.equal(await p.frameLocator('#lumeStudio').locator('body').getAttribute('data-mode'), '1');
    await p.route('**/studio.html*', r => r.fulfill({contentType:'text/html',body:'<script>window.lume=()=>{throw Error("renderer failed")}</script>'}));
    await p.evaluate(() => openStudio());
    await p.locator('#stage').waitFor({state:'visible'});
    assert.equal(await p.locator('#lumeStudio').count(),0);
    assert.deepEqual(errors,[]);
    console.log('OK · legacy DOM, zero layout, first stage, change and Windows recovery');
  } finally { await browser.close(); }
})().catch(error=>{ console.error(error);process.exitCode=1; });
