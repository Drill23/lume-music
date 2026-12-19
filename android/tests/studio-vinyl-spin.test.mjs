import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(__dirname, '../..');
const studioHtml = fs.readFileSync(path.join(root, 'windows/web/studio.html'), 'utf8');
const studioScript = studioHtml.match(/<script>([\s\S]*?)<\/script>/)?.[1];
assert(studioScript, 'Missing <script> block in windows/web/studio.html');

function createHarness({ prefersReducedMotion = false } = {}) {
  let nowMs = 1000;
  let nextRafId = 1;
  let nextTimerId = 1;
  const rafQueue = new Map();
  const timers = new Map();
  const rotations = [];
  const docListeners = new Map();

  function makeClassList(initial = []) {
    const set = new Set(initial);
    return {
      add: (...c) => c.forEach((x) => set.add(x)),
      remove: (...c) => c.forEach((x) => set.delete(x)),
      contains: (c) => set.has(c),
      toggle: (c, force) => {
        const on = force === undefined ? !set.has(c) : !!force;
        if (on) set.add(c); else set.delete(c);
        return on;
      },
    };
  }

  function makeStyle() {
    const props = {};
    return {
      cssText: '',
      setProperty: (k, v) => { props[k] = String(v); },
      removeProperty: (k) => { delete props[k]; },
      getPropertyValue: (k) => props[k] || '',
    };
  }

  function makeCtx(isMainCanvas) {
    const gradStub = () => ({ addColorStop() {} });
    return {
      fillStyle: '',
      strokeStyle: '',
      lineWidth: 1,
      lineCap: 'butt',
      globalAlpha: 1,
      globalCompositeOperation: 'source-over',
      shadowColor: 'transparent',
      shadowBlur: 0,
      shadowOffsetX: 0,
      shadowOffsetY: 0,
      font: '',
      textAlign: 'center',
      imageSmoothingEnabled: true,
      imageSmoothingQuality: 'high',
      save() {},
      restore() {},
      translate() {},
      scale() {},
      rotate(angle) {
        if (isMainCanvas) rotations.push(angle);
      },
      setTransform() {},
      clearRect() {},
      fillRect() {},
      drawImage() {},
      beginPath() {},
      closePath() {},
      moveTo() {},
      lineTo() {},
      arc() {},
      arcTo() {},
      ellipse() {},
      bezierCurveTo() {},
      quadraticCurveTo() {},
      clip() {},
      fill() {},
      stroke() {},
      fillText() {},
      measureText: (t) => ({ width: String(t).length * 8 }),
      createLinearGradient: gradStub,
      createRadialGradient: gradStub,
      createConicGradient: gradStub,
      createImageData: (w, h) => ({ data: new Uint8ClampedArray(w * h * 4) }),
      putImageData() {},
      getImageData: (x, y, w, h) => ({ data: new Uint8ClampedArray(w * h * 4) }),
    };
  }

  const elements = new Map();
  function makeEl(tag, id = '') {
    const attrs = new Map();
    const el = {
      tagName: tag.toUpperCase(),
      id,
      className: '',
      classList: makeClassList(),
      style: makeStyle(),
      dataset: {},
      children: [],
      parentNode: null,
      hidden: false,
      disabled: false,
      value: 0,
      textContent: '',
      innerHTML: '',
      clientWidth: id === 'shell' ? 1280 : id === 'wall' ? 620 : 100,
      clientHeight: id === 'shell' ? 720 : id === 'wall' ? 540 : 44,
      offsetWidth: 100,
      offsetHeight: 44,
      width: 600,
      height: 520,
      naturalWidth: 0,
      naturalHeight: 0,
      isConnected: true,
      lastChild: { textContent: '' },
      firstChild: { remove() {} },
      setAttribute: (k, v) => attrs.set(k, String(v)),
      getAttribute: (k) => attrs.get(k) ?? null,
      removeAttribute: (k) => attrs.delete(k),
      appendChild(child) { child.parentNode = el; el.children.push(child); el.lastChild = child; return child; },
      append(...nodes) { nodes.forEach((n) => el.appendChild(n)); },
      prepend(child) { child.parentNode = el; el.children.unshift(child); return child; },
      insertBefore(child) { return el.appendChild(child); },
      before() {},
      after() {},
      replaceChildren() { el.children = []; },
      remove() {},
      focus() {},
      click() {},
      matches: () => false,
      closest: () => null,
      querySelector: () => null,
      querySelectorAll: () => [],
      getBoundingClientRect: () => ({ left: 0, top: 0, width: 100, height: 44, right: 100, bottom: 44 }),
      addEventListener() {},
      getContext(kind) {
        if (kind === '2d') return makeCtx(id === 'scene');
        return null;
      },
      toDataURL: () => 'data:image/png;base64,',
    };
    if (id) elements.set(id, el);
    return el;
  }

  const header = makeEl('header');
  const brand = makeEl('div');
  brand.className = 'brand';
  brand.lastChild = { textContent: 'Lume Music' };
  header.appendChild(brand);

  const ids = [
    'shell', 'bloom', 'halo', 'mist', 'grain', 'main', 'wall', 'frame', 'light', 'scene', 'sleeve', 'photo',
    'meta', 'context', 'nameRow', 'names', 'title', 'artist', 'love', 'verse', 'timeline', 'scrub', 'rail',
    'pre', 'done', 'position', 'timeRow', 'played', 'quality', 'total', 'buttons', 'random', 'prev', 'play',
    'next', 'repeat', 'dock', 'scenes', 'lyrics', 'queue', 'more', 'tune', 'back', 'clock', 'sheet', 'paper',
    'heading', 'close', 'content',
  ];
  for (const id of ids) makeEl(id === 'scene' || id === 'light' ? 'canvas' : id === 'photo' ? 'img' : 'div', id);

  const body = makeEl('body');
  const document = {
    body,
    documentElement: { lang: 'pt-BR', style: makeStyle() },
    hidden: false,
    activeElement: body,
    getElementById: (id) => elements.get(id) || makeEl('div', id),
    createElement: (tag) => makeEl(tag),
    createElementNS: (_ns, tag) => makeEl(tag),
    querySelector: (sel) => (sel === '.brand' ? brand : null),
    querySelectorAll: () => [],
    addEventListener(type, fn) {
      if (!docListeners.has(type)) docListeners.set(type, []);
      docListeners.get(type).push(fn);
    },
  };

  class FakeImage {
    constructor() { this.naturalWidth = 0; this.naturalHeight = 0; }
  }

  const windowObj = {
    document,
    performance: { now: () => nowMs },
    devicePixelRatio: 1,
    innerWidth: 1280,
    innerHeight: 720,
    navigator: { deviceMemory: 1 },
    location: { origin: 'https://studio.lume.invalid' },
    matchMedia: (q) => ({
      matches: q.includes('prefers-reduced-motion') ? prefersReducedMotion : false,
      addListener() {},
    }),
    Image: FakeImage,
    addEventListener() {},
    requestAnimationFrame(cb) {
      const id = nextRafId++;
      rafQueue.set(id, cb);
      return id;
    },
    cancelAnimationFrame(id) {
      rafQueue.delete(id);
    },
    setTimeout(cb, delay = 0) {
      const id = nextTimerId++;
      timers.set(id, { cb, at: nowMs + Math.max(0, delay), repeat: null });
      return id;
    },
    clearTimeout(id) {
      timers.delete(id);
    },
    setInterval(cb, delay = 1000) {
      const id = nextTimerId++;
      timers.set(id, { cb, at: nowMs + delay, repeat: delay });
      return id;
    },
    clearInterval(id) {
      timers.delete(id);
    },
    LumeNative: { send() {} },
  };
  windowObj.window = windowObj;
  windowObj.parent = windowObj;

  const ctx = vm.createContext(windowObj);
  vm.runInContext(studioScript, ctx);

  function flushRaf(stepMs = 42, overrideTs = null) {
    nowMs += stepMs;
    const pending = [...rafQueue.entries()];
    rafQueue.clear();
    const ts = overrideTs ?? nowMs;
    for (const [, cb] of pending) cb(ts);
  }

  function advanceTimersOnly(stepMs) {
    const target = nowMs + stepMs;
    while (true) {
      let nextEntry = null;
      for (const [id, t] of timers.entries()) {
        if (t.at <= target && (!nextEntry || t.at < nextEntry[1].at)) nextEntry = [id, t];
      }
      if (!nextEntry) break;
      const [id, t] = nextEntry;
      nowMs = t.at;
      if (t.repeat != null) t.at = nowMs + t.repeat;
      else timers.delete(id);
      t.cb();
    }
    nowMs = target;
  }

  return {
    window: windowObj,
    document,
    rotations,
    rafQueue,
    timers,
    flushRaf,
    advanceTimersOnly,
    evalExpr: (expr) => vm.runInContext(expr, ctx),
  };
}

