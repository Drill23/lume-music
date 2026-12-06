/* Lume Music · Windows · waves.js
 * As 8 ondas (visualizadores) do celular desenhadas em Canvas 2D para a tela grande do computador.
 *
 *   window.LumeWaves.styles                       -> lista { raw, title } (raw = valor salvo, igual ao celular)
 *   window.LumeWaves.draw(raw, c, W, H, t, dt, a) -> desenha um quadro (c já escalado para devicePixelRatio)
 *
 * Referências visuais: App/VisualizerViews.swift e App/WavesKit.swift (iOS), WavesStage.kt (Android).
 * JavaScript puro (ES2017), sem módulos. Sem ctx.filter / roundRect / OffscreenCanvas.
 * Brilhos são gradientes radiais, traços largos translúcidos e globalCompositeOperation 'screen'/'lighter'.
 * Os gradientes são cacheados por tamanho/paleta; nenhum texto é desenhado.
 */
(function (global) {
  'use strict';

  var PI = Math.PI, TAU = PI * 2;
  var sin = Math.sin, cos = Math.cos, min = Math.min, max = Math.max, abs = Math.abs, pow = Math.pow, exp = Math.exp, floor = Math.floor;

  var STYLES = [
    { raw: 'Ondas Ares', title: 'Ondas 3D' }, { raw: 'Espectro', title: 'Espectro' }, { raw: 'Orbe', title: 'Orbe' },
    { raw: 'Anel Solar', title: 'Anel Solar' }, { raw: 'Osciloscópio', title: 'Osciloscópio' }, { raw: 'Nebulosa', title: 'Nebulosa' },
    { raw: 'Pulso', title: 'Pulso' }, { raw: 'Horizonte', title: 'Horizonte' }
  ];

  // ------------------------------------------------------------------ utilidades
  function clamp(x, a, b) { return x < a ? a : (x > b ? b : x); }
  function sstep(a, b, x) { var t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }
  function hash(a, b) { // ruído determinístico 0..1
    var x = ((a * 73856093) ^ (b * 19349663)) >>> 0;
    x ^= x >>> 13; x = Math.imul(x, 0x5bd1e995) >>> 0; x ^= x >>> 15;
    return (x % 10000) / 10000;
  }
  function rgbaN(r, g, b, a) { return 'rgba(' + (r | 0) + ',' + (g | 0) + ',' + (b | 0) + ',' + (a < 0 ? 0 : a > 1 ? 1 : a).toFixed(3) + ')'; }
  function rgba(c, a) { return rgbaN(c[0], c[1], c[2], a); }
  function mixc(a, b, t) { return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t]; }
  function parseColor(s) {
    if (!s || typeof s !== 'string') return null;
    s = s.trim();
    var m;
    if (s.charAt(0) === '#') {
      var h = s.slice(1);
      if (h.length === 3 || h.length === 4) h = h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
      if (h.length < 6) return null;
      var n = parseInt(h.slice(0, 6), 16);
      if (isNaN(n)) return null;
      return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
    }
    m = /^rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)/i.exec(s);
    if (m) return [+m[1], +m[2], +m[3]];
    return null;
  }
  function rgb2hsv(c) {
    var r = c[0] / 255, g = c[1] / 255, b = c[2] / 255, mx = max(r, g, b), mn = min(r, g, b), d = mx - mn, h = 0;
    if (d > 0) {
      if (mx === r) h = ((g - b) / d) % 6; else if (mx === g) h = (b - r) / d + 2; else h = (r - g) / d + 4;
      h /= 6; if (h < 0) h += 1;
    }
    return [h, mx === 0 ? 0 : d / mx, mx];
  }
  function hsv2rgb(h, s, v) {
    h = ((h % 1) + 1) % 1;
    var i = floor(h * 6), f = h * 6 - i, p = v * (1 - s), q = v * (1 - f * s), t = v * (1 - (1 - f) * s), r, g, b;
    switch (i % 6) {
      case 0: r = v; g = t; b = p; break; case 1: r = q; g = v; b = p; break; case 2: r = p; g = v; b = t; break;
      case 3: r = p; g = q; b = v; break; case 4: r = t; g = p; b = v; break; default: r = v; g = p; b = q;
    }
    return [r * 255, g * 255, b * 255];
  }
  /** Cor da capa -> cor viva para os brilhos (null se for quase cinza). */
  function vivid(c) {
    var h = rgb2hsv(c);
    if (h[1] < 0.15) return null;
    return hsv2rgb(h[0], clamp(max(h[1], 0.58), 0, 1), clamp(max(h[2], 0.94), 0, 1));
  }
  /** Cor neon: mantém o matiz (com deslocamento opcional) e força vivacidade (Horizonte). */
  function neon(c, shift) {
    var h = rgb2hsv(c);
    return hsv2rgb(h[0] + (shift || 0), max(0.72, h[1]), max(0.92, h[2]));
  }
  function rrAdd(c, x, y, w, h, r) { // retângulo arredondado sem roundRect nativo
    r = min(r, w / 2, h / 2); if (r < 0) r = 0;
    c.moveTo(x + r, y); c.arcTo(x + w, y, x + w, y + h, r); c.arcTo(x + w, y + h, x, y + h, r);
    c.arcTo(x, y + h, x, y, r); c.arcTo(x, y, x + w, y, r); c.closePath();
  }
  function coverOK(img) { return !!(img && img.complete && img.naturalWidth > 0); }

  // ------------------------------------------------------------------ paleta (cacheada)
  var pal = null, palKey = '', palSeq = 0;
  function getPal(a) {
    var acc = a.accent || [], cc = a.coverColors || [];
    var key = acc.join(',') + '|' + cc.join(',');
    if (pal && key === palKey) return pal;
    palKey = key;
    var A = [parseColor(acc[0]) || [255, 178, 122], parseColor(acc[1]) || [255, 123, 169], parseColor(acc[2]) || [173, 140, 255], parseColor(acc[3]) || [124, 200, 255]];
    var v1 = null, v2 = null, i, c;
    for (i = 0; i < cc.length; i++) {
      c = parseColor(cc[i]); c = c && vivid(c);
      if (c) { if (!v1) v1 = c; else if (!v2) { v2 = c; break; } }
    }
    if (!v1) v1 = A[1];
    if (!v2) v2 = (v1 === A[1]) ? A[2] : mixc(v1, A[2], 0.6);
    var p = { id: ++palSeq, v1: v1, v2: v2, soft: mixc(v1, [255, 255, 255], 0.4), white: [255, 255, 255], g: {}, sprites: null };
    p.sky = hsv2rgb(0.55, 0.70, 1); p.rose = hsv2rgb(0.92, 0.72, 1); p.lav = hsv2rgb(0.74, 0.66, 1); p.peach = hsv2rgb(0.07, 0.66, 1);
    p.ribbon = [v1, p.rose, p.lav, p.sky, p.peach];
    var hh = rgb2hsv(v1)[0]; p.main = neon(v1, 0); p.second = neon(v1, (hh > 0.03 && hh < 0.2) ? -0.075 : 0.12); p.hot = mixc(p.main, [255, 255, 255], 0.35);
    pal = p; G = {}; Gsize = '';
    return p;
  }
  function stop(g, pos, col, a) { g.addColorStop(pos, rgba(col, a)); }

  /** Gradientes radiais unitários (raio 1 em 0,0): usados com translate/scale, valem para qualquer tamanho. */
  function unitGrad(c, name) {
    var g = pal.g[name]; if (g) return g;
    g = c.createRadialGradient(0, 0, 0, 0, 0, 1);
    var p = pal;
    switch (name) {
      case 'glow': stop(g, 0, p.v1, 1); stop(g, 0.55, p.v2, 0.35); stop(g, 1, p.v2, 0); break;
      case 'bloomRing': stop(g, 0, p.v1, 0); stop(g, 0.38, p.v1, 0); stop(g, 0.47, p.v1, 1); stop(g, 0.7, p.v2, 0.35); stop(g, 1, p.v2, 0); break;
      case 'pulse': stop(g, 0, p.v1, 1); stop(g, 0.30, p.v1, 1); stop(g, 0.55, p.v2, 0.45); stop(g, 1, p.v2, 0); break;
      case 'neb': stop(g, 0, p.v2, 1); stop(g, 0.5, p.v1, 0.4); stop(g, 1, p.v1, 0); break;
      case 'sun': stop(g, 0, p.second, 1); stop(g, 0.30, p.second, 1); stop(g, 0.62, p.main, 0.35); stop(g, 1, p.main, 0); break;
      case 'shade': stop(g, 0, [0, 0, 0], 0); stop(g, 0.7, [0, 0, 0], 0); stop(g, 1, [0, 0, 0], 0.30); break;
      case 'phos': stop(g, 0, p.v1, 1); stop(g, 0.55, p.v2, 0.3); stop(g, 1, p.v2, 0); break;
      case 'disc': stop(g, 0, p.v2, 1); stop(g, 1, p.v1, 1); break;
    }
    pal.g[name] = g; return g;
  }
  var BASE = 1; // alpha base (usado na transição cruzada entre estilos)
  function ga(c, x) { c.globalAlpha = BASE * clamp(x, 0, 1); }
  function glow(c, name, x, y, rx, ry, alpha) {
    c.save(); c.translate(x, y); c.scale(rx, ry); ga(c, alpha);
    c.fillStyle = unitGrad(c, name); c.fillRect(-1, -1, 2, 2); c.restore();
  }
  // cache de gradientes lineares/cônicos por tamanho + paleta
  var G = {}, Gsize = '';
  function gkey(W, H) { var s = W + 'x' + H; if (s !== Gsize) { G = {}; Gsize = s; } }
  function conic(c, key, ang, x, y, cols) {
    if (!c.createConicGradient) return rgba(cols[0], 1);
    var k = key + '|' + ang + '|' + x.toFixed(0) + '|' + y.toFixed(0) + '|' + pal.id;
    var g = G[k];
    if (!g) {
      g = G[k] = c.createConicGradient(ang, x, y);
      for (var i = 0; i < cols.length; i++) stop(g, i / (cols.length - 1), cols[i], 1);
    }
    return g;
  }

  // ------------------------------------------------------------------ quadro comum (áudio -> estado de cena)
  var NB = 64;
  var FR = {
    bands: new Float32Array(NB), bass: 0, mid: 0, treble: 0, level: 0, kick: 0, glow: 0, idle: 1,
    st: 0, sdt: 0.016, dt: 0.016, W: 0, H: 0, M: 0, S: 1, playing: false, cover: null, beatN: 0
  };
  var ST = { inited: false, avg: 0, prevBass: 0, lastBeat: -9, rip: [], shock: [], hp: [], fade: 1 };

  function bandAt(b, u) {
    u = clamp(u, 0, 1);
    var x = u * (NB - 1), i0 = x | 0, i1 = i0 < NB - 1 ? i0 + 1 : NB - 1, fr = x - i0, s = fr * fr * (3 - 2 * fr);
    return b[i0] * (1 - s) + b[i1] * s;
  }
  function tgain(u) { return 0.92 + 0.65 * u; } // os agudos chegam mais fracos: compensa um pouco
  var BUF1 = new Float32Array(192), BUF2 = new Float32Array(192);
  function resample(out, n, mirror) {
    var b = FR.bands;
    for (var i = 0; i < n; i++) {
      var u = n > 1 ? i / (n - 1) : 0;
      if (mirror) u = abs(u - 0.5) * 2;
      var v = bandAt(b, u) * tgain(u);
      out[i] = v > 1.15 ? 1.15 : v;
    }
    return out;
  }

  function prep(W, H, dt, a) {
    var F = FR, S = ST, i;
    dt = clamp(dt || 0.016, 0.001, 0.1);
    var playing = !!a.playing;
    if (!S.inited) { S.inited = true; F.idle = playing ? 0 : 1; }
    F.W = W; F.H = H; F.M = min(W, H); F.S = clamp(F.M / 700, 0.7, 1.6); F.dt = dt; F.playing = playing;
    F.idle += ((playing ? 0 : 1) - F.idle) * (1 - exp(-dt / 0.6));
    F.sdt = dt * (1 - 0.7 * F.idle);
    F.st += F.sdt;
    var st = F.st, idle = F.idle;

    // bandas (com respiração lenta quando a música está parada)
    var src = a.bands, sum = 0;
    for (i = 0; i < NB; i++) {
      var v = src && src[i] ? src[i] : 0;
      if (idle > 0.01) {
        var u = i / (NB - 1), breath = 0.5 + 0.5 * sin(st * 0.55 + u * 5.2), r = idle * (0.06 + 0.07 * breath) * (1 - 0.45 * u);
        if (r > v) v = r;
      }
      F.bands[i] = v > 1 ? 1 : v; sum += F.bands[i];
    }
    var bass = a.bass, mid = a.mid, tre = a.treble;
    if (bass === undefined) { bass = 0; for (i = 0; i < 8; i++) bass += F.bands[i]; bass /= 8; }
    if (mid === undefined) { mid = 0; for (i = 8; i < 32; i++) mid += F.bands[i]; mid /= 24; }
    if (tre === undefined) { tre = 0; for (i = 32; i < NB; i++) tre += F.bands[i]; tre /= 32; }
    bass = max(bass, idle * (0.10 + 0.05 * sin(st * 0.8)));
    F.bass = clamp(bass, 0, 1); F.mid = clamp(mid, 0, 1); F.treble = clamp(tre, 0, 1);
    F.level = clamp(max(sum / NB * 1.7, F.bass * 0.5 + F.mid * 0.3 + F.treble * 0.2, idle * 0.12), 0, 1);

    // batida: pulso do grave (ataque instantâneo, descida ~170 ms) e detecção de batida
    var flux = F.bass - S.avg * 1.04;
    S.avg += (F.bass - S.avg) * min(1, dt / 0.9);
    var target = playing ? clamp(flux * 4.2 + (F.bass - 0.62) * 0.9, 0, 1) : 0;
    if (target > F.kick) F.kick = target; else F.kick *= exp(-dt / 0.17);
    if (playing && flux > 0.05 && F.bass > S.prevBass && F.kick > 0.22 && st - S.lastBeat > 0.28) {
      S.lastBeat = st; F.beatN++;
      var k = F.kick;
      S.rip.push({ t0: st, s: min(1, k) }); if (S.rip.length > 4) S.rip.shift();
      S.shock.push({ t0: st, s: min(1, 0.35 + 0.75 * k) }); if (S.shock.length > 6) S.shock.shift();
      S.hp.push({ t0: st, s: min(1, 0.35 + 0.75 * k) }); if (S.hp.length > 4) S.hp.shift();
    }
    S.prevBass = F.bass;
    F.glow += (F.kick - F.glow) * (1 - exp(-dt / (F.kick > F.glow ? 0.025 : 0.30)));
    F.glow = clamp(F.glow, 0, 1);
    prune(S.rip, st, 1.1); prune(S.shock, st, 1.35); prune(S.hp, st, 1.1);
    F.cover = coverOK(a.cover) ? a.cover : null;
  }
  function prune(list, st, life) { while (list.length && (st - list[0].t0 > life || st < list[0].t0)) list.shift(); }

  /** Capa recortada em círculo (centro-quadrado). rot em radianos. */
  function drawCoverDisc(c, F, x, y, r, rot) {
    c.save(); ga(c, 1);
    c.beginPath(); c.arc(x, y, r, 0, TAU); c.clip();
    if (F.cover) {
      var img = F.cover, iw = img.naturalWidth, ih = img.naturalHeight, side = min(iw, ih);
      c.translate(x, y); if (rot) c.rotate(rot);
      try { c.drawImage(img, (iw - side) / 2, (ih - side) / 2, side, side, -r, -r, r * 2, r * 2); } catch (e) { /* imagem inválida */ }
    } else {
      c.translate(x, y); c.scale(r, r); c.fillStyle = unitGrad(c, 'disc'); c.fillRect(-1, -1, 2, 2);
    }
    c.restore();
  }

  // ------------------------------------------------------------------ 1. Ondas Ares (fitas de vidro iridescente)
  var AR_TY = new Float32Array(128), AR_BY = new Float32Array(128);
  function drawAres(c, W, H, F) {
    var st = F.st, M = F.M, S = F.S, mid = H * 0.5, n = 84, vals = resample(BUF1, n, true);
    var kick = F.kick, level = F.level, bass = F.bass, gl = F.glow;
    var maxAmp = min(H * 0.40, M * 0.46), x0 = W * 0.03, ww = W * 0.94, i;
    gkey(W, H);

    // clarão da batida atrás das fitas
    var r = min(W * 0.5, M * 0.95) * (0.82 + 0.22 * gl);
    glow(c, 'glow', W / 2, mid, r, r * 0.55, 0.30 * (0.22 + 0.78 * gl));

    // ondulações de cada batida
    c.lineWidth = 1; c.strokeStyle = '#fff';
    var rp = ST.rip;
    for (i = 0; i < rp.length; i++) {
      var age = (st - rp[i].t0) / 1.1; if (age < 0 || age >= 1) continue;
      var rr = M * (0.14 + 0.78 * age);
      c.beginPath(); c.ellipse(W / 2, mid, rr * 1.3, rr * 0.44, 0, 0, TAU);
      c.lineWidth = (1.2 + 1.8 * (1 - age)) * S; ga(c, 0.30 * rp[i].s * (1 - age)); c.stroke();
    }

    var layers = 5;
    c.globalCompositeOperation = 'screen'; c.lineJoin = 'round'; c.lineCap = 'round';
    for (var li = 0; li < layers; li++) {
      var l = li, speed = 0.30 + 0.14 * l, k1 = 1.0 + 0.30 * l, k2 = 2.1 + 0.45 * l, phase = l * 1.9;
      var amp = maxAmp * (0.30 + 0.30 * level + 0.40 * kick) * (1.0 - 0.12 * l);
      for (i = 0; i < n; i++) {
        var u = i / (n - 1);
        var env = pow(sin(u * PI), 2.2);
        var carrier = 0.6 * sin(TAU * (u * k1 + st * speed * 0.5) + phase) + 0.4 * sin(TAU * (u * k2 - st * speed * 0.35) + phase * 0.7);
        var energy = min(1.25, 0.25 + 0.9 * vals[i] + 0.3 * bass);
        var a = amp * env * energy, ce = a * 0.35 * carrier;
        AR_TY[i] = mid + ce - a; AR_BY[i] = mid + ce + a * 0.55;
      }
      var col = pal.ribbon[li % 5], col2 = pal.ribbon[(li + 2) % 5];
      var kf = 'ar' + li + '|' + W + '|' + pal.id, gf = G[kf];
      if (!gf) {
        gf = G[kf] = c.createLinearGradient(x0, 0, x0 + ww, 0);
        stop(gf, 0, col, 0); stop(gf, 0.33, col, 1); stop(gf, 0.66, col2, 1); stop(gf, 1, col, 0);
      }
      var near = 0.78 + 0.22 * (li / (layers - 1));
      c.beginPath(); c.moveTo(x0, AR_TY[0]);
      for (i = 1; i < n; i++) c.lineTo(x0 + ww * i / (n - 1), AR_TY[i]);
      for (i = n - 1; i >= 0; i--) c.lineTo(x0 + ww * i / (n - 1), AR_BY[i]);
      c.closePath();
      ga(c, (0.20 + 0.14 * gl) * near); c.fillStyle = gf; c.fill();

      // crista (vidro): fio de luz; na fita da frente também um bloom largo
      c.beginPath(); c.moveTo(x0, AR_TY[0]);
      for (i = 1; i < n; i++) c.lineTo(x0 + ww * i / (n - 1), AR_TY[i]);
      var ke = 'are' + li + '|' + W + '|' + pal.id, ge = G[ke];
      if (!ge) {
        ge = G[ke] = c.createLinearGradient(x0, 0, x0 + ww, 0);
        var wc = mixc(col2, [255, 255, 255], 0.55);
        stop(ge, 0, wc, 0); stop(ge, 0.5, wc, 0.95); stop(ge, 1, wc, 0);
      }
      if (li === layers - 1) { c.lineWidth = 8 * S; ga(c, 0.10 + 0.24 * gl); c.strokeStyle = gf; c.stroke(); }
      c.lineWidth = (li === layers - 1 ? 1.8 : 1.1) * S; ga(c, (0.50 + 0.30 * gl) * near); c.strokeStyle = ge; c.stroke();
    }
    c.globalCompositeOperation = 'source-over';
  }

  // ------------------------------------------------------------------ 2. Espectro (barras com peak-hold)
  var PEAK = new Float32Array(48), PEAK2 = new Float32Array(48);
  function updatePeaks(peaks, vals, n, dt) {
    for (var i = 0; i < n; i++) {
      if (vals[i] >= peaks[i]) peaks[i] = vals[i]; else peaks[i] = max(0, peaks[i] - dt * 0.45);
    }
  }
  function drawBars(c, W, H, F) {
    var M = F.M, S = F.S, n = 36, vals = resample(BUF1, n, true), gl = F.glow, kick = F.kick, i;
    gkey(W, H);
    updatePeaks(PEAK, vals, n, F.dt);
    var totalW = min(W * 0.9, M * 1.6), x0 = (W - totalW) / 2, gap = max(3, totalW * 0.0065);
    var bw = (totalW - gap * (n - 1)) / n;
    var mid = H * 0.60, maxH0 = min(H * 0.44, M * 0.5), maxH = maxH0 * (1 + 0.08 * kick);

    // brilho do "chão" que pulsa com a batida
    glow(c, 'glow', W / 2, mid, totalW * 0.58, H * 0.16, 0.34 * (0.30 + 0.70 * gl));

    // fileira de trás (eco mais estreito e apagado): profundidade
    var kb = 'barsB|' + H + '|' + pal.id, gb = G[kb];
    if (!gb) { gb = G[kb] = c.createLinearGradient(0, mid - H * 0.05 - maxH0, 0, mid - H * 0.05); stop(gb, 0, pal.v2, 1); stop(gb, 1, pal.v2, 0.2); }
    var shrink = 0.84, tw2 = totalW * shrink, bx0 = (W - tw2) / 2, bbw = bw * shrink, backMid = mid - H * 0.05;
    c.beginPath();
    for (i = 0; i < n; i++) {
      var hh = max(2, vals[i] * maxH * 0.72);
      rrAdd(c, bx0 + i * (bbw + gap * shrink), backMid - hh, bbw, hh, bbw / 2);
    }
    ga(c, 0.20); c.fillStyle = gb; c.fill();

    // fileira da frente
    var kf = 'barsF|' + H + '|' + pal.id, gf = G[kf];
    if (!gf) {
      gf = G[kf] = c.createLinearGradient(0, mid - maxH0, 0, mid);
      stop(gf, 0, mixc(pal.v1, [255, 255, 255], 0.45), 1); stop(gf, 0.55, pal.v1, 1); stop(gf, 1, pal.v2, 1);
    }
    var kr = 'barsR|' + H + '|' + pal.id, gr = G[kr];
    if (!gr) { gr = G[kr] = c.createLinearGradient(0, mid + 6, 0, mid + 6 + maxH0 * 0.4); stop(gr, 0, pal.v2, 0.30); stop(gr, 1, pal.v2, 0); }

    c.beginPath(); // halo
    for (i = 0; i < n; i++) { var h2 = max(3, vals[i] * maxH); rrAdd(c, x0 + i * (bw + gap) - 5, mid - h2 - 5, bw + 10, h2 + 10, bw / 2 + 5); }
    ga(c, 0.07 + 0.20 * gl); c.fillStyle = gf; c.fill();

    c.beginPath(); // barras
    for (i = 0; i < n; i++) { var h3 = max(3, vals[i] * maxH); rrAdd(c, x0 + i * (bw + gap), mid - h3, bw, h3, bw / 2); }
    ga(c, 1); c.fillStyle = gf; c.fill();

    c.beginPath(); // reflexo que some para baixo
    for (i = 0; i < n; i++) { var h4 = max(3, vals[i] * maxH) * 0.42; rrAdd(c, x0 + i * (bw + gap), mid + 6, bw, h4, bw / 2); }
    ga(c, 1); c.fillStyle = gr; c.fill();

    // peak-hold (tampinhas brancas)
    c.beginPath();
    for (i = 0; i < n; i++) { var ph = max(3, PEAK[i] * maxH); rrAdd(c, x0 + i * (bw + gap), mid - ph - 6, bw, 2.6 * S, 1.3); }
    c.fillStyle = rgba(pal.v1, 1); ga(c, 0.18 + 0.30 * gl); c.lineWidth = 3 * S; c.strokeStyle = rgba(mixc(pal.v1, [255, 255, 255], 0.45), 1); c.stroke();
    ga(c, 0.9); c.fillStyle = '#fff'; c.fill();
    ga(c, 1);
  }

  // ------------------------------------------------------------------ 3. Orbe (+ Anel Solar, igual ao celular)
  function drawOrb(c, W, H, F) {
    var st = F.st, M = F.M, S = F.S, kick = F.kick, gl = F.glow, cx = W / 2, cy = H / 2, i;
    var base = M * 0.27 * (1 + 0.05 * kick), count = 96, half = count / 2;
    var vals = resample(BUF1, half, false);
    gkey(W, H);

    // bloom em volta da capa
    var er = base * 2.3;
    glow(c, 'bloomRing', cx, cy, er, er, 0.34 * (0.30 + 0.70 * gl));

    // ondulações das batidas
    var rp = ST.rip; c.strokeStyle = rgba(pal.soft, 1);
    for (i = 0; i < rp.length; i++) {
      var age = (st - rp[i].t0) / 1.1; if (age < 0 || age >= 1) continue;
      var rr = base * (1.1 + 0.9 * age);
      c.beginPath(); c.arc(cx, cy, rr, 0, TAU); c.lineWidth = (1.5 + 2.5 * (1 - age)) * S; ga(c, 0.4 * rp[i].s * (1 - age)); c.stroke();
    }

    // anel de trás
    c.beginPath();
    for (i = 0; i <= 96; i++) {
      var a = i / 96 * TAU - st * 0.22, v = vals[i % half];
      var r2 = base * (1.28 + 0.12 * v + 0.10 * kick + 0.04 * sin(a * 6 + st * 2));
      if (i === 0) c.moveTo(cx + r2 * cos(a), cy + r2 * sin(a)); else c.lineTo(cx + r2 * cos(a), cy + r2 * sin(a));
    }
    c.closePath(); c.strokeStyle = '#fff'; c.lineWidth = 1.4 * S; ga(c, 0.28 + 0.32 * gl); c.stroke();

    // capa em disco no centro
    var cr = base * 0.925 * (1 + 0.05 * gl);
    drawCoverDisc(c, F, cx, cy, cr, 0);
    c.save(); c.translate(cx, cy); c.scale(cr, cr); ga(c, 1); c.fillStyle = unitGrad(c, 'shade'); c.beginPath(); c.arc(0, 0, 1, 0, TAU); c.fill(); c.restore();
    c.beginPath(); c.arc(cx, cy, cr, 0, TAU); c.strokeStyle = '#fff'; c.lineWidth = 1.2 * S; ga(c, 0.28 + 0.36 * gl); c.stroke();

    // raios na frente
    c.beginPath();
    for (i = 0; i < count; i++) {
      var k = i < half ? i : count - 1 - i, vv = vals[k];
      var ang = i / count * TAU - PI / 2 + st * 0.12, r0 = base * 1.06, r1 = r0 + base * (0.08 + 0.75 * min(1, vv));
      c.moveTo(cx + r0 * cos(ang), cy + r0 * sin(ang)); c.lineTo(cx + r1 * cos(ang), cy + r1 * sin(ang));
    }
    var shade = conic(c, 'orb', 0, cx, cy, [pal.v1, pal.soft, pal.v2, pal.v1]);
    c.lineCap = 'round'; c.strokeStyle = shade;
    c.lineWidth = 7 * S; ga(c, 0.18 + 0.28 * gl); c.stroke();
    c.lineWidth = 2.8 * S; ga(c, 1); c.stroke();
  }

  // ------------------------------------------------------------------ 4. Osciloscópio
  function tracePath(c, vals, n, x0, ww, mid, h, phase, ampScale, freq) {
    c.beginPath();
    for (var i = 0; i < n; i++) {
      var u = i / (n - 1), env = sin(u * PI), y = mid + sin(u * PI * freq + phase) * vals[i] * env * h * ampScale;
      if (i === 0) c.moveTo(x0 + ww * u, y); else c.lineTo(x0 + ww * u, y);
    }
  }
  function drawScope(c, W, H, F) {
    var st = F.st, M = F.M, S = F.S, mid = H * 0.5, kick = F.kick, gl = F.glow, gx;
    var n = 110, vals = resample(BUF1, n, true), x0 = W * 0.04, ww = W * 0.92, h = min(H, M * 1.05);
    gkey(W, H);

    // grade ao fundo (quase parada)
    c.beginPath();
    for (gx = 0; gx <= 8; gx++) { var x = x0 + ww * gx / 8; c.moveTo(x, mid - h * 0.36); c.lineTo(x, mid + h * 0.36); }
    c.moveTo(x0, mid - h * 0.2); c.lineTo(x0 + ww, mid - h * 0.2); c.moveTo(x0, mid + h * 0.2); c.lineTo(x0 + ww, mid + h * 0.2);
    c.strokeStyle = '#fff'; c.lineWidth = 0.9; ga(c, 0.07); c.stroke();
    c.beginPath(); c.moveTo(x0, mid); c.lineTo(x0 + ww, mid); ga(c, 0.12); c.lineWidth = 1; c.stroke();

    // fósforo: brilho no meio da tela que acende com a batida
    glow(c, 'phos', W / 2, mid, ww * 0.55, h * 0.32, 0.26 * (0.25 + 0.75 * gl));

    var kk = 'scope|' + W + '|' + pal.id, sg = G[kk];
    if (!sg) {
      sg = G[kk] = c.createLinearGradient(x0, 0, x0 + ww, 0);
      stop(sg, 0, pal.sky, 1); stop(sg, 0.25, pal.lav, 1); stop(sg, 0.5, [255, 255, 255], 1); stop(sg, 0.75, pal.rose, 1); stop(sg, 1, pal.peach, 1);
    }
    c.lineCap = 'round'; c.lineJoin = 'round'; c.strokeStyle = sg;
    var amp = 1 + 0.5 * kick;
    // eco do traço principal um instante atrás
    tracePath(c, vals, n, x0, ww, mid, h, st * 4.5 - 0.5, 0.36 * amp * 0.9, 8); c.lineWidth = 1.2 * S; ga(c, 0.22); c.stroke();
    // onda secundária
    tracePath(c, vals, n, x0, ww, mid, h, -st * 3.2 + 1.4, 0.22 * amp, 12); c.lineWidth = 1.4 * S; ga(c, 0.9); c.stroke();
    // onda principal com halo
    tracePath(c, vals, n, x0, ww, mid, h, st * 4.5, 0.36 * amp, 8);
    c.lineWidth = 9 * S; ga(c, 0.16 + 0.28 * gl); c.stroke();
    c.lineWidth = 2.6 * S; ga(c, 1); c.stroke();
  }

  // ------------------------------------------------------------------ 5. Nebulosa (fitas luminosas + poeira estelar)
  var NP = 120, PARTS = null;
  function sprites(c) {
    if (pal.sprites) return pal.sprites;
    var cols = [pal.v1, pal.v2, pal.sky, pal.rose], out = [];
    for (var k = 0; k < cols.length; k++) {
      var cv = document.createElement('canvas'); cv.width = cv.height = 48;
      var x = cv.getContext('2d'), g = x.createRadialGradient(24, 24, 0, 24, 24, 24);
      g.addColorStop(0, rgba([255, 255, 255], 1)); g.addColorStop(0.18, rgba(mixc(cols[k], [255, 255, 255], 0.5), 0.9));
      g.addColorStop(0.5, rgba(cols[k], 0.28)); g.addColorStop(1, rgba(cols[k], 0));
      x.fillStyle = g; x.fillRect(0, 0, 48, 48); out.push(cv);
    }
    pal.sprites = out; return out;
  }
  function drawNebula(c, W, H, F) {
    var st = F.st, M = F.M, S = F.S, bass = F.bass, kick = F.kick, gl = F.glow, i, p;
    var n = 64, vals = resample(BUF1, n, false), x0 = W * 0.02, ww = W * 0.96;
    gkey(W, H);
    if (!PARTS) {
      PARTS = [];
      for (i = 0; i < NP; i++) PARTS.push({ x: hash(i, 1), y: hash(i, 2), vx: (hash(i, 3) - 0.5) * 0.012, vy: -(0.004 + hash(i, 4) * 0.014), z: hash(i, 5), ph: hash(i, 6) * TAU });
    }

    // nuvem de fundo
    glow(c, 'neb', W * 0.5, H * 0.46, max(W, H) * 0.6, max(W, H) * 0.42, 0.20 * (0.4 + 0.6 * gl));

    // estrelas fixas que acendem na batida (distantes e próximas)
    c.fillStyle = '#fff';
    for (var layer = 0; layer < 2; layer++) {
      var near = layer === 1, a0 = near ? 16 : 0, a1 = near ? 28 : 16;
      c.beginPath();
      for (i = a0; i < a1; i++) {
        var sx = W * (((i * 37) % 100) / 100), sy = H * (((i * 73 + 19) % 100) / 100);
        var tw = 0.5 + 0.5 * sin(st * 1.3 + i * 2.4);
        var sz = ((near ? 1.6 : 1.1) + (near ? 2.0 : 1.2) * tw + 3.5 * gl * ((i % 3) + 1) / 3) * S;
        c.moveTo(sx + sz / 2, sy); c.arc(sx, sy, sz / 2, 0, TAU);
      }
      ga(c, (near ? 0.55 : 0.38) + 0.3 * gl); c.fill();
    }

    // poeira estelar: partículas que sobem devagar e vibram com graves/agudos
    var sp = sprites(c);
    c.globalCompositeOperation = 'lighter';
    var speed = 1 + bass * 1.6 + kick * 1.2;
    for (i = 0; i < NP; i++) {
      p = PARTS[i];
      p.x += (p.vx + sin(st * 0.35 + p.ph) * 0.004) * F.sdt * speed;
      p.y += p.vy * F.sdt * speed;
      if (p.y < -0.05) { p.y = 1.05; p.x = hash(i, (st * 7) | 0); } else if (p.y > 1.05) p.y = -0.04;
      if (p.x < -0.05) p.x = 1.05; else if (p.x > 1.05) p.x = -0.05;
      var tw2 = 0.55 + 0.45 * sin(st * (1.1 + p.z) + p.ph);
      var size = (7 + 20 * p.z) * S * (1 + 0.35 * gl + 0.5 * F.treble * p.z);
      ga(c, (0.20 + 0.45 * p.z) * tw2 * (0.65 + 0.7 * gl));
      c.drawImage(sp[i & 3], p.x * W - size / 2, p.y * H - size / 2, size, size);
    }

    // fitas luminosas
    c.lineCap = 'round'; c.lineJoin = 'round';
    var cols = [pal.v1, pal.v2, pal.sky, pal.rose];
    for (var rb = 0; rb < 4; rb++) {
      var depth = rb / 3, baseY = H * (0.27 + 0.145 * rb);
      c.beginPath();
      for (i = 0; i < n; i++) {
        var u = i / (n - 1), x = x0 + ww * u;
        var lift = vals[i] * H * 0.22 * sin(u * PI) * (1 + 0.4 * kick);
        var wv = sin(u * 6 + st * (1.2 + rb * 0.35) + rb) * (14 + 28 * bass) * S;
        if (i === 0) c.moveTo(x, baseY - lift + wv); else c.lineTo(x, baseY - lift + wv);
      }
      var sc = 0.72 + 0.28 * depth, col = cols[rb];
      c.strokeStyle = rgba(col, 1);
      c.lineWidth = 28 * sc * S; ga(c, 0.07 + 0.10 * gl); c.stroke();
      c.lineWidth = 10 * sc * S; ga(c, 0.24 + 0.10 * depth + 0.20 * gl); c.stroke();
      c.strokeStyle = '#fff'; c.lineWidth = 1.6 * S; ga(c, 0.35 + 0.25 * depth); c.stroke();
    }
    c.globalCompositeOperation = 'source-over';
  }

  // ------------------------------------------------------------------ 6. Pulso (capa no centro + espectro circular + ondas de choque)
  function drawPulse(c, W, H, F) {
    var st = F.st, M = F.M, S = F.S, bass = F.bass, gl = F.glow, cx = W / 2, cy = H / 2, i;
    var R = M * 0.205 * (1 + 0.055 * bass + 0.025 * gl);
    gkey(W, H);

    // bloom atrás de tudo
    var er = R * 2.5;
    glow(c, 'pulse', cx, cy, er, er, 0.38 * (0.35 + 0.65 * gl));

    // ondas de choque (uma por batida)
    var maxR = M * 0.49, sh = ST.shock;
    for (i = 0; i < sh.length; i++) {
      var age = (st - sh[i].t0) / 1.35; if (age < 0 || age >= 1) continue;
      var e = 1 - pow(1 - age, 2.4), rr = R * 1.06 + (maxR - R) * e, fade = sh[i].s * pow(1 - age, 1.6);
      c.beginPath(); c.arc(cx, cy, rr, 0, TAU);
      c.strokeStyle = rgba(pal.v1, 1); c.lineWidth = (12 * (1 - age) + 2) * S; ga(c, 0.16 * fade); c.stroke();
      c.strokeStyle = rgba(pal.soft, 1); c.lineWidth = (0.8 + 2.6 * (1 - age)) * S; ga(c, 0.75 * fade); c.stroke();
    }

    // espectro circular espelhado
    var n = 64, half = 32, vals = resample(BUF1, half + 1, false);
    updatePeaks(PEAK2, vals, half + 1, F.dt);
    var barW = max(2, TAU * R / n * 0.52), r0 = R + 6 * S;
    c.lineCap = 'round';
    c.beginPath(); var bars = 0; // barras
    for (i = 0; i < n; i++) {
      var k = i <= half ? i : n - i, a = -PI / 2 + i / n * TAU, ca = cos(a), sa = sin(a), len = R * (0.05 + 0.85 * min(1, vals[k]));
      c.moveTo(cx + r0 * ca, cy + r0 * sa); c.lineTo(cx + (r0 + len) * ca, cy + (r0 + len) * sa);
    }
    var shade = conic(c, 'pulse', -PI / 2, cx, cy, [pal.v1, pal.v2, pal.soft, pal.v2, pal.v1]);
    c.strokeStyle = shade;
    c.lineWidth = barW * 2.6; ga(c, 0.14 + 0.30 * gl); c.stroke();
    c.lineWidth = barW; ga(c, 1); c.stroke();
    // eco mais longo e apagado
    c.beginPath();
    for (i = 0; i < n; i++) {
      var k2 = i <= half ? i : n - i, a2 = -PI / 2 + i / n * TAU, l2 = R * (0.05 + 0.85 * min(1, vals[k2])) * 1.3 + 6;
      c.moveTo(cx + r0 * cos(a2), cy + r0 * sin(a2)); c.lineTo(cx + (r0 + l2) * cos(a2), cy + (r0 + l2) * sin(a2));
    }
    c.lineWidth = barW * 0.7; ga(c, 0.14); c.stroke();
    // tampinhas (peak-hold)
    c.beginPath();
    for (i = 0; i < n; i++) {
      var k3 = i <= half ? i : n - i, a3 = -PI / 2 + i / n * TAU, pr = r0 + R * (0.05 + 0.85 * min(1, PEAK2[k3])) + 5 * S;
      var px = cx + pr * cos(a3), py = cy + pr * sin(a3);
      c.moveTo(px + barW * 0.4, py); c.arc(px, py, barW * 0.4, 0, TAU);
    }
    c.fillStyle = '#fff'; ga(c, 0.8); c.fill();

    // capa como um disco de vidro no centro
    drawCoverDisc(c, F, cx, cy, R, st * 0.15);
    c.save(); c.translate(cx, cy); c.scale(R, R); ga(c, 1); c.fillStyle = unitGrad(c, 'shade'); c.beginPath(); c.arc(0, 0, 1, 0, TAU); c.fill(); c.restore();
    var kg = 'gloss|' + Math.round(R) + '|' + cx + '|' + cy, gg = G[kg];
    if (!gg) {
      gg = G[kg] = c.createLinearGradient(cx - R, cy - R, cx + R, cy + R);
      gg.addColorStop(0, 'rgba(255,255,255,0.34)'); gg.addColorStop(0.42, 'rgba(255,255,255,0.03)'); gg.addColorStop(1, 'rgba(255,255,255,0.10)');
    }
    c.beginPath(); c.arc(cx, cy, R, 0, TAU); ga(c, 0.55 + 0.25 * gl); c.fillStyle = gg; c.fill();
    c.strokeStyle = '#fff'; c.lineWidth = 1.4 * S; ga(c, 0.55); c.stroke();
    c.beginPath(); c.arc(cx, cy, R + 3 * S, 0, TAU); c.strokeStyle = rgba(pal.soft, 1); c.lineWidth = 1.2 * S; ga(c, 0.35 + 0.35 * gl); c.stroke();
  }

  // ------------------------------------------------------------------ 7. Horizonte (paisagem de linhas em perspectiva)
  var TN = 15, TM = 21, SPAN = 3;
  var TER = { rows: null, frac: 0, serial: 0, px: new Float32Array(TN * TM), py: new Float32Array(TN * TM), by: new Float32Array(TN), thick: new Float32Array(TM) };
  function terRow(F, prev) {
    TER.serial++;
    var row = new Float32Array(TM);
    for (var i = 0; i < TM; i++) {
      var X = -SPAN + 2 * SPAN * i / (TM - 1), u = abs(X) / SPAN, side = sstep(0.14, 0.58, u);
      var bu = (1 - u) * 0.85, v = min(1.1, bandAt(FR.bands, bu) * tgain(bu));
      var noise = 0.62 + 0.38 * hash(i, TER.serial);
      var hgt = side * (0.10 + 1.30 * v) * noise * (0.55 + 0.45 * u);
      if (prev) hgt = 0.6 * hgt + 0.4 * prev[i];
      row[i] = hgt;
    }
    return row;
  }
  function terUpdate(F) {
    var T = TER, i;
    if (!T.rows) { T.rows = []; for (i = 0; i < TN; i++) T.rows.push(terRow(F, T.rows[T.rows.length - 1])); }
    T.frac += F.sdt * (0.9 + 1.7 * F.level + 1.1 * F.kick);
    var guard = 0;
    while (T.frac >= 1 && guard < 4) { T.frac -= 1; guard++; T.rows.shift(); T.rows.push(terRow(F, T.rows[T.rows.length - 1])); }
    if (T.frac >= 1) T.frac = T.frac % 1;
  }
  function drawHorizon(c, W, H, F) {
    var st = F.st, M = F.M, S = F.S, gl = F.glow, i, j, T;
    gkey(W, H);
    terUpdate(F);
    T = TER;
    var horizon = H * 0.5, ground = H - horizon, xk = W / ground * 0.5, vpX = W / 2;
    var main = pal.main, second = pal.second, hot = pal.hot;

    // céu: cor 2 bem escura no topo -> transparente no horizonte
    var ks = 'sky|' + H + '|' + pal.id, gs = G[ks];
    if (!gs) {
      gs = G[ks] = c.createLinearGradient(0, 0, 0, horizon);
      var d1 = mixc(second, [0, 0, 0], 0.72), d2 = mixc(second, [0, 0, 0], 0.5);
      stop(gs, 0, d1, 0.55); stop(gs, 0.6, d2, 0.22); stop(gs, 1, second, 0);
    }
    c.fillStyle = gs; ga(c, 1); c.fillRect(0, 0, W, horizon);

    // estrelas
    c.beginPath();
    for (i = 0; i < 26; i++) {
      var sx = W * hash(i, 11), sy = horizon * (0.06 + 0.72 * hash(i, 29)), tw = 0.5 + 0.5 * sin(st * 1.1 + i * 2.3), r = (0.6 + 0.9 * tw) * S;
      c.moveTo(sx + r, sy); c.arc(sx, sy, r, 0, TAU);
    }
    c.fillStyle = '#fff'; ga(c, 0.55); c.fill();

    // sol retrô com halo (pulsa com a batida)
    var sunR = M * 0.18 * (1 + 0.05 * gl), sunCy = horizon - sunR * 0.55, hr = sunR * (2.3 + 0.6 * gl);
    glow(c, 'sun', vpX, sunCy, hr, hr, 0.46 * (0.45 + 0.55 * gl));
    c.save();
    c.beginPath(); c.rect(0, 0, W, horizon); c.clip();
    c.beginPath(); c.rect(0, 0, W, H);
    var lowerTop = sunCy + sunR * 0.08, lowerH = min(horizon, sunCy + sunR) - lowerTop;
    if (lowerH > 4) {
      for (var k = 0; k < 6; k++) {
        var u0 = k / 6, thick = sunR * (0.025 + 0.045 * u0);
        c.rect(vpX - sunR - 2, lowerTop + lowerH * u0, 2 * sunR + 4, thick);
      }
    }
    c.clip('evenodd');
    var ksun = 'sunf|' + Math.round(sunR) + '|' + Math.round(sunCy) + '|' + pal.id, gsn = G[ksun];
    if (!gsn) {
      gsn = G[ksun] = c.createLinearGradient(0, sunCy - sunR, 0, min(horizon, sunCy + sunR));
      stop(gsn, 0, second, 1); stop(gsn, 0.5, mixc(main, second, 0.35), 1); stop(gsn, 1, main, 1);
    }
    c.beginPath(); c.arc(vpX, sunCy, sunR, 0, TAU); ga(c, 1); c.fillStyle = gsn; c.fill();
    c.restore();

    // terreno em perspectiva
    var rows = T.rows, n = rows.length, zNear = 1, zFar = zNear + n - 1, fr = T.frac;
    var firstVis = -1;
    for (j = 0; j < n; j++) {
      var zz = zNear + j - fr, pp = ground / zz;
      if (zz > 0.42) {
        if (firstVis < 0) firstVis = j;
        T.by[j] = horizon + pp;
        for (i = 0; i < TM; i++) {
          var X = -SPAN + 2 * SPAN * i / (TM - 1);
          T.px[j * TM + i] = vpX + X * pp * xk; T.py[j * TM + i] = horizon + pp * (1 - rows[j][i]);
        }
      }
    }
    if (firstVis < 0) return;
    c.lineCap = 'round'; c.lineJoin = 'round';

    // linhas verticais (convergem ao ponto de fuga)
    c.beginPath();
    var pFar = ground / (zFar + 6);
    for (i = 0; i < TM; i++) {
      var Xc = -SPAN + 2 * SPAN * i / (TM - 1);
      c.moveTo(vpX + Xc * pFar * xk, horizon + pFar);
      for (j = n - 1; j >= firstVis; j--) c.lineTo(T.px[j * TM + i], T.py[j * TM + i]);
    }
    var kc = 'cols|' + H + '|' + pal.id, gc = G[kc];
    if (!gc) { gc = G[kc] = c.createLinearGradient(0, horizon, 0, H); stop(gc, 0, main, 0); stop(gc, 0.35, main, 0.55); stop(gc, 1, main, 0.95); }
    c.strokeStyle = gc; c.lineWidth = 4 * S; ga(c, 0.18 + 0.12 * gl); c.stroke();
    c.lineWidth = 1.2 * S; ga(c, 1); c.stroke();

    // fileiras de trás para a frente: sombra + crista neon com brilho
    var shocks = ST.hp, drop = 26 * S;
    for (j = n - 1; j >= firstVis; j--) {
      var z = zNear + j - fr, depth = (z - zNear) / (zFar - zNear), fadeIn = sstep(0, 2.2, zFar - z), near = pow(1 - depth, 1.2);
      var pl = 0;
      for (var q = 0; q < shocks.length; q++) {
        var age = (st - shocks[q].t0) / 1.1; if (age < 0 || age >= 1) continue;
        var zp = zFar - (zFar - zNear) * pow(age, 0.75), d = (z - zp) / 1.3;
        pl += shocks[q].s * (1 - age) * exp(-d * d);
      }
      if (pl > 1) pl = 1;
      var a = fadeIn * (0.12 + 0.88 * near) * (0.9 + 0.15 * gl);
      var cr = main[0] + (second[0] - main[0]) * depth * 0.45, cg = main[1] + (second[1] - main[1]) * depth * 0.45, cb = main[2] + (second[2] - main[2]) * depth * 0.45;
      var off = j * TM, by = T.by[j], mx = 0;
      for (i = 0; i < TM; i++) { var th = by - T.py[off + i]; th = th < 0 ? 0 : th > drop ? drop : th; T.thick[i] = th; if (th > mx) mx = th; }
      if (mx > 1.5) { // sombra das montanhas dissolvendo em camadas
        var steps = 3, sa = fadeIn * 0.34 / steps;
        c.fillStyle = 'rgba(0,0,0,' + sa.toFixed(3) + ')'; ga(c, 1);
        for (var s2 = 1; s2 <= steps; s2++) {
          var f2 = s2 / steps;
          c.beginPath(); c.moveTo(T.px[off], T.py[off]);
          for (i = 1; i < TM; i++) c.lineTo(T.px[off + i], T.py[off + i]);
          for (i = TM - 1; i >= 0; i--) c.lineTo(T.px[off + i], T.py[off + i] + T.thick[i] * f2);
          c.closePath(); c.fill();
        }
      }
      c.beginPath(); c.moveTo(T.px[off], T.py[off]);
      for (i = 1; i < TM; i++) c.lineTo(T.px[off + i], T.py[off + i]);
      var lr = cr + (255 - cr) * 0.4 * pl, lg = cg + (255 - cg) * 0.4 * pl, lb = cb + (255 - cb) * 0.4 * pl;
      c.strokeStyle = rgbaN(cr, cg, cb, min(1, (0.18 + 0.10 * gl) * fadeIn * (0.4 + 0.6 * near) + 0.25 * pl)); ga(c, 1);
      c.lineWidth = (4 + 3 * pl) * S; c.stroke();
      c.strokeStyle = rgbaN(lr, lg, lb, min(1, a + 0.4 * pl * fadeIn));
      c.lineWidth = (1.2 + 0.3 * near + 0.8 * pl) * S; c.stroke();
    }

    // linha do horizonte com brilho forte
    var kh = 'hl|' + W + '|' + pal.id, gh = G[kh];
    if (!gh) {
      gh = G[kh] = [c.createLinearGradient(0, 0, W, 0), c.createLinearGradient(0, 0, W, 0), c.createLinearGradient(0, 0, W, 0)];
      var cs = [second, main, hot];
      for (i = 0; i < 3; i++) { stop(gh[i], 0, cs[i], 0); stop(gh[i], 0.5, cs[i], 1); stop(gh[i], 1, cs[i], 0); }
    }
    c.beginPath(); c.moveTo(0, horizon); c.lineTo(W, horizon);
    c.strokeStyle = gh[0]; c.lineWidth = 10 * S; ga(c, 0.22 + 0.18 * gl); c.stroke();
    c.strokeStyle = gh[1]; c.lineWidth = 3.5 * S; ga(c, 0.45 + 0.25 * gl); c.stroke();
    c.strokeStyle = gh[2]; c.lineWidth = 1.2 * S; ga(c, 0.95); c.stroke();
  }

  // ------------------------------------------------------------------ despacho + transição cruzada
  var FN = {
    'Ondas Ares': drawAres, 'Espectro': drawBars, 'Orbe': drawOrb, 'Osciloscópio': drawScope,
    'Nebulosa': drawNebula, 'Pulso': drawPulse, 'Horizonte': drawHorizon
  };
  function resolve(raw) {
    if (raw === 'Anel Solar') return 'Orbe';
    if (FN[raw]) return raw;
    return 'Ondas Ares'; // Desligado / desconhecido
  }
  var curStyle = null, prevStyle = null, fade = 1;

  function run(name, base, c, W, H) {
    BASE = base;
    c.save();
    try {
      c.globalAlpha = BASE; c.globalCompositeOperation = 'source-over'; c.lineCap = 'butt'; c.lineJoin = 'miter';
      c.imageSmoothingEnabled = true;
      if ('imageSmoothingQuality' in c) c.imageSmoothingQuality = 'high';
      FN[name](c, W, H, FR);
    } finally { c.restore(); }
  }

  var LumeWaves = {
    styles: STYLES,
    draw: function (raw, c, W, H, t, dt, a) {
      a = a || {};
      if (!(W > 4 && H > 4)) return;
      getPal(a);
      prep(W, H, dt, a);
      var style = resolve(raw);
      if (curStyle === null) curStyle = style;
      else if (style !== curStyle) { prevStyle = curStyle; curStyle = style; fade = 0; }
      if (prevStyle !== null) { fade += FR.dt / 0.6; if (fade >= 1) { prevStyle = null; fade = 1; } }
      if (prevStyle !== null) {
        var m = fade * fade * (3 - 2 * fade);
        run(prevStyle, 1 - m, c, W, H);
        run(curStyle, m, c, W, H);
      } else run(curStyle, 1, c, W, H);
    }
  };
  global.LumeWaves = LumeWaves;
})(typeof window !== 'undefined' ? window : this);
