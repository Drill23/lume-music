import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import vm from 'node:vm';
import worker from '../docs/_worker.js';

const origin = 'https://lume-music-enq.pages.dev';
const page = await readFile('docs/index.html', 'utf8');
const script = await readFile('docs/site.js', 'utf8');
const manifest = JSON.parse(await readFile('docs/version.json', 'utf8'));
const canonical = 'Lume-Music-iPhone.ipa';
const storage = new Map();
const localStorage = { getItem: k => storage.get(k), setItem: (k, v) => storage.set(k, v) };

function load(folder, store) {
  const tag = page.match(new RegExp('<a download="([^"]+)" href="(' + folder + '/[^"]+\\.ipa)"'));
  assert.ok(tag, folder);
  const link = {
    href: new URL(tag[2], origin).href, download: tag[1],
    addEventListener(type, fn) { this[type] = fn; }
  };
  const document = {querySelectorAll: s => s === 'a[download$=".ipa"]' ? [link] : []};
  // The rest of the page waits for translations.
  vm.runInNewContext(script, {window: {langReady: new Promise(() => {})}, localStorage: store, document, URL});
  return link;
}

async function download(url, method = 'GET') {
  const req = new Request(url, {method});
  return worker.fetch(req, {ASSETS: {async fetch(request) {
    const path = new URL(request.url).pathname;
    if (path === '/version.json') return Response.json(manifest);
    assert.equal(request.method, method);
    return new Response(method === 'HEAD' ? null : path, {headers: {'Content-Type': 'application/octet-stream'}});
  }}});
}

for (const [folder, version] of [['downloads', manifest.ios.versionName], ['estavel/7.2.1', '7.2.1']]) {
  test(folder + ' keeps .ipa last for 18 downloads across a reload', async () => {
    let link = load(folder, localStorage);
    for (let i = 1; i <= 18; i++) {
      if (i === 10) link = load(folder, localStorage);
      link.click();
      const name = 'Lume-Music-iPhone-' + version + (i === 1 ? '' : '-' + i) + '.ipa';
      assert.equal(link.download, name);
      assert.equal(link.href, origin + '/' + folder + '/' + name);
      const response = await download(link.href);
      assert.equal(response.status, 200);
      assert.equal(response.headers.get('Content-Disposition'), 'attachment; filename="' + name + '"');
      assert.equal(response.headers.get('Cache-Control'), 'no-store');
      assert.equal(await response.text(), '/' + folder + '/' + canonical);
    }
  });
  test(folder + ' preserves old links and rejects wrong versions', async () => {
    const prefix = origin + '/' + folder + '/';
    const head = await download(prefix + canonical, 'HEAD');
    assert.equal(head.status, 200);
    assert.equal(head.headers.get('Content-Disposition'), 'attachment; filename="Lume-Music-iPhone-' + version + '.ipa"');
    assert.equal((await download(prefix + 'Lume-Music-iPhone-0.0.0.ipa')).status, 404);
  });
}

test('storage blocked, non-iPhone downloads and original updater URL', async () => {
  const link = load('downloads', undefined);
  link.click();
  link.click();
  assert.ok(link.download.endsWith('-2.ipa'));
  assert.equal(new URL(manifest.ios.url).pathname.split('/').pop(), canonical);
  const apk = await download(origin + '/downloads/Lume-Music-Android.apk');
  assert.equal(apk.headers.get('Content-Disposition'), 'attachment; filename="Lume-Music-Android.apk"');
});