test('TV Vinil spins on live radio even when system animations are disabled (reduced=true & prefers-reduced-motion)', () => {
  const h = createHarness({ prefersReducedMotion: true });
  h.window.lume({
    tv: true,
    id: 'radio-1',
    title: 'Rádio Ao Vivo',
    artist: 'Estação FM',
    live: true,
    duration: 0,
    time: 0,
    playing: true,
    loading: false,
    reduced: true,
    lowPower: true,
    quality: 'Ao vivo · AAC+ · 64k',
    prefs: JSON.stringify({ mode: 1, finish: 3, theme: 'Adaptativo', rpm: 33 }),
  });

  assert.equal(h.document.body.classList.contains('calm'), true, 'UI reduced-motion calm class must stay active');
  assert.equal(h.document.body.classList.contains('tv'), true);
  assert.equal(h.evalExpr('pref.mode'), 1);

  for (let i = 0; i < 12; i++) h.flushRaf(45);

  const rot = h.evalExpr('rotation');
  const spin = h.evalExpr('spinning');
  assert(rot > 0.5, `Expected vinyl rotation to advance on TV with reduced=true, got ${rot}`);
  assert(spin > 0.5, `Expected vinyl spin velocity to ramp up, got ${spin}`);
  const nonZeroCanvasRotations = h.rotations.filter((r) => r > 0.05);
  assert(nonZeroCanvasRotations.length >= 5, 'Canvas turntable rotate(rotation) must advance across frames');
});

