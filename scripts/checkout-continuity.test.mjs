import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import vm from 'node:vm';

const source = await readFile(process.env.CHECKOUT_TEST_JS || 'docs/acesso.js', 'utf8');
const id = 'LM-ABC123';
const ref = 'ab'.repeat(12);
for (const [lang, search, expected] of [
  ['pt-BR', '', undefined], ['en', '', undefined],
  ['pt-BR', '?ref='+ref+'&lang=pt-BR', ref], ['en', '?ref='+ref, ref],
  ['pt-BR', '?ref=invalid', undefined], ['pt-BR', '?ref='+ref+'&ref='+ref, undefined],
]) {
  test('Pix continuity (' + lang + ') ' + search, async () => {
    const storage = new Map();
    let creates = 0;
    let status = 'pending';
    let code = null;
    const sent = [];
    async function load(query = search) {
      const elements = new Map();
      function element(key) {
        if (!elements.has(key)) elements.set(key, {
          value: 'buyer@example.org', dataset: {}, classList: { toggle() {} },
          firstChild: { setAttribute() {} }, append(_, link) { this.link = link; },
          checkValidity: () => true, scrollIntoView() {},
          addEventListener(event, handler) { this[event] = handler; }
        });
        return elements.get(key);
      }
      async function fetchFixture(url, init) {
        const path = new URL(url).pathname;
        if (path.endsWith('/painel.json')) return Response.json({apiBase: 'https://example.org'});
        if (path.endsWith('/create')) {
          creates++;
          sent.push(JSON.parse(init.body).ref);
          return Response.json({ok:true, orderId:id, pix:{automatic:true, copiaECola:'QR-original'}});
        }
        assert.equal(path, '/api/purchase/status');
        assert.equal(new URL(url).searchParams.get('order'), id);
        if (status === 'timeout') throw Error('fixture timeout');
        if (status === 'not_found') return Response.json({ok:false,error:status},{status:404});
        return Response.json({ok:true, orderId:id, status, code});
      }
      vm.runInNewContext(source,{
        URLSearchParams, window: {location:{search:query}, langReady: Promise.resolve(), lumeTranslate: text => lang === 'en' && text === 'Pedido' ? 'Order' : text},
        document: {documentElement:{lang},createElement:()=>({}),getElementById:element,addEventListener(){}},
        localStorage:{getItem:k=>storage.get(k),setItem:(k,v)=>storage.set(k,v),removeItem:k=>storage.delete(k)},
        fetch:fetchFixture, setTimeout:()=>1, clearTimeout(){}
      });
      await new Promise(setImmediate);
      return element;
    }
    let el = await load();
    await Promise.all([el('vit-buy').click(), el('vit-buy').click()]);
    assert.equal(creates, 1);
    assert.deepEqual(sent, [expected]);
    for (status of ['pending','timeout','not_found','review','paid','expired','canceled','failed']) {
      el = await load('?ref='+'cd'.repeat(12));
      await el('vit-buy').click();
      const order = JSON.parse(storage.get('lume.web.order'));
      assert.equal(order.orderId,id);
      assert.equal(order.copia,'QR-original');
      assert.equal(creates,1);
      if (['not_found','paid','expired','canceled','failed'].includes(status)) {
        assert.equal(el('pix-msg').link.href,'https://lume-music-painel.adriano-s-almeida.chatgpt.site/obrigado?order='+id);
        assert.match(el('pix-msg').textContent,lang === 'en' ? /Check your/ : /Consulte/);
      }
    }
    status='paid'; code='ABC234';
    await el('vit-buy').click();
    assert.equal(el('vit-code').textContent,code);
    el=await load();
    assert.equal(el('vit-code').textContent,code);
    assert.equal(creates,1);
  });
}
