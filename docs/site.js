/* Lume Music 8.1.2 — site "Cinema". Sem bibliotecas. */
// Keep duplicate numbers before .ipa, even when the browser treats the file as generic data.
for (const link of document.querySelectorAll('a[download$=".ipa"]')) {
  const base = link.href, stem = link.download.slice(0, -4);
  const key = 'lume.download.' + stem;
  let count = 0;
  link.addEventListener('click', () => {
    try {
      const saved = localStorage.getItem(key);
      if (/^\d{1,6}$/.test(saved)) count = Math.max(count, Number(saved));
    } catch {}
    count = count % 999999 + 1;
    try { localStorage.setItem(key, String(count)); } catch {}
    link.download = stem + (count > 1 ? '-' + count : '') + '.ipa';
    link.href = new URL(link.download, base).href;
  });
}

(window.langReady || Promise.resolve()).then(() => {
'use strict';
const T = window.lumeTranslate || (s => s), d = document, $ = s => d.querySelector(s), all = s => [...d.querySelectorAll(s)];
const reduz = matchMedia('(prefers-reduced-motion: reduce)');
const retrato = matchMedia($('.heroi-video source').media);
const tentar = v => { const p = v.play(); if (p) p.catch(() => {}); };

/* cabeçalho de vidro ao rolar */
const topo = $('#cabecalho');
const rolou = () => topo.classList.toggle('cheio', scrollY > 24);
addEventListener('scroll', rolou, { passive: true }); rolou();

/* herói: cartaz instantâneo, vídeo em loop depois */
const loop = $('.heroi-loop'), pausa = $('[data-pausa]');
// Cada quadro dos Palcos já representa 1/60 s do relógio do player.
const ritmo = 1;
const modal = $('#film'), filme = modal.querySelector('video');
const big = $('#big video');
const visiveis = new Set();
const videos = [loop, ...all('.palco video'), big];
let pausado = reduz.matches;
function carregar(v, src) {
  if (v.getAttribute('src') === src) return;
  v.defaultPlaybackRate = ritmo;
  v.src = src;
  v.playbackRate = ritmo;
}
function atualizar(v) {
  if (!visiveis.has(v) || pausado || d.hidden || modal.open) {
    v.pause();
    return;
  }
  const src = v === loop && retrato.matches ? v.dataset.srcM :
    v.dataset.src || ('media/palco-' + v.closest('[data-v]').dataset.v + '.mp4');
  carregar(v,src);
  if (v.paused) tentar(v);
}
function sincronizar() {
  videos.forEach(atualizar);
  pausa.setAttribute('aria-label', T(pausado ? 'Reproduzir animação' : 'Pausar animação'));
  pausa.querySelector('use').setAttribute('href', pausado ? '#playicon' : '#pauseicon');
}
function observarMedia(query, fn) {
  if (query.addEventListener) query.addEventListener('change',fn);
  else query.addListener(fn);
}
observarMedia(retrato, () => {
  loop.classList.remove('pronto');
  atualizar(loop);
});
observarMedia(reduz, () => { pausado = reduz.matches; sincronizar(); });
loop.addEventListener('playing', () => loop.classList.add('pronto'));
loop.addEventListener('error', () => loop.classList.remove('pronto'));
pausa.onclick = () => { pausado = !pausado; sincronizar(); };
d.addEventListener('visibilitychange', sincronizar);
addEventListener('pageshow', sincronizar);
all('.heroi-texto > *').forEach((el, i) => {
  el.classList.add('entra');
  el.style.animationDelay = (0.15 + i * 0.12) + 's';
});
videos.forEach(v => {
  // Alguns WebViews redefinem o ritmo quando os metadados chegam.
  v.addEventListener('loadedmetadata', () => { v.playbackRate = ritmo; });
});
function cartazDoVideo(v) {
  if (!v.dataset.poster) return;
  v.poster = v.dataset.poster;
  delete v.dataset.poster;
}
if (window.IntersectionObserver) {
  // Evita baixar a galeria inteira durante a apresentação de abertura.
  const preparar = new IntersectionObserver(es => es.forEach(e => {
    if (e.isIntersecting) {
      cartazDoVideo(e.target);
      preparar.unobserve(e.target);
    }
  }), { rootMargin: '220px 100px' });
  all('video[data-poster]').forEach(v => preparar.observe(v));

  const ver = new IntersectionObserver(es => es.forEach(e => {
    if (e.isIntersecting) { e.target.classList.add('visto'); ver.unobserve(e.target); }
  }), { rootMargin: '0px 0px -6% 0px' });
  all('.revela').forEach(el => ver.observe(el));
  const vigia = new IntersectionObserver(es => es.forEach(e => {
    const v = e.target;
    if (e.isIntersecting && e.intersectionRatio >= (v === loop ? 0.05 : 0.15)) visiveis.add(v);
    else visiveis.delete(v);
    atualizar(v);
  }), { threshold: [0, 0.05, 0.15] });
  videos.forEach(v => vigia.observe(v));
} else {
  all('.revela').forEach(el => el.classList.add('visto'));
  all('video[data-poster]').forEach(cartazDoVideo);
  visiveis.add(loop);
}
sincronizar();

/* trilho dos Palcos */
const trilho = $('.trilho');
const passo = dir => { const c = trilho.children[0]; const w = c.getBoundingClientRect().width + parseFloat(getComputedStyle(trilho).gap || 0); trilho.scrollBy({ left: dir * w * (d.dir === 'rtl' ? -1 : 1), behavior: reduz.matches ? 'instant' : 'smooth' }); };
$('.setas .ant').onclick = () => passo(-1); $('.setas .prox').onclick = () => passo(1);
all('.palco').forEach(f => { const n = f.querySelector('strong').textContent; f.querySelector('video').setAttribute('aria-label', T('Palco') + ' ' + n + ' ' + T('no player do Lume Music')); });

/* recursos: troca a foto do aparelho */
const foto = $('#recurso'), chaves = all('[data-look]');
let pendente = 0;
chaves.forEach(el => el.addEventListener('toggle', () => {
  if (!el.open) return;
  chaves.forEach(o => { if (o !== el) o.open = false; });
  clearTimeout(pendente);
  foto.classList.add('troca');
  pendente = setTimeout(() => {
    const src = 'media/recurso-' + el.dataset.look + '.webp';
    const mostrar = () => foto.classList.remove('troca');
    if (!el.open) return mostrar();
    foto.alt = el.querySelector('summary').textContent;
    foto.onload = foto.onerror = mostrar;
    foto.src = src;
    if (foto.complete) mostrar();
  }, reduz.matches ? 0 : 220);
}));

/* TV e PC */
all('[data-display]').forEach(b => b.onclick = () => {
  const k = b.dataset.display;
  const src = 'media/' + k + '.mp4';
  if (big.dataset.src !== src) {
    big.pause();
    big.removeAttribute('src');
    delete big.dataset.poster;
    big.poster = 'media/' + k + '.jpg';
    big.dataset.src = src;
    big.load();
    all('[data-display]').forEach(o => o.setAttribute('aria-pressed', String(o === b)));
    big.setAttribute('aria-label', T(k === 'sala' ? 'Água-viva na TV' : 'CD Carpas no Windows'));
  }
  atualizar(big);
});

/* filme */
all('[data-film]').forEach(b => b.onclick = () => {
  if (!modal.showModal) { location.href = filme.src; return; }
  filme.poster = 'media/cinema.jpg';
  modal.showModal();
  sincronizar();
  tentar(filme);
});
modal.onclose = () => { filme.pause(); sincronizar(); };
modal.querySelector('button').onclick = () => modal.close();
modal.onclick = e => { if (e.target === modal) modal.close(); };

/* destaca o aparelho de quem visita */
const ua = navigator.userAgent, kind = /\bAFT[A-Z0-9]*|Android[ _-]?TV|Fire[ _-]?TV|Google[ _-]?TV|Smart[ _-]?TV|BRAVIA|MiBOX|MiTV|SHIELD Android TV|TCL|BeyondTV|Chromecast|TV Bro|PuffinTV|WebOS|Tizen/i.test(ua) ? 'tv' : /Android/i.test(ua) ? 'android' : /iPhone|iPad|iPod/i.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1) ? 'iphone' : /Windows NT/i.test(ua) ? 'windows' : '';
if (kind) $('[data-model=' + kind + ']')?.setAttribute('data-here', '');
if (/^#(instalar(-\w+)?|ajuda|faq)$/.test(location.hash)) location.replace('guia.html' + location.search + (location.hash === '#faq' ? '#perguntas' : location.hash));
});