test('TV Cassete reels spin even when reduced=true', () => {
  const h = createHarness({ prefersReducedMotion: true });
  h.window.lume({
    tv: true,
    id: 'track-k7',
    title: 'Faixa K7',
    artist: 'Artista',
    duration: 210,
    time: 12,
    playing: true,
    reduced: true,
    prefs: JSON.stringify({ mode: 3, theme: 'Adaptativo' }),
  });

  for (let i = 0; i < 10; i++) h.flushRaf(45);
  assert(h.evalExpr('rotation') > 0.4, 'Cassette rotation must advance under reduced motion');
});

test('Visual shader stage (Água-viva mode 18) still pauses when reduced=true (preserves palcos.cjs accessibility contract)', () => {
  const h = createHarness({ prefersReducedMotion: false });
  h.window.lume({
    tv: true,
    id: 'vis-1',
    title: 'Visual',
    artist: 'Lume',
    duration: 200,
    time: 10,
    playing: true,
    reduced: true,
    prefs: JSON.stringify({ mode: 18, theme: 'Adaptativo' }),
  });

  const before = h.evalExpr('sceneTime');
  for (let i = 0; i < 8; i++) h.flushRaf(45);
  assert.equal(h.evalExpr('sceneTime'), before, 'Visual shader stage must remain still when reduced=true');
  assert.equal(h.rafQueue.size, 0, 'No rAF loop should stay scheduled on visual stage under reduced=true');
});

test('Stalled TV WebView requestAnimationFrame recovers via fallback watchdog and resumes VSync when rAF returns', () => {
  const h = createHarness({ prefersReducedMotion: true });
  h.window.lume({
    tv: true,
    id: 'radio-stall',
    title: 'Rádio Stall',
    artist: 'TV Box',
    live: true,
    duration: 0,
    playing: true,
    reduced: true,
    prefs: JSON.stringify({ mode: 1, theme: 'Adaptativo' }),
  });

  // Never flush rAF — simulate a TV WebView that dropped or throttled rAF.
  h.advanceTimersOnly(800);
  const rotAfterFallback = h.evalExpr('rotation');
  assert(rotAfterFallback > 0.3, `Expected fallback timer to keep vinyl spinning when rAF stalls, got ${rotAfterFallback}`);
  assert.equal(h.evalExpr('rafStalled'), true);

  // Now simulate rAF coming back alive: it should seamlessly clear rafStalled and keep spinning.
  h.flushRaf(45);
  assert.equal(h.evalExpr('rafStalled'), false);
  assert(h.evalExpr('rotation') > rotAfterFallback, 'Vinyl must keep advancing after rAF resumes');
});

test('Backwards rAF timestamp never freezes or reverses vinyl rotation', () => {
  const h = createHarness({ prefersReducedMotion: false });
  h.window.lume({
    tv: true,
    id: 'clock-step',
    title: 'Clock Test',
    artist: 'Lume',
    duration: 180,
    playing: true,
    prefs: JSON.stringify({ mode: 1, theme: 'Adaptativo' }),
  });

  h.flushRaf(50, 5000);
  h.flushRaf(50, 5050);
  const before = h.evalExpr('rotation');
  assert(before > 0);

  // Jump backwards in timestamp (e.g., WebView resume clock domain shift).
  h.flushRaf(50, 1200);
  const afterBackwards = h.evalExpr('rotation');
  assert(afterBackwards > before, `Rotation must not reverse or freeze on backwards ts (${afterBackwards} <= ${before})`);

  h.flushRaf(50, 1250);
  assert(h.evalExpr('rotation') > afterBackwards, 'Rotation must continue advancing after clock reset');
});

test('Pausing playback decelerates cleanly and stops all frame timers (zero idle drain)', () => {
  const h = createHarness({ prefersReducedMotion: true });
  h.window.lume({
    tv: true,
    id: 'pause-test',
    title: 'Pause',
    artist: 'Lume',
    duration: 180,
    playing: true,
    reduced: true,
    prefs: JSON.stringify({ mode: 1, theme: 'Adaptativo' }),
  });
  for (let i = 0; i < 6; i++) h.flushRaf(45);
  assert(h.evalExpr('spinning') > 0.2);

  h.window.lume({ playing: false });
  for (let i = 0; i < 80; i++) h.flushRaf(45);

  assert.equal(h.evalExpr('painting'), false, 'Loop must stop after turntable coasts to a halt');
  assert.equal(h.rafQueue.size, 0, 'No pending rAF after stop');
  assert.equal(h.evalExpr('fallbackTimer'), 0, 'No pending fallbackTimer after stop');
});

test('Album stage CSS keeps peeking vinyl disc spinning under body.calm and pauses when .stopped', () => {
  assert.match(
    studioHtml,
    /body\.panorama\.album #pressing i\{animation:labelSpin 1\.8s linear infinite!important\}/,
    'Album vinyl disc CSS override must survive body.calm / prefers-reduced-motion',
  );
  assert.match(
    studioHtml,
    /body\.panorama\.album\.stopped #pressing i\{animation-play-state:paused!important\}/,
    'Album vinyl disc must pause when playback is stopped',
  );
});

test('Account default wins over stale Studio, follows sources, accepts zero and resets previews', () => {
  for (const platform of [{tv:true},{win:true},{}]) {
    const h=createHarness();
    for (const mode of [1,3,20,0,13,15,16,17,18,19]) {
      const stage={mode,at:Date.now()+mode};
      for(const source of ['Spotify','Radio','Podcast','Local']) {
        h.window.lume({...platform,stage,id:mode+source,source,title:'Teste',artist:'Lume',
          live:source==='Radio',prefs:JSON.stringify({mode:13,theme:'Adaptativo'})});
        assert.equal(h.evalExpr('pref.mode'),mode);
        h.evalExpr("set('mode',3)");
        h.window.lume({stage,time:10});
        assert.equal(h.evalExpr('pref.mode'),3);
      }
    }
    h.window.lume({stage:{mode:0,at:4101}});
    assert.equal(h.evalExpr('pref.mode'),0);
  }
});
