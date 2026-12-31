// Lume Music · Computador 8.1.1 — interface "Prisma" (Claude), motor HyperCore (Gemini)
'use strict';

const APP_VERSION = '8.1.1';
const APP_BUILD = 84;
const tr = (...args) => LocaleUI.tr(...args);
const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const ic = (n, cls = '') => `<svg class="ic ${cls}"><use href="#i-${n}"/></svg>`;
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
function fmt(s) {
  if (!isFinite(s) || s < 0) return '0:00';
  s = Math.floor(s);
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = s % 60;
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(x).padStart(2, '0')}` : `${m}:${String(x).padStart(2, '0')}`;
}
function hiRes(u) {
  if (!u) return '';
  return String(u).replace(/\/\d+x\d+bb\./, '/600x600bb.').replace(/\/(\d+)x(\d+)-\d+-\d+-\d+-\d+\.jpg$/, '/500x500-000000-80-0-0.jpg');
}
function debounce(fn, ms) { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; }
function mainArtist(a) { return String(a || '').split(/,| feat\.?| ft\.?| part\.?| participação| x /i)[0].trim(); }
function normText(s) {
  return String(s || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase()
    .replace(/\s*[\(\[][^\)\]]*(ao vivo|live|official|video|clipe|audio|remaster)[^\)\]]*[\)\]]/g, '')
    .replace(/[^\p{L}\p{N}\p{M}\s]/gu, ' ').replace(/\s+/g, ' ').trim();
}
const fpOf = (t) => normText(t.title) + '|' + normText(mainArtist(t.artist));
async function getJSON(url, fallback, signal) {
  if (['/api/search?', '/api/dna?', '/api/podcasts?'].some(prefix=>url.startsWith(prefix))) {
    url += '&country='+LocaleUI.country+'&lang='+LocaleUI.code;
  }
  try { const r = await fetch(url, {signal}); if (!r.ok) throw 0; return await r.json(); } catch (_) { return fallback; }
}
const shuffleArr = (a) => { for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } return a; };
// Capa reserva (gradiente prisma com nota) para qualquer imagem que falhar
const PH = 'data:image/svg+xml;utf8,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3a2c3a"/><stop offset=".5" stop-color="#2e2740"/><stop offset="1" stop-color="#22303f"/></linearGradient><linearGradient id="p" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FFB27A"/><stop offset=".36" stop-color="#FF7BA9"/><stop offset=".7" stop-color="#AD8CFF"/><stop offset="1" stop-color="#7CC8FF"/></linearGradient></defs><rect width="200" height="200" fill="url(#g)"/><path d="M84 132V70l52-12v62" fill="none" stroke="url(#p)" stroke-width="8" stroke-linecap="round" stroke-linejoin="round"/><circle cx="72" cy="134" r="14" fill="url(#p)"/><circle cx="124" cy="122" r="14" fill="url(#p)"/></svg>');
document.addEventListener('error', (e) => { const el = e.target; if (el && el.tagName === 'IMG' && el.src !== PH && !el.classList.contains('st-logo') && el.id !== 'qrImage') { el.src = PH; el.style.visibility = ''; } }, true);
const LS = {
  get(k, d) { try { const v = localStorage.getItem('lume.' + k); return v == null ? d : JSON.parse(v); } catch (_) { return d; } },
  set(k, v) { try { localStorage.setItem('lume.' + k, JSON.stringify(v)); } catch (_) {} },
};

// Local preferences do not send personal photos to the paired device.
const catalogNames = n => ['maki goto','後藤真希'].includes(String(n).trim().toLowerCase()) ? ['Maki Goto','後藤真希'] : [n];
const artistKey = n => String(catalogNames(n)[0]||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase().replace(/&/g,' e ').replace(/[^\p{L}\p{N}\p{M}]+/gu,' ').trim();
const blockedArtists = new Set(LS.get('blockedArtists', []).map(artistKey));
function blockedSong(t) {
  if (!t || !blockedArtists.size || isLive(t) || t.sourceService==='Podcast') return false;
  const name=' '+artistKey(t.artist)+' ';
  return Array.from(blockedArtists).some(x=>name.includes(' '+x+' '));
}
function toggleBlock(name) {
  const key = artistKey(name);
  if (!key) return;
  if (blockedArtists.has(key)) blockedArtists.delete(key);
  else blockedArtists.add(key);
  LS.set('blockedArtists',Array.from(blockedArtists));
  const resume = S.wantPlay || S.playing;
  const before = S.queue.slice(0,S.idx).filter(t=>!blockedSong(t)).length;
  S.queue = S.queue.filter(t=>!blockedSong(t));
  if (S.orig) S.orig=S.orig.filter(t=>!blockedSong(t));
  if (blockedSong(S.cur)) {
    clearTimeout(loadTimer); endMix(); S.playGen++;
    for (const d of [activeDeck(),standbyDeck()]) if (d) { d.pause(); d.removeAttribute('src'); d.load(); }
    S.wantPlay=S.playing=false; S.cur=null; S.styleAnchor=null;
    S.idx=before < S.queue.length ? before : 0;
    if (S.queue.length) playCurrent(0,resume && before<S.queue.length);
    else { paintPlayState(); $('#plTitle').textContent='Escolha uma música'; $('#plArtist').textContent=''; $('#plArt').src='/favicon.png'; }
  } else { S.idx=before; if(S.xfading) endMix(); }
  S.prewarmId=null;
  renderSidePanel(); persist(); render(false);
}
const customArt = key => LS.get('cover.'+key,'');
function coverActions(key) {
  const save = data => {
    try {
      if (data) localStorage.setItem('lume.cover.'+key, JSON.stringify(data));
      else localStorage.removeItem('lume.cover.'+key);
      renderSidePlaylists(); render(false);
    } catch (_) {toast('Sem espaço para outra capa. Remova uma imagem.','close')}
  };
  const options = [{label:'Escolher capa',icon:'edit',run:()=>{
    const picker=document.createElement('input');
    picker.type='file';picker.accept='image/jpeg,image/png,image/webp';
    picker.onchange=async()=>{
      const f=picker.files[0]; if(!f)return;
      try {
        if(f.size>20*1024*1024) throw Error();
        const img=await createImageBitmap(f);
        const side=Math.min(img.width,img.height),canvas=document.createElement('canvas');
        canvas.width=canvas.height=Math.min(side,512);
        canvas.getContext('2d').drawImage(img,(img.width-side)/2,(img.height-side)/2,side,side,0,0,canvas.width,canvas.height);
        img.close(); save(canvas.toDataURL('image/jpeg',0.82));
      } catch (_) { toast('Escolha uma foto JPG, PNG ou WebP de até 20 MB.','close'); }
    };
    picker.click();
  }}];
  if (customArt(key)) options.push({label:'Restaurar capa original',icon:'close',run:()=>save(null)});
  return options;
}

// ---------------------------------------------------------------- Dados fixos
const BASE_GENRES = [
  { id: 'sertanejo', title: 'Sertanejo', sub: 'Modão, universitário e sucessos', g: 'linear-gradient(135deg,#F2A97E,#C2566E)' },
  { id: 'funk_br', title: 'Funk e trap BR', sub: 'Baile, consciente e trap nacional', g: 'linear-gradient(135deg,#FF7BA9,#7B4BD6)' },
  { id: 'pagode', title: 'Pagode e samba', sub: 'Raiz, roda e os novos nomes', g: 'linear-gradient(135deg,#5FD4B4,#2A7F86)' },
  { id: 'pop', title: 'Pop', sub: 'Sucessos globais e novidades', g: 'linear-gradient(135deg,#FF9EC4,#9C7BF2)' },
  { id: 'rock', title: 'Rock', sub: 'Clássicos, indie e nacional', g: 'linear-gradient(135deg,#6E6380,#22202A)' },
  { id: 'electronic', title: 'Eletrônica', sub: 'House, deep e festivais', g: 'linear-gradient(135deg,#7CC8FF,#5560DA)' },
  { id: 'rnb', title: 'R&B e soul', sub: 'Groove, neo-soul e chill', g: 'linear-gradient(135deg,#B59BFF,#5A3C9C)' },
  { id: 'hiphop', title: 'Rap e hip-hop', sub: 'Trap, boom bap e rap nacional', g: 'linear-gradient(135deg,#585266,#17151C)' },
  { id: 'mpb', title: 'MPB', sub: 'Nova MPB e os clássicos', g: 'linear-gradient(135deg,#8FD9C4,#4689A6)' },
  { id: 'forro', title: 'Forró e piseiro', sub: 'Pé de serra e o nordeste', g: 'linear-gradient(135deg,#FFC48A,#DD6B8B)' },
  { id: 'country', title: 'Country', sub: 'Folk e acústico', g: 'linear-gradient(135deg,#E3B68C,#87664C)' },
  { id: 'gospel', title: 'Gospel', sub: 'Louvor e adoração', g: 'linear-gradient(135deg,#B8D8FF,#7686F0)' },
  { id: 'latin', title: 'Latina e reggaeton', sub: 'Salsa, reggaeton e pop latino', g: 'linear-gradient(135deg,#EB8E59,#A63652)' },
  { id: 'kpop', title: 'K-Pop', sub: 'Grupos e solos da Coreia', g: 'linear-gradient(135deg,#EB80B4,#6652A3)' },
  { id: 'metal', title: 'Metal', sub: 'Heavy, thrash e metal moderno', g: 'linear-gradient(135deg,#716989,#28212F)' },
  { id: 'indie', title: 'Indie e alternativo', sub: 'Cenas independentes e alt-pop', g: 'linear-gradient(135deg,#9ACCAA,#477179)' },
  { id: 'jazz', title: 'Jazz', sub: 'Standards e jazz contemporâneo', g: 'linear-gradient(135deg,#CBB075,#69444C)' },
  { id: 'classica', title: 'Clássica', sub: 'Piano, sinfonias e concertos', g: 'linear-gradient(135deg,#8B9DC6,#534170)' },
  { id: 'reggae', title: 'Reggae', sub: 'Roots e dub', g: 'linear-gradient(135deg,#B5C067,#387563)' },
  { id: 'soundtrack', title: 'Trilhas e games', sub: 'Cinema, séries e jogos', g: 'linear-gradient(135deg,#87A3E7,#503D8F)' },
];
const BASE_MIXES = [
  { id: 'manha', title: 'Manhã leve', sub: 'Para começar o dia', q: 'acustico manha leve pop nacional', g: 'linear-gradient(135deg,#FFD3A8,#FF8FB4)', icon: 'sun' },
  { id: 'foco', title: 'Foco', sub: 'Concentração sem letra', q: 'lofi focus instrumental', g: 'linear-gradient(135deg,#8FD9C4,#6E8EF5)', icon: 'bolt' },
  { id: 'treino', title: 'Treino', sub: 'Energia lá em cima', q: 'treino academia hits', g: 'linear-gradient(135deg,#FF8A8A,#B25BE0)', icon: 'bolt' },
  { id: 'estrada', title: 'Pé na estrada', sub: 'Para cantar junto', q: 'sertanejo estrada sucessos', g: 'linear-gradient(135deg,#FFB27A,#C2566E)', icon: 'compass' },
  { id: 'festa', title: 'Festa', sub: 'Só as que levantam', q: 'festa hits dançar funk pop', g: 'linear-gradient(135deg,#FF7BA9,#7CC8FF)', icon: 'spark' },
  { id: 'relax', title: 'Relaxar', sub: 'Calma e respiro', q: 'relaxante chill acustico', g: 'linear-gradient(135deg,#B8D8FF,#AD8CFF)', icon: 'moon' },
  { id: 'romantica', title: 'Românticas', sub: 'Para quem está junto', q: 'romanticas love songs nacional', g: 'linear-gradient(135deg,#FF9EC4,#C2566E)', icon: 'heart' },
  { id: 'madrugada', title: 'Madrugada', sub: 'Baixinho, de noite', q: 'madrugada rnb slow chill', g: 'linear-gradient(135deg,#5B4B8A,#1C2240)', icon: 'moon' },
];
let GENRES = LocaleUI.genres(BASE_GENRES), MIXES = LocaleUI.mixes(BASE_MIXES);
const countryChoices = () => Array.from(new Set([LocaleUI.country,'world','br','us','pt','gb','es','mx','ar','fr','de','jp','kr','in','za','ng','tr','it','ca','au'])).map(k=>[k,LocaleUI.name(k)]);
let COUNTRIES = countryChoices();
const RADIO_TAGS = [['', 'Todas'], ['sertanejo', 'Sertanejo'], ['pop', 'Pop'], ['rock', 'Rock'], ['gospel', 'Gospel'], ['news', 'Notícias'], ['mpb', 'MPB'], ['electronic', 'Eletrônica'], ['jazz', 'Jazz']];
const EQ_PRESETS = {
  'Natural': [0, 0, 0, 0, 0],
  'Grave Intenso': [6.5, 4, -0.5, 1, 2.5],
  'Voz & Karaokê': [-2.5, -0.5, 4, 4.5, 1.5],
  'Cinema 3D': [4.5, 1.5, -1, 3, 4.5],
  'Modo Noite': [-3, 1, 2, 1, -2.5],
  'Acústico': [2, 1, 2, 3, 2],
  'Estúdio': [3, 1, 0, 2, 4],
};
const EQ_PROFILE_ALIASES = { 'Graves': 'Grave Intenso', 'Voz': 'Voz & Karaokê', 'Noite': 'Modo Noite' };
const EQ_FREQS = [60, 230, 910, 3600, 14000];
const EQ_LABELS = ['60 Hz', '230 Hz', '910 Hz', '3,6 kHz', '14 kHz'];
const VINYL_EDITIONS = ['Preto Clássico', 'Cristal Prisma', 'Ouro Limitado', 'Mármore Branco'];
// The setting and the fullscreen renderer use the same stable IDs.
const STAGE_IDS = [15,16,17,18,19,20,13,0,1,3];
const STAGE_LABELS = {"pt-BR": ["CD Prisma", "CD Carpas", "Espiral", "Água-viva", "Betta", "Íris", "Álbum", "Capa", "Vinil", "Cassete"],
  "en": ["Prism CD", "Koi CD", "Spiral", "Jellyfish", "Betta", "Iris", "Album", "Cover", "Vinyl", "Cassette"],
  "es": ["CD Prisma", "CD Koi", "Espiral", "Medusa", "Betta", "Iris", "Álbum", "Portada", "Vinilo", "Casete"],
  "fr": ["CD Prisme", "CD Koï", "Spirale", "Méduse", "Betta", "Iris", "Album", "Pochette", "Vinyle", "Cassette"],
  "de": ["Prisma-CD", "Koi-CD", "Spirale", "Qualle", "Betta", "Iris", "Album", "Cover", "Vinyl", "Kassette"],
  "it": ["CD Prisma", "CD Koi", "Spirale", "Medusa", "Betta", "Iride", "Album", "Copertina", "Vinile", "Cassetta"],
  "nl": ["Prisma-cd", "Koi-cd", "Spiraal", "Kwal", "Betta", "Iris", "Album", "Cover", "Vinyl", "Cassette"],
  "pl": ["CD Pryzmat", "CD Koi", "Spirala", "Meduza", "Bojownik", "Tęczówka", "Album", "Okładka", "Winyl", "Kaseta"],
  "ru": ["CD Призма", "CD Кои", "Спираль", "Медуза", "Петушок", "Радужка", "Альбом", "Обложка", "Винил", "Кассета"],
  "uk": ["CD Призма", "CD Кої", "Спіраль", "Медуза", "Півник", "Райдужка", "Альбом", "Обкладинка", "Вініл", "Касета"],
  "tr": ["Prizma CD", "Koi CD", "Spiral", "Denizanası", "Beta", "İris", "Albüm", "Kapak", "Vinil", "Kaset"],
  "ar": ["قرص المنشور", "قرص الكوي", "دوامة", "قنديل البحر", "بيتا", "القزحية", "ألبوم", "الغلاف", "فينيل", "شريط"],
  "hi": ["प्रिज़्म सीडी", "कोई सीडी", "सर्पिल", "जेलीफ़िश", "बेट्टा", "आइरिस", "एल्बम", "कवर", "विनाइल", "कैसेट"],
  "zh-Hans": ["棱镜光盘", "锦鲤光盘", "螺旋", "水母", "斗鱼", "虹膜", "专辑", "封面", "黑胶", "磁带"],
  "zh-Hant": ["稜鏡光碟", "錦鯉光碟", "螺旋", "水母", "鬥魚", "虹膜", "專輯", "封面", "黑膠", "卡帶"],
  "ja": ["プリズムCD", "錦鯉CD", "らせん", "クラゲ", "ベタ", "虹彩", "アルバム", "ジャケット", "レコード", "カセット"],
  "ko": ["프리즘 CD", "비단잉어 CD", "나선", "해파리", "베타", "홍채", "앨범", "커버", "바이닐", "카세트"],
  "id": ["CD Prisma", "CD Koi", "Spiral", "Ubur-ubur", "Cupang", "Iris", "Album", "Sampul", "Vinil", "Kaset"],
  "vi": ["CD Lăng kính", "CD Cá Koi", "Xoắn ốc", "Sứa", "Cá betta", "Mống mắt", "Album", "Ảnh bìa", "Vinyl", "Băng cát-sét"],
  "th": ["ซีดีปริซึม", "ซีดีปลาคาร์ป", "เกลียว", "แมงกะพรุน", "ปลากัด", "ม่านตา", "อัลบั้ม", "ปก", "แผ่นเสียง", "เทปคาสเซ็ต"],
  "sv": ["Prisma-CD", "Koi-CD", "Spiral", "Manet", "Betta", "Iris", "Album", "Omslag", "Vinyl", "Kassett"],
  "el": ["CD Πρίσμα", "CD Κόι", "Σπείρα", "Μέδουσα", "Μονομάχος", "Ίριδα", "Άλμπουμ", "Εξώφυλλο", "Βινύλιο", "Κασέτα"],
  "ro": ["CD Prismă", "CD Koi", "Spirală", "Meduză", "Betta", "Iris", "Album", "Copertă", "Vinil", "Casetă"],
  "cs": ["CD Hranol", "CD Koi", "Spirála", "Medúza", "Bojovnice", "Duhovka", "Album", "Obal", "Vinyl", "Kazeta"]};
function stageChoice() {
  if (STAGE_IDS.includes(S.acc?.stage?.mode)) return S.acc.stage.mode;
  const old = LS.get('studio8', {})?.mode;
  if (STAGE_IDS.includes(old)) return old;
  if ([5, 6].includes(old)) return 0;
  if ([2, 4, 12].includes(old)) return 15;
  return old === 9 ? 18 : Number.isInteger(old) ? 17 : 13;
}
function stageOptions() {
  const labels = STAGE_LABELS[LocaleUI.code] || STAGE_LABELS.en;
  const current = stageChoice();
  return STAGE_IDS.map((v,i) => '<option value="'+v+'"'+(v===current?' selected':'')+'>'+esc(labels[i])+'</option>').join('');
}
const TAPE_STYLES = ['Estúdio Fumê', 'Cristal', 'Clássica Branca'];

// ---------------------------------------------------------------- Estado
const S = {
  acc: null, pair: null,
  queue: [], orig: null, idx: -1, cur: null, ctx: '',
  shuffle: false, repeat: 'off', playing: false,
  lyrics: [], lyricsSynced: false, lyricsFor: '',
  deck: 'A', xfading: false, prewarmId: null,
  listened: 0, counted: false,
  stageMode: ['cover','vinyl','tape'].includes(LS.get('stageMode')) ? LS.get('stageMode') : 'cover',
  vinylEd: LS.get('vinylEd', null), tapeStyle: LS.get('tapeStyle', null),
  rpm45: false, sideTab: 'queue', dnaFilter: 'all', dnaSeed: 0,
  vol: LS.get('vol', 0.85), muted: false,
  cache: {},
};
const hasAccess = (a) => !!(a && a.paired && a.linkVersion === 2 && a.access && (a.access.isLifetime || a.access.token || a.access.hasAccess));
const planLabel = (a) => (a && a.access && a.access.isLifetime) ? 'Vitalício' : (a && a.access && a.access.plan) ? a.access.plan : 'Acesso ativo';
const firstName = () => String((S.acc && S.acc.userName) || '').trim().split(/\s+/)[0] || '';
const forYouLabel = () => LocaleUI.code !== 'pt-BR' ? tr('Para você') : firstName() ? `Feito para ${firstName()}` : 'Feito para você';
const tracksOf = (ids) => (ids || []).map(id => S.acc.tracksById[id]).filter(Boolean);
const isFav = (t) => !!(t && S.acc && S.acc.favoriteIds.indexOf(t.id) >= 0);
const isLive = (t) => !!(t && (t.sourceService === 'Radio' || String(t.videoId || '').indexOf('radio:') === 0));

function normalizeAccount(a) {
  a = a || {};
  a.tracksById = a.tracksById || {};
  ['favoriteIds', 'recentIds', 'playlists', 'followedArtists', 'savedAlbums', 'downloadedIds', 'playedFingerprints', 'onboardingGenres'].forEach(k => { if (!Array.isArray(a[k])) a[k] = []; });
  a.playlists.forEach(p => { if (!Array.isArray(p.trackIds)) p.trackIds = []; });
  a.playCounts = a.playCounts || {};
  LumeLibrary.reconcile(a);
  a.access = a.access || {};
  if (a.stage) S.stageMode = ({1:'vinyl',3:'tape'})[a.stage.mode] || 'cover';
  a.preferences = a.preferences || {};
  const p = a.preferences;
  if (!Array.isArray(p.customEQGains) || p.customEQGains.length < 5) p.customEQGains = [0, 0, 0, 0, 0];
  if (p.crossfadeSeconds == null) p.crossfadeSeconds = 6;
  if (!p.theme) p.theme = 'dark';
  if (!p.soundProfile) p.soundProfile = 'Natural';
  if (EQ_PROFILE_ALIASES[p.soundProfile]) p.soundProfile = EQ_PROFILE_ALIASES[p.soundProfile];
  p.skipSilence = !!p.skipSilence;
  // Preserve manual adjustments from older builds, even when the stored label is stale.
  const named = Object.prototype.hasOwnProperty.call(EQ_PRESETS,p.soundProfile) && EQ_PRESETS[p.soundProfile];
  p.customEQGains = p.customEQGains.slice(0,5).map(g => Number.isFinite(g) ? clamp(g,-12,12) : 0);
  if (named && named.some((g,i) => g !== p.customEQGains[i])) {
    if (p.customEQGains.every(g => g === 0)) p.customEQGains = named.slice();
    else p.soundProfile = 'Personalizado';
  }
  LumeLibrary.capturePrefs(a);
  a.playback = a.playback || {};
  if (!Array.isArray(a.playback.queue)) a.playback.queue = [];
  return a;
}

// ---------------------------------------------------------------- Persistência
let saveT = null;
function snapshotPlayback() {
  const d = activeDeck();
  if (S.playing) {
    S.acc.listenedAt = LumeLibrary.nextTime(Date.now(),S.acc.listenedAt,S.acc.historyClearedAt);
    // The new timestamp belongs to the audio that is actually playing on this PC.
    delete S.acc.linkResume;
  }
  S.acc.playback = {
    currentTrack: S.cur, queue: S.queue.slice(0, 80), currentIndex: Math.max(0, S.idx),
    currentTime: d && d.getAttribute('src') && isFinite(d.currentTime) ? d.currentTime : (S.resumeAt || 0), isPlaying: S.playing,
    shuffleEnabled: S.shuffle, repeatMode: S.repeat, contextTitle: S.ctx,
  };
}
function persist(now) {
  if (!S.acc) return;
  if (LumeLibrary.capturePrefs(S.acc)) AccountLibrary.soon();
  snapshotPlayback();
  clearTimeout(saveT);
  const send = () => fetch('/api/state', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(S.acc) }).catch(() => {});
  if (now) send(); else saveT = setTimeout(send, 700);
}
window.addEventListener('pagehide', () => {
  if (!S.acc) return;
  snapshotPlayback();
  try { navigator.sendBeacon('/api/state', new Blob([JSON.stringify(S.acc)], { type: 'application/json' })); } catch (_) {}
});

// ---------------------------------------------------------------- Áudio (dois decks + EQ + limitador + FFT + medidor de silêncio pré-volume)
let AC = null, deckA, deckB, gA, gB, preBus, rawAnalyser, rawBuf, master, eqNodes = [], analyser, freq;
let audioSilentRun = 0, audioQuietRun = 0, audioLevelDb = -120, audioTrackId = '', audioIntroDone = false, audioSkipEndFired = false, audioLastSkipAt = 0;
function effectiveMasterGain() {
  if (S.muted) return 0;
  const nightScale = (S.acc && S.acc.preferences && S.acc.preferences.soundProfile === 'Modo Noite') ? 0.72 : 1.0;
  return S.vol * S.vol * nightScale;
}
function resetSilenceMeter(trackId = '') {
  audioSilentRun = 0; audioQuietRun = 0; audioLevelDb = -120;
  audioTrackId = trackId; audioIntroDone = false; audioSkipEndFired = false; audioLastSkipAt = 0;
}
function measureRawAudioLevel(dtSec) {
  if (!rawAnalyser || !rawBuf) return -120;
  let sumSq = 0;
  if (rawAnalyser.getFloatTimeDomainData) {
    rawAnalyser.getFloatTimeDomainData(rawBuf);
    for (let i = 0; i < rawBuf.length; i++) { const v = rawBuf[i]; sumSq += v * v; }
  } else {
    const bytes = new Uint8Array(rawAnalyser.fftSize);
    rawAnalyser.getByteTimeDomainData(bytes);
    for (let i = 0; i < bytes.length; i++) { const v = (bytes[i] - 128) / 128; sumSq += v * v; }
  }
  const meanSq = sumSq / rawBuf.length;
  const db = 10 * Math.log10(Math.max(meanSq, 1e-12));
  audioLevelDb = db;
  if (db < -42.0) audioQuietRun += dtSec; else audioQuietRun = 0;
  if (db < -50.0) audioSilentRun += dtSec; else audioSilentRun = 0;
  return db;
}
function initAudio() {
  if (AC) return;
  AC = new (window.AudioContext || window.webkitAudioContext)();
  deckA = $('#deckA'); deckB = $('#deckB');
  const sA = AC.createMediaElementSource(deckA), sB = AC.createMediaElementSource(deckB);
  gA = AC.createGain(); gB = AC.createGain(); gB.gain.value = 0;
  preBus = AC.createGain(); preBus.gain.value = 1;
  // Medidor pré-volume/pré-EQ: volume baixo ou mudo nunca engana Pular Silêncio nem Transição Inteligente.
  rawAnalyser = AC.createAnalyser(); rawAnalyser.fftSize = 1024;
  rawBuf = new Float32Array(rawAnalyser.fftSize);
  master = AC.createGain(); master.gain.value = effectiveMasterGain();
  const lim = AC.createDynamicsCompressor();
  lim.threshold.value = -1.5; lim.ratio.value = 12; lim.attack.value = 0.003; lim.release.value = 0.15;
  analyser = AC.createAnalyser(); analyser.fftSize = 512; analyser.smoothingTimeConstant = 0.78;
  freq = new Uint8Array(analyser.frequencyBinCount);
  let prev = master;
  eqNodes = EQ_FREQS.map((f, i) => {
    const b = AC.createBiquadFilter();
    b.type = i === 0 ? 'lowshelf' : (i === 4 ? 'highshelf' : 'peaking');
    b.frequency.value = f; b.Q.value = 1.1; b.gain.value = 0;
    prev.connect(b); prev = b; return b;
  });
  sA.connect(gA); sB.connect(gB); gA.connect(preBus); gB.connect(preBus);
  preBus.connect(rawAnalyser);
  preBus.connect(master);
  prev.connect(lim); lim.connect(analyser); analyser.connect(AC.destination);
  applyEQ();
}
const activeDeck = () => S.deck === 'A' ? (deckA || $('#deckA')) : (deckB || $('#deckB'));
const standbyDeck = () => S.deck === 'A' ? deckB : deckA;
const activeGain = () => S.deck === 'A' ? gA : gB;
const standbyGain = () => S.deck === 'A' ? gB : gA;
function applyEQ() {
  const g = S.acc ? S.acc.preferences.customEQGains : [0, 0, 0, 0, 0];
  eqNodes.forEach((n, i) => { n.gain.value = g[i] || 0; });
  if (master && AC) master.gain.setTargetAtTime(effectiveMasterGain(), AC.currentTime, 0.03);
  const sub = $('#setEqProfileSub');
  if (sub && S.acc) sub.textContent = 'Perfil atual: ' + (S.acc.preferences.soundProfile || 'Natural');
}
function toggleMute() { S.muted = !S.muted; setVolume(S.vol, true); }
function setVolume(v, keepMute = false) {
  S.vol = clamp(v, 0, 1); LS.set('vol', S.vol);
  if (!keepMute && S.vol > 0) S.muted = false;
  if (master) master.gain.setTargetAtTime(effectiveMasterGain(), AC.currentTime, 0.02);
  else {
    const nightScale = (S.acc && S.acc.preferences && S.acc.preferences.soundProfile === 'Modo Noite') ? 0.72 : 1.0;
    $('#deckA').volume = $('#deckB').volume = S.muted ? 0 : S.vol * nightScale;
  }
  paintVolume();
}
function streamURL(t, retry = false) {
  const p = new URLSearchParams();
  if (t.id) p.set('id', t.id);
  if (t.videoId) p.set('videoId', t.videoId);
  if (t.title) p.set('title', t.title);
  if (t.artist) p.set('artist', t.artist);
  const audio=activeDeck();
  const opus=audio.canPlayType('audio/webm; codecs="opus"');
  if (opus && (!audio.canPlayType('audio/mp4; codecs="mp4a.40.2"') || (retry && S.tryOpus))) p.set('fmt','webm');
  if (retry) { p.set('retry' , '1'); p.set('_', String(Date.now())); }
  return '/api/stream?' + p.toString();
}

// Uma geração por abertura. Recarrega a mesma faixa uma vez e nunca consome a fila em caso de erro.
let loadTimer, mixTimer;
function endMix() {
  clearTimeout(mixTimer);
  if (!S.xfading) return;
  S.xfading = false;
  standbyDeck().pause();
  for (const [node, v] of [[activeGain(), 1], [standbyGain(), 0]]) {
    node.gain.cancelScheduledValues(0);
    node.gain.setValueAtTime(v, AC.currentTime);
  }
}
function playbackNotice(msg='') {
  const notice=$('#playNotice');
  notice.textContent=msg; notice.title=msg; notice.hidden=!msg;
  $('#plArtist').hidden=!!msg;
}
function watchStart(el,gen){
  clearTimeout(loadTimer);
  const at=el.currentTime;
  loadTimer=setTimeout(()=>{
    if(gen!==S.playGen||el!==activeDeck()||!S.wantPlay||el.ended)return;
    if(el.currentTime<=at+.05||el.readyState<2) return recover(el,gen);
    if(!isLive(S.cur) && S.cur.sourceService!=='Podcast') watchStart(el,gen);
  },12000);
}
function recover(el, gen, blocked = false) {
  if (!S.cur || el !== activeDeck() || gen !== S.playGen || !S.wantPlay) return;
  clearTimeout(loadTimer);
  endMix();
  const pos = el.currentTime || S.resumeAt || 0;
  if (!blocked && S.retryCount < 2 && !isLive(S.cur) && S.cur.sourceService !== 'Podcast') {
    S.tryOpus=!!el.error && [3,4].includes(el.error.code);
    return playCurrent(pos,true,true);
  }
  S.playGen++;
  S.wantPlay = S.playing = false;
  S.resumeAt = pos;
  el.pause(); el.removeAttribute('src'); el.load();
  paintPlayState();
  playbackNotice(blocked ? 'Clique em ▶ para liberar o áudio' : 'Sem áudio · ▶ para tentar de novo');
}
async function startDeck(el, gen) {
  S.wantPlay = true; S.waitingForProgress=false;
  watchStart(el, gen);
  try {
    await el.play();
    if (gen === S.playGen && S.wantPlay && el === activeDeck()) { S.playing = true; paintPlayState(); }
  } catch (err) {
    if (gen===S.playGen && S.wantPlay && el===activeDeck() && err.name!=='AbortError') recover(el, gen, err.name === 'NotAllowedError');
  }
}
async function playCurrent(seekTo = 0, autoplay = true, retry = false) {
  const t = S.queue[S.idx];
  if (!t) return;
  clearTimeout(loadTimer); endMix(); S.wantPlay = autoplay; S.resumeAt = seekTo; S.mixFailed = false;
  S.playGen = (S.playGen || 0) + 1;
  const gen = S.playGen;
  S.retryCount = retry ? (S.retryCount || 0) + 1 : 0;
  if(!retry) S.tryOpus=false;
  playbackNotice(retry?'Reconectando…':'');
  initAudio();
  if (AC.state === 'suspended') AC.resume().catch(() => {});
  S.cur = t; S.xfading = false; S.prewarmId = null; S.listened = 0; S.counted = false;
  const a = activeDeck(), b = standbyDeck();
  b.pause(); b.removeAttribute('src'); try { b.load(); } catch (_) {}
  activeGain().gain.cancelScheduledValues(AC.currentTime); activeGain().gain.setValueAtTime(1, AC.currentTime);
  standbyGain().gain.cancelScheduledValues(AC.currentTime); standbyGain().gain.setValueAtTime(0, AC.currentTime);
  a.preload = "auto"; a.src = streamURL(t, retry);
  a.playbackRate = S.rpm45 ? 1.15 : 1;
  if (seekTo > 1) a.addEventListener('loadedmetadata', () => { if (gen === S.playGen && isFinite(a.duration) && seekTo < a.duration - 2) a.currentTime = seekTo; }, { once: true });
  S.acc.tracksById[t.id] = t;
  onTrackChanged();
  if (autoplay) await startDeck(a, gen);
  else { S.playing = false; a.load(); }
  persist();
}
function playList(list, i = 0, ctx = '', seekTo = 0) {
  if (!list || !list.length) return;
  const chosen = list[clamp(i,0,list.length-1)];
  if(blockedSong(chosen) && list.length===1) { toast('Artista bloqueado','close'); return; }
  if(list.every(blockedSong)) {toast('Artista bloqueado','close');return;}
  S.queue = list.filter(t=>!blockedSong(t));
  S.orig = null; S.idx = Math.max(0,S.queue.indexOf(chosen)); S.styleAnchor = S.queue[S.queue.length-1]; S.ctx = ctx || S.ctx;
  if (S.shuffle) applyShuffle(true);
  playCurrent(seekTo);
}
function playOne(t, ctx) { if(blockedSong(t)) return toast("Artista bloqueado","close"); const pos = S.acc.linkResume?.currentTrack?.id === t.id ? S.acc.linkResume.currentTime : 0; delete S.acc.linkResume; playList([t], 0, ctx || 'Rádio de ' + mainArtist(t.artist), pos > 2 && (!t.duration || pos < t.duration-5) ? pos : 0); extendRadio(true); }
function togglePlay() {
  if (!S.cur) { const r = tracksOf(S.acc.recentIds); if (r.length) playList(r, 0, 'Recentes'); return; }
  initAudio();
  const d = activeDeck();
  if (!d.getAttribute('src')) { const at = S.resumeAt || 0; S.resumeAt = 0; playCurrent(at); return; }
  if (d.paused) { AC.resume().catch(() => {}); startDeck(d, S.playGen); }
  else { clearTimeout(loadTimer); endMix(); S.wantPlay = false; d.pause(); S.playing = false; }
  paintPlayState(); persist();
}
async function next(manual = true) {
  if (!S.queue.length) return;
  if (S.idx + 1 < S.queue.length) { S.idx++; return playCurrent(); }
  if (S.repeat === 'all') { S.idx = 0; return playCurrent(); }
  const gen = S.playGen; const added = await extendRadio(false); if (gen !== S.playGen) return;
  if (added) { S.idx++; return playCurrent(); }
  if (manual) toast('Fim da fila', 'queue');
  S.playing = false; paintPlayState();
}
function prev() {
  const d = activeDeck();
  if (d && d.currentTime > 3) { d.currentTime = 0; return; }
  if (S.idx > 0) { S.idx--; playCurrent(); } else if (d) d.currentTime = 0;
}
function applyShuffle(on) {
  if (on) {
    S.orig = S.queue.slice();
    const head = S.queue.slice(0, S.idx + 1), rest = shuffleArr(S.queue.slice(S.idx + 1));
    S.queue = head.concat(rest);
  } else if (S.orig) {
    const curId = S.cur && S.cur.id;
    const seen = new Set(S.queue.map(t => t.id));
    S.queue = S.orig.filter(t => seen.has(t.id)).concat(S.queue.filter(t => !S.orig.some(o => o.id === t.id)));
    S.idx = Math.max(0, S.queue.findIndex(t => t.id === curId));
    S.orig = null;
  }
}
function toggleShuffle() { S.shuffle = !S.shuffle; applyShuffle(S.shuffle); paintModes(); renderSidePanel(); toast(S.shuffle ? 'Aleatório ligado' : 'Aleatório desligado', 'shuffle'); persist(); }
function cycleRepeat() { S.repeat = S.repeat === 'off' ? 'all' : (S.repeat === 'all' ? 'one' : 'off'); paintModes(); toast(S.repeat === 'off' ? 'Repetir desligado' : S.repeat === 'all' ? 'Repetindo a fila' : 'Repetindo esta música', 'repeat'); persist(); }
function playNextInQueue(t, remote=false) {
  if (!t || isLive(t) || (remote && isLive(S.cur)) || t.id===S.cur?.id) return;
  if (blockedSong(t)) { if(!remote) toast('Artista bloqueado','close'); return; }
  if (!remote) recordAction(t);
  if (!S.cur) {
    if(!remote) return playOne(t);
    S.cur=t; S.queue=[t]; S.idx=0; S.resumeAt=0; onTrackChanged();
  } else {
    const past=S.queue.slice(0,S.idx).filter(x=>x.id!==t.id);
    S.queue=past.concat([S.cur,t],S.queue.slice(S.idx+1).filter(x=>x.id!==t.id));
    S.idx=past.length;
    if (S.orig && !S.orig.some(x=>x.id===t.id)) S.orig.push(t);
  }
  S.prewarmId=null;
  if(!remote) toast('Toca em seguida: '+t.title,'queue');
  renderSidePanel();persist();
}

function actionID() { return Array.from(crypto.getRandomValues(new Uint8Array(16)),v=>v.toString(16).padStart(2,'0')).join(''); }
function outbox(){
  if(!S.acc.actions) S.acc.actions={source:actionID(),cursor:0,pending:[]};
  return S.acc.actions;
}
function recordAction(t,pl) {
  if(!hasAccess(S.acc)||!S.acc.access.isLifetime||isLive(t)||t.sourceService==='Aparelho'||t.id.startsWith('device_')) return;
  const box=outbox();
  box.pending.push({id:actionID(),at:pl?.updatedAt||Date.now(),source:box.source,track:t,playlistId:pl?.id,playlistName:pl?.name});
  persist(true); syncActions();
}
let pollingActions=false;
async function syncActions() {
  if(pollingActions || !hasAccess(S.acc) || !S.acc.access.isLifetime || LS.get('offlineMode',false))return;
  pollingActions=true;
  try {
    const account=S.acc,box=outbox();
    for(let i=0;i<10;i++){
      const action=box.pending[0];
      const res=await fetch('/api/track-actions',{method:'POST',headers:{'Content-Type':'application/json'},
        body:JSON.stringify({profile:account.access.deviceId||'',action,cursor:box.cursor})});
      if(!res.ok){
        if(res.status===400 && action && account===S.acc){box.pending.shift();persist()}
        return;
      }
      const {events}=await res.json();
      if(account!==S.acc || !Array.isArray(events))return;
      let changed=false;
      for(const e of events) {
        const t=e.track;
        if(e.source!==box.source && !isLive(t)) {
          if(!e.playlistId) playNextInQueue(t,true);
          else if(LumeLibrary.receiveAddition(account,e)) changed=true;
        }
        box.cursor=e.seq;
      }
      if(action)box.pending.shift();
      if (changed) {LumeLibrary.reconcile(account);AccountLibrary.soon();renderSidePlaylists();if(['library','playlist'].includes(route().v))render(false)}
      if(action||events.length)persist(true);
      if(!box.pending.length && events.length<50)return;
    }
  }catch(_){ /* Pending changes survive offline playback. */ }
  finally { pollingActions=false; }
}

function swipeAction(t,dx,e){
  if(!t||isLive(t))return;
  if(dx>0) playNextInQueue(t); else playlistPicker(t,e.clientX,e.clientY);
}
function swipeHint(row,x) {
  row.style.transform='translateX('+clamp(x,-114,114)+'px)';
  row.classList.toggle('swipe-right',x>0);row.classList.toggle('swipe-left',x<0);
  row.classList.toggle('swipe-ready',Math.abs(x)>=64);
}
let songDrag=null, suppressSong=null;
document.addEventListener('pointerdown',e=>{
  const row=e.target.closest('.trow,.card[data-i],.qrow.now');
  if(!row||e.button!==0||!e.isPrimary||e.target.closest('.tr-acts,[data-artist]'))return;
  const list=LISTS[row.closest('[data-list]')?.dataset.list];
  const t=row.matches('.qrow.now')?S.cur:rowTrack(row);
  if(!t || (list?.o?.onClick && !isLive(t)))return;
  songDrag={row,t,x:e.clientX,y:e.clientY,p:e.pointerId};
},true);
document.addEventListener('dragstart',e=>{if(songDrag)e.preventDefault()},true);
document.addEventListener('pointermove',e=>{
  const d=songDrag;if(!d||e.pointerId!==d.p)return;
  const x=e.clientX-d.x,y=e.clientY-d.y;
  if(!d.active){
    if(Math.abs(y)>8 && Math.abs(y)>=Math.abs(x)){songDrag=null;return}
    if(Math.abs(x)<10||Math.abs(x)<Math.abs(y)*1.4||!d.row.isConnected)return;
    d.active=true;d.row.setPointerCapture(d.p);
  }
  e.preventDefault();if(!isLive(d.t))swipeHint(d.row,x);
},true);
function finishSongSwipe(e){
  const d=songDrag;
  if(!d||d.p!==e.pointerId||e.type==='lostpointercapture'&&e.target!==d.row)return;
  songDrag=null;if(!d.active)return;
  swipeHint(d.row,0);d.row.style.transform='';
  suppressSong={row:d.row,until:Date.now()+360};
  const dx=e.clientX-d.x;
  if(d.row.isConnected && e.type==='pointerup' && Math.abs(dx)>=64)swipeAction(d.t,dx,e);
}
for(const ev of ['pointerup','pointercancel','lostpointercapture'])document.addEventListener(ev,finishSongSwipe,true);
document.addEventListener('click',e=>{
  if(suppressSong&&Date.now()<suppressSong.until&&suppressSong.row.contains(e.target)){
    e.preventDefault();e.stopImmediatePropagation();suppressSong=null;
  }
},true);
function addToQueue(t) {
  if(blockedSong(t)) return toast("Artista bloqueado","close");
  if (!S.cur) return playOne(t);
  S.queue.push(t); if (S.orig) S.orig.push(t);
  toast('Adicionada à fila', 'queue'); renderSidePanel(); persist();
}

// Rádio inteligente: quando a fila acaba, continua com músicas parecidas que você ainda não ouviu na sequência
let radioBusy = false;
async function extendRadio(silent) {
  if (!LS.get("autoRadio",true)) return false;
  const seed = S.styleAnchor || S.cur || S.queue[S.queue.length - 1];
  if (!seed || radioBusy || isLive(seed) || seed.sourceService === 'Podcast') return false;
  radioBusy = true; const gen = S.playGen;
  try {
    const art = mainArtist(seed.artist);
    const have = new Set(S.queue.map(fpOf));
    // 1) Co-escuta por faixa (YouTube Music RDAMVM) + trava de gênero e sub-ritmo no servidor.
    let matches = [];
    const radioReq = await fetch('/api/radio', {method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({seed,exclude:Array.from(have)})}).catch(()=>null);
    if (radioReq && radioReq.ok) {
      const got = await radioReq.json().catch(()=>[]);
      if (Array.isArray(got)) matches = got;
    }
    if (gen !== S.playGen) return false;
    // 2) Complemento por busca do artista só se a co-escuta por faixa trouxe poucas opções.
    if (matches.length < 6) {
      const [a, b] = await Promise.all([
        getJSON('/api/search?q=' + encodeURIComponent(art), []),
        getJSON('/api/search?q=' + encodeURIComponent(art + ' mix parecidas'), []),
      ]);
      if (gen !== S.playGen) return false;
      const pool = [];
      matches.forEach(t => have.add(fpOf(t)));
      [].concat(a || [], b || []).forEach(t => { const f = fpOf(t); if (t && t.title && !have.has(f)) { have.add(f); pool.push(t); } });
      if (pool.length) {
        const request = await fetch('/api/continuation', {method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({seed,pool:shuffleArr(pool),coherent:true})}).catch(()=>null);
        if (request && request.ok) {
          const extra = await request.json().catch(()=>[]);
          if (Array.isArray(extra)) matches = matches.concat(extra);
        }
      }
    }
    if (gen !== S.playGen || !Array.isArray(matches)) return false;
    const seen = new Set(S.queue.map(fpOf));
    const fresh = [];
    for (const t of matches) {
      const f = fpOf(t);
      if (!t || !t.title || blockedSong(t) || seen.has(f)) continue;
      seen.add(f);
      fresh.push(t);
      if (fresh.length >= 15) break;
    }
    if (!fresh.length) return false;
    S.queue = S.queue.concat(fresh);
    if (S.orig) S.orig = S.orig.concat(fresh);
    renderSidePanel();
    if (!silent) toast('Rádio inteligente: mais de ' + art, 'radio');
    return true;
  } finally { radioBusy = false; }
}

// Seamless Mix: crossfade de potência constante entre os dois decks (com suporte a repetir fila)
function nextCrossfadeIndex() {
  if (S.idx + 1 < S.queue.length) return S.idx + 1;
  if (S.repeat === 'all' && S.queue.length > 1) return 0;
  return -1;
}
function prewarm() {
  const ni = nextCrossfadeIndex();
  const n = ni >= 0 ? S.queue[ni] : null;
  if (!n || S.prewarmId === n.id || isLive(n) || n.sourceService === 'Podcast') return;
  S.prewarmId = n.id;
  const s = standbyDeck(); s.src = streamURL(n); try { s.load(); } catch (_) {}
}
async function crossfade(dur) {
  const ni = nextCrossfadeIndex();
  const n = ni >= 0 ? S.queue[ni] : null;
  if (!n) return;
  if (S.mixFailed || isLive(n) || n.sourceService === 'Podcast' || standbyDeck().readyState < 3 || S.prewarmId !== n.id) return;
  const gen = S.playGen;
  S.xfading = true;
  const out = activeDeck(), inn = standbyDeck(), og = activeGain(), ig = standbyGain();
  if (S.prewarmId !== n.id) inn.src = streamURL(n);
  inn.playbackRate = S.rpm45 ? 1.15 : 1;
  const t0 = AC.currentTime;
  ig.gain.cancelScheduledValues(t0); og.gain.cancelScheduledValues(t0);
  ig.gain.setValueAtTime(0.0001, t0);
  try { await inn.play(); } catch (_) {
    if (gen === S.playGen && S.xfading) { S.mixFailed = true; endMix(); }
    return;
  }
  if (gen !== S.playGen || !S.xfading) return;
  if (!S.wantPlay || nextCrossfadeIndex() !== ni || S.queue[ni] !== n || out.ended) { endMix(); return; }
  dur = Math.max(0.1, Math.min(dur, (out.duration - out.currentTime) / out.playbackRate));
  const mixGen = ++S.playGen;
  S.retryCount = 0; S.resumeAt = 0; clearTimeout(loadTimer);
  const steps = 32, now = AC.currentTime;
  const curveOut = new Float32Array(steps), curveIn = new Float32Array(steps);
  for (let i = 0; i < steps; i++) { const p = i / (steps - 1); curveOut[i] = Math.cos(p * Math.PI / 2); curveIn[i] = Math.sin(p * Math.PI / 2); }
  try { og.gain.setValueCurveAtTime(curveOut, now, dur); ig.gain.setValueCurveAtTime(curveIn, now, dur); } catch (_) { og.gain.linearRampToValueAtTime(0, now + dur); ig.gain.linearRampToValueAtTime(1, now + dur); }
  S.deck = S.deck === 'A' ? 'B' : 'A';
  S.idx = ni; S.cur = n; S.listened = 0; S.counted = false; S.prewarmId = null;
  resetSilenceMeter(n.id);
  onTrackChanged();
  mixTimer = setTimeout(() => { if (S.playGen !== mixGen) return; endMix(); out.removeAttribute('src'); }, dur * 1000 + 120);
  persist();
}

// Relógio de escuta (conta recentes só depois de 30 s) + Transição Inteligente + Pular Silêncio real (pré-volume)
let listenTickCount = 0;
setInterval(() => {
  if (!S.cur || !S.acc) return;
  const d = activeDeck();
  const playingNow = !!(S.playing && d && !d.paused && d.readyState >= 2);
  if (S.cur.id !== audioTrackId) resetSilenceMeter(S.cur.id);
  if (playingNow) {
    S.listened += 0.1;
    S.acc.totalListeningSeconds = (S.acc.totalListeningSeconds || 0) + 0.1;
    if (!S.counted && S.listened >= 30) { S.counted = true; recordPlay(S.cur); }
  }
  if (!d || isLive(S.cur) || S.cur.sourceService === 'Podcast') return;
  const dur = isFinite(d.duration) ? d.duration : 0, cur = d.currentTime || 0;
  const raw = S.acc.preferences.crossfadeSeconds, smartXf = raw < 0, xf = smartXf ? 4.5 : raw;
  const skipSilence = !!S.acc.preferences.skipSilence;
  if (playingNow && (smartXf || skipSilence)) {
    measureRawAudioLevel(0.1);
  }
  if (playingNow && skipSilence && !S.xfading && dur >= 30) {
    const nowMs = Date.now();
    // Começo (primeiros 15 s): salta silêncio inicial sem cortar o ataque da primeira nota.
    if (!audioIntroDone) {
      if (cur >= 15 || (audioLevelDb > -48 && cur > 0.25)) {
        audioIntroDone = true;
      } else if (audioSilentRun >= 0.45 && nowMs - audioLastSkipAt > 400) {
        const target = Math.min(cur + 0.5, 14.5, dur - 2);
        if (target > cur + 0.2) {
          audioLastSkipAt = nowMs;
          d.currentTime = target;
          audioSilentRun = 0;
          return;
        }
      }
    }
    // Fim (últimos 20 s): 1,5 s seguidos abaixo de -50 dBFS → próxima faixa (sem mexer em pausas no meio).
    if (!audioSkipEndFired && dur - cur <= 20 && audioSilentRun >= 1.5) {
      audioSkipEndFired = true;
      if (S.repeat === 'one') { resetSilenceMeter(S.cur.id); d.currentTime = 0; d.play().catch(() => {}); }
      else next(false);
      return;
    }
  }
  const hasNext = nextCrossfadeIndex() >= 0;
  if (xf > 0 && playingNow && !S.xfading && S.repeat !== 'one' && dur > xf + 6 && hasNext) {
    const rem = dur - cur;
    if (rem <= (smartXf ? 18 : xf + 12)) prewarm();
    const triggerSmart = smartXf && rem <= 16 && rem > xf && audioQuietRun >= 0.75 && audioLevelDb < -42;
    const triggerWindow = rem <= xf && rem > 0.4;
    if (triggerSmart || triggerWindow) crossfade(Math.min(xf, rem));
  } else if (playingNow && dur > 0 && dur - cur < 20 && !hasNext && S.repeat === 'off' && (listenTickCount++ % 3 === 0)) {
    extendRadio(true);
  }
}, 100);

function recordPlay(t) {
  const a = S.acc;
  a.tracksById[t.id] = t;
  a.listenedAt = LumeLibrary.nextTime(Date.now(),a.listenedAt,a.historyClearedAt); delete a.linkResume; AccountLibrary.soon();
  a.recentIds = [t.id].concat(a.recentIds.filter(x => x !== t.id)).slice(0, 150);
  a.playCounts[t.id] = (a.playCounts[t.id] || 0) + 1;
  const f = fpOf(t);
  if (a.playedFingerprints.indexOf(f) < 0) a.playedFingerprints = [f].concat(a.playedFingerprints).slice(0, 5000);
  persist();
}

// ---------------------------------------------------------------- Biblioteca: curtidas, playlists, downloads
function toggleFav(t, btn) {
  if (!t) return;
  const a = S.acc; a.tracksById[t.id] = t;
  const i = a.favoriteIds.indexOf(t.id);
  if (i >= 0) { a.favoriteIds.splice(i, 1); toast('Removida das curtidas', 'heart'); }
  else { a.favoriteIds.unshift(t.id); toast('Adicionada às curtidas', 'heartf'); }
  if (btn) { btn.classList.remove('pop'); void btn.offsetWidth; btn.classList.add('pop'); }
  LumeLibrary.mark(a,'favorite',t.id,i>=0); AccountLibrary.soon();
  paintFavs(); persist();
}
function paintFavs() {
  const f = isFav(S.cur);
  [['#plFav'], ['#sFav']].forEach(([sel]) => { const b = $(sel); if (!b) return; b.classList.toggle('on', f); b.innerHTML = ic(f ? 'heartf' : 'heart'); });
  $$('.act-fav').forEach(b => { const t = rowTrack(b); if (!t) return; const on = isFav(t); b.classList.toggle('on', on); b.innerHTML = ic(on ? 'heartf' : 'heart'); });
}
function openImportModal() {
  const m = $('#importModal'); if (!m) return;
  $('#impStatus').classList.add('hidden');
  $('#impStatus').textContent = '';
  $('#impRun').disabled = false;
  m.classList.remove('hidden');
  setTimeout(() => $('#impInput')?.focus(), 40);
}
async function runImportPayload(payload) {
  const st = $('#impStatus'), btn = $('#impRun');
  const alsoFav = !!$('#impFav')?.checked;
  const key=LumeLibrary.keyOf(payload.input);
  if(key){
    $('#importModal').classList.add('hidden');
    if(await AccountLibrary.receive(key,alsoFav)) $('#impInput').value='';
    return;
  }
  if(/lumemusic:\/\/playlist|lume-music-painel\.adriano-s-almeida\.chatgpt\.site\/p\//i.test(payload.input)){
    st.textContent='Cole apenas um link de playlist válido do Lume Music.'; st.classList.remove('hidden');return;
  }
  btn.disabled = true;
  st.textContent = 'Importando todas as músicas da playlist… playlists grandes podem levar alguns segundos.';
  st.classList.remove('hidden');
  try {
    const r = await fetch('/api/import', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    const data = await r.json();
    if (!data || !data.ok || !Array.isArray(data.results) || !data.results.length) {
      st.textContent = (data && data.error) || 'Não foi possível importar. Confira o link ou arquivo.';
      btn.disabled = false;
      return;
    }
    let totalTracks = 0, lastPl = null;
    const now = Date.now();
    for (const pack of data.results) {
      if (!pack.tracks || !pack.tracks.length) continue;
      const seen = new Set(), ids = [];
      for (const t of pack.tracks) {
        if (!t || !t.id) continue;
        S.acc.tracksById[t.id] = Object.assign({}, S.acc.tracksById[t.id] || {}, t);
        if (!seen.has(t.id)) { seen.add(t.id); ids.push(t.id); }
        if (alsoFav && S.acc.favoriteIds.indexOf(t.id) < 0) S.acc.favoriteIds.unshift(t.id);
      }
      if (!ids.length) continue;
      const pl = {
        id: 'pl_' + (now + Math.floor(Math.random() * 10000)).toString(36),
        name: (pack.playlistName || 'Playlist Importada').trim().slice(0, 80),
        sourceBadge: pack.sourceBadge || 'Importada',
        artworkURL: pack.artworkURL || '',
        trackIds: ids,
        createdAt: now,
        updatedAt: now,
      };
      if(alsoFav)LumeLibrary.markFavorites(S.acc,ids,now);
      S.acc.playlists.unshift(pl); AccountLibrary.soon();
      lastPl = pl;
      totalTracks += ids.length;
    }
    renderSidePlaylists();
    persist();
    $('#impInput').value = '';
    $('#importModal').classList.add('hidden');
    toast(`${totalTracks} músicas importadas para a sua biblioteca`, 'check');
    if (lastPl) go('playlist', { id: lastPl.id });
    else render(false);
  } catch (_) {
    st.textContent = 'Erro de conexão ao importar. Tente novamente em instantes.';
  } finally {
    btn.disabled = false;
  }
}

async function createPlaylist(withTrack) {
  const name = await dialog({ title: 'Nova playlist', sub: 'Dê um nome para a sua playlist.', input: true, value: '', ok: 'Criar' });
  if (!name) return null;
  const pl = { createdAt: Date.now(), updatedAt: Date.now(), id: 'pl_' + Date.now().toString(36), name: name.trim().slice(0, 60), trackIds: [] };
  S.acc.playlists.unshift(pl);
  if (withTrack) { S.acc.tracksById[withTrack.id] = withTrack; LumeLibrary.editTrack(S.acc,pl,withTrack.id,false); }
  AccountLibrary.soon(); if(withTrack) recordAction(withTrack,pl);
  renderSidePlaylists(); persist();
  toast(withTrack ? `Adicionada a “${pl.name}”` : 'Playlist criada', 'check');
  return pl;
}
function addToPlaylist(pl, t) {
  pl=S.acc.playlists.find(p=>p.id===pl.id);
  if(!pl)return;
  S.acc.tracksById[t.id] = t;
  if (pl.trackIds.indexOf(t.id) >= 0) return toast('Já está em “' + pl.name + '”', 'check');
  LumeLibrary.editTrack(S.acc,pl,t.id,false); AccountLibrary.soon(); recordAction(t,pl); renderSidePlaylists(); persist();
  toast(`Adicionada a “${pl.name}”`, 'check');
}
async function download(t) {
  if (isLive(t)) return toast('Rádio ao vivo não pode ser baixada', 'radio');
  if (S.acc.downloadedIds.indexOf(t.id) >= 0) return toast('Essa já está no computador', 'check');
  toast('Baixando “' + t.title + '”…', 'download');
  const r = await fetch('/api/download', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(t) }).catch(() => null);
  if (r && r.ok) { S.acc.downloadedIds.unshift(t.id); S.acc.tracksById[t.id] = t; persist(); toast('Pronta para ouvir sem internet', 'check'); if (route().v === 'offline') render(); }
  else toast('Não deu para baixar agora. Tente de novo.', 'close');
}

// ---------------------------------------------------------------- Componentes de lista e cartões
const eqbars = '<span class="eqbars"><i></i><i></i><i></i><i></i></span>';
let listSeq = 0;
const LISTS = {};
function trackList(tracks, ctx, o = {}) {
  const key = 'L' + (++listSeq);
  LISTS[key] = { tracks, ctx, o };
  if (!tracks || !tracks.length) return `<div class="empty"><strong>${esc(o.emptyTitle || 'Nada por aqui ainda')}</strong>${esc(o.empty || '')}</div>`;
  const head = o.head === false ? '' : `<div class="tracks-head"><span>#</span><span>${tr("Música")}</span><span class="th-album">${o.albumHead || tr("Álbum")}</span><span></span><span class="th-dur">${ic('clock')}</span></div>`;
  return `<div class="tracks${o.compact ? ' compact' : ''}${o.reasons ? ' has-reasons' : ''}" data-list="${key}">${head}${tracks.map((t, i) => rowHTML(t, i, o)).join('')}</div>`;
}
function rowHTML(t, i, o) {
  const fav = isFav(t), dl = S.acc.downloadedIds.indexOf(t.id) >= 0;
  const reason = o.reasons && o.reasons[i] ? `<div class="tr-reason">${esc(o.reasons[i])}</div>` : '';
  const album = o.albumCol ? o.albumCol(t) : (t.album || '');
  return `<div class="trow${S.cur && S.cur.id === t.id ? ' playing' : ''}" data-i="${i}" data-id="${esc(t.id)}">
    <div class="tr-n"><span class="n">${i + 1}</span>${eqbars}${ic('play')}</div>
    <div class="tr-main"><img class="tr-art" loading="lazy" src="${esc(t.artworkURL || '')}" alt="">
      <div class="tr-text"><div class="tr-title">${esc(t.title)}</div>
      <div class="tr-artist">${dl ? `<span class="dl-dot">${ic('check')}</span>` : ''}${t.isExplicit ? '<span class="tag-explicit">E</span>' : ''}${isLive(t) ? '<span class="live">AO VIVO</span> ' : ''}<a data-artist="${esc(mainArtist(t.artist))}">${esc(t.artist || '')}</a></div>${reason}</div></div>
    <div class="tr-album">${esc(album)}</div>
    <div class="tr-acts"><button class="icon-btn heart act-fav${fav ? ' on' : ''}" title="Curtir">${ic(fav ? 'heartf' : 'heart')}</button><button class="icon-btn act-more" title="Mais opções">${ic('more')}</button></div>
    <div class="tr-dur">${isLive(t) ? '' : (t.duration ? fmt(t.duration) : '')}</div>
  </div>`;
}
function rowTrack(el) {
  const row = el.closest('[data-i]'), list = el.closest('[data-list]');
  if (!row || !list || !LISTS[list.dataset.list]) return null;
  return LISTS[list.dataset.list].tracks[+row.dataset.i];
}
function cardHTML(t, i, o = {}) {
  const sub = o.sub ? o.sub(t) : t.artist;
  return `<button class="card${S.cur && S.cur.id === t.id ? ' playing' : ''}" data-i="${i}" data-id="${esc(t.id || '')}">
    <div class="card-art${o.round ? ' round' : ''}"><img loading="lazy" src="${esc(hiRes(t.artworkURL))}" alt=""><span class="card-play">${ic('play')}</span></div>
    <div class="card-title">${esc(o.title ? o.title(t) : t.title)}</div><div class="card-sub">${esc(sub || '')}</div></button>`;
}
function cards(tracks, ctx, o = {}) {
  const key = 'L' + (++listSeq);
  LISTS[key] = { tracks, ctx, o };
  return `<div class="${o.grid ? 'grid' : 'shelf'}" data-list="${key}" data-cards="1">${tracks.map((t, i) => cardHTML(t, i, o)).join('')}</div>`;
}
function skelCards(n = 8) { return `<div class="shelf">${Array.from({ length: n }, () => '<div class="card"><div class="sk sk-card"></div><div class="sk sk-line"></div><div class="sk sk-line s"></div></div>').join('')}</div>`; }
function skelRows(n = 8) { return Array.from({ length: n }, () => '<div class="sk sk-row"></div>').join(''); }

// Delegação única de cliques nas listas/cartões
document.addEventListener('click', (e) => {
  const artistLink = e.target.closest('[data-artist]');
  if (artistLink && artistLink.dataset.artist) { e.stopPropagation(); go('artist', { name: artistLink.dataset.artist }); return; }
  const listEl = e.target.closest('[data-list]');
  if (!listEl) return;
  const L = LISTS[listEl.dataset.list]; if (!L) return;
  const item = e.target.closest('[data-i]'); if (!item) return;
  const i = +item.dataset.i, t = L.tracks[i];
  if (L.o.onClick) { L.o.onClick(t, i, e); return; }
  if (e.target.closest('.act-fav')) { e.stopPropagation(); toggleFav(t, e.target.closest('.act-fav')); return; }
  if (e.target.closest('.act-more')) { e.stopPropagation(); trackMenu(t, e, L); return; }
  if (S.cur && S.cur.id === t.id && activeDeck().getAttribute('src')) { togglePlay(); return; }
  if (L.o.playQueue) { const qi = L.o.playQueue.findIndex(x => x.id === t.id); playList(L.o.playQueue, qi >= 0 ? qi : 0, L.ctx); }
  else if (L.o.single) playOne(t, L.ctx); else playList(L.tracks, i, L.ctx);
});
document.addEventListener('contextmenu', (e) => {
  const listEl = e.target.closest('[data-list]');
  if (e.target.closest('input')) return;
  e.preventDefault();
  if (!listEl) return;
  const L = LISTS[listEl.dataset.list]; const item = e.target.closest('[data-i]');
  if (!L || !item || L.o.onClick) return;
  trackMenu(L.tracks[+item.dataset.i], e, L);
});

// ---------------------------------------------------------------- Menu de contexto
function openMenu(items, x, y, anchor) {
  const m = $('#ctx');
  if (anchor && anchor.getBoundingClientRect) { const ar = anchor.getBoundingClientRect(); x = ar.left; y = ar.bottom + 6; }
  else if (!x && !y && document.activeElement && document.activeElement !== document.body) { const ar = document.activeElement.getBoundingClientRect(); x = ar.left; y = ar.bottom + 6; }
  m.innerHTML = items.map((it, i) => it === '-' ? '<div class="ctx-sep"></div>' : it.label && it.header ? `<div class="ctx-label">${esc(it.label)}</div>` :
    `<button class="ctx-item${it.danger ? ' danger' : ''}" data-k="${i}">${ic(it.icon || 'right')}<span class="ellipsis">${esc(it.label)}</span></button>`).join('');
  m.classList.remove('hidden');
  m.scrollTop=0;
  const r = m.getBoundingClientRect();
  const W = window.innerWidth, H = window.innerHeight;
  m.style.left = clamp(x, 8, W - r.width - 8) + 'px';
  m.style.top = (y + r.height > H - 8 ? Math.max(8, y - r.height) : y) + 'px';
  m.onclick = (e) => { const b = e.target.closest('[data-k]'); if (!b) return; const it = items[+b.dataset.k]; closeMenu(); it.run && it.run(); };
}
function closeMenu() { $('#ctx').classList.add('hidden'); }
document.addEventListener('mousedown', (e) => { if (!e.target.closest('#ctx')) closeMenu(); });
window.addEventListener('blur', closeMenu);
function trackMenu(t, e, L) {
  const items = [
    { label: 'Tocar agora', icon: 'play', run: () => playOne(t, L ? L.ctx : '') },
    { label: 'Tocar em seguida', icon: 'next', run: () => playNextInQueue(t) },
    { label: 'Adicionar à fila', icon: 'queue', run: () => addToQueue(t) },
    '-',
    { label: isFav(t) ? 'Remover das curtidas' : 'Curtir', icon: isFav(t) ? 'heartf' : 'heart', run: () => toggleFav(t) },
    { label: 'Adicionar à playlist…', icon: 'plus', run: () => playlistPicker(t, e.clientX, e.clientY) },
  ];
  if (!isLive(t)) items.push({ label: 'Baixar no computador', icon: 'download', run: () => download(t) });
  items.push('-', { label: 'Ir para o artista', icon: 'artist', run: () => go('artist', { name: mainArtist(t.artist) }) });
  if (!isLive(t)) items.push({ label: 'Rádio desta música', icon: 'radio', run: () => playOne(t, 'Rádio de ' + t.title) });
  if (L && L.o.playlistId) items.push('-', { label: 'Remover desta playlist', icon: 'trash', danger: true, run: () => removeFromPlaylist(L.o.playlistId, t) });
  if (L && L.o.downloads) items.push('-', { label: 'Remover das baixadas', icon: 'trash', danger: true, run: () => { S.acc.downloadedIds = S.acc.downloadedIds.filter(x => x !== t.id); persist(); render(); } });
  openMenu(items, e.clientX, e.clientY, e.type === 'click' && e.target.closest ? e.target.closest('.act-more') : null);
}
function playlistPicker(t, x, y) {
  const pls = S.acc.playlists;
  const items = [{ header: true, label: 'Adicionar a…' }, { label: 'Nova playlist', icon: 'plus', run: () => createPlaylist(t) }];
  if (pls.length) items.push('-');
  pls.forEach(p => items.push({ label: p.name, icon: 'library', run: () => addToPlaylist(p, t) }));
  openMenu(items, x, y);
}
function removeFromPlaylist(plId, t) {
  const pl = S.acc.playlists.find(p => p.id === plId); if (!pl) return;
  LumeLibrary.editTrack(S.acc,pl,t.id,true); AccountLibrary.soon(); persist(); renderSidePlaylists(); render(); toast('Removida da playlist', 'trash');
}

// ---------------------------------------------------------------- Diálogo e avisos
function dialog(o) {
  return new Promise(res => {
    const d = $('#dlg'), inp = $('#dlgInput');
    $('#dlgTitle').textContent = o.title || ''; $('#dlgSub').textContent = o.sub || '';
    inp.readOnly=!!o.readOnly; inp.classList.toggle('hidden', !o.input); inp.value = o.value || '';
    const ok = $('#dlgOk'); ok.textContent = o.ok || 'Salvar';
    ok.className = 'btn ' + (o.danger ? 'btn-danger' : 'btn-prism');
    d.classList.remove('hidden');
    if (o.input) setTimeout(() => { inp.focus(); inp.select(); }, 30);
    const done = (v) => { d.classList.add('hidden'); ok.onclick = null; $('#dlgCancel').onclick = null; inp.onkeydown = null; d.onclick = null; res(v); };
    ok.onclick = () => { if (o.input) { const v = inp.value.trim(); if (!v) { inp.focus(); return; } done(v); } else done(true); };
    $('#dlgCancel').onclick = () => done(null);
    inp.onkeydown = (e) => { if (e.key === 'Enter') ok.onclick(); if (e.key === 'Escape') done(null); };
    d.onclick = (e) => { if (e.target === d) done(null); };
  });
}
function toast(msg, icon = 'check') {
  const box = $('#toasts');
  const el = document.createElement('div');
  el.className = 'toast';
  el.innerHTML = `<span class="toast-ic">${ic(icon)}</span><span>${esc(msg)}</span>`;
  box.appendChild(el);
  while (box.children.length > 1) box.firstChild.remove();
  setTimeout(() => { el.classList.add('out'); setTimeout(() => el.remove(), 260); }, 2600);
}

// ---------------------------------------------------------------- Roteador
const H = { stack: [], i: -1 };
let renderTok = 0, discoveryTimer, refreshAt = 0;
function renewDiscovery() {
  if (!refreshAt || document.hidden || Date.now()<refreshAt) return;
  route().y=$('#scroller').scrollTop;
  render(false);
}
document.addEventListener('visibilitychange',renewDiscovery);
const route = () => H.stack[H.i] || { v: 'home', p: {} };
function go(v, p = {}, replace = false) {
  const r = { v, p, y: 0 };
  const curr = H.stack[H.i];
  if (curr) curr.y = $('#scroller').scrollTop;
  if (replace && curr) H.stack[H.i] = r; else { H.stack = H.stack.slice(0, H.i + 1); H.stack.push(r); H.i = H.stack.length - 1; }
  render(true);
}
function back() { if (H.i > 0) { H.stack[H.i].y = $('#scroller').scrollTop; H.i--; render(false); } }
function fwd() { if (H.i < H.stack.length - 1) { H.stack[H.i].y = $('#scroller').scrollTop; H.i++; render(false); } }
const NAV_OF = { catalog: 'search', genre: 'explore', chart: 'explore', mix: 'explore', playlist: 'library', album: 'library', artist: 'search', podcast: 'podcasts' };
async function render(fresh = true) {
  const r = route(), tok = ++renderTok;
  clearTimeout(discoveryTimer);
  const interval = ['chart','explore'].includes(r.v) ? 1200000 : ['genre','mix'].includes(r.v) ? 3600000 : 0;
  refreshAt = interval ? Date.now()+interval+15000 : 0;
  if (interval) discoveryTimer = setTimeout(renewDiscovery,interval+15100);
  const view = $('#view');
  closeMenu();
  $('#btnBack').disabled = H.i <= 0; $('#btnFwd').disabled = H.i >= H.stack.length - 1;
  const navV = NAV_OF[r.v] || r.v;
  $$('.nav-item').forEach(b => b.classList.toggle('on', b.dataset.view === navV));
  moveNavIndicator();
  $$('.pl-link').forEach(b => b.classList.toggle('on', r.v === 'playlist' && b.dataset.pl === r.p.id));
  renderSearchFilters(r);
  for (const k in LISTS) delete LISTS[k];
  view.classList.remove('enter'); void view.offsetWidth; view.classList.add('enter');
  const fn = VIEWS[r.v] || VIEWS.home;
  const ctx = { tok, alive: () => tok === renderTok };
  try { await fn(view, r.p, ctx); } catch (err) { console.error(err); if (ctx.alive()) view.innerHTML = `<div class="empty"><strong>Algo não carregou</strong>Confira a internet e tente de novo.</div>`; }
  if (!ctx.alive()) return;
  $('#scroller').scrollTop = fresh ? 0 : (r.y || 0);
  paintFavs();
}
function moveNavIndicator() {
  const on = $('.nav-item.on'), ind = $('#navIndicator');
  if (!on) { ind.style.opacity = 0; return; }
  ind.style.opacity = 1; ind.style.height = on.offsetHeight + 'px';
  ind.style.transform = `translateY(${on.offsetTop}px)`;
}

// ---------------------------------------------------------------- Telas
const VIEWS = {};
const greet = () => { const h = new Date().getHours(); return h < 5 ? 'Boa madrugada' : h < 12 ? 'Bom dia' : h < 18 ? 'Boa tarde' : 'Boa noite'; };
const region = () => LocaleUI.country;
const countryName = LocaleUI.name;
async function chart(cc) {
  const key='chart_'+cc;
  const old=S.cache[key];
  if (!old || Date.now()-old.at >= 1200000) {
    const r=await getJSON('/api/charts?country='+encodeURIComponent(cc),null);
    if(r && r.tracks && r.tracks.length) S.cache[key]={at:Date.now(),tracks:r.tracks};
  }
  return (S.cache[key] ? S.cache[key].tracks : []).filter(t=>!blockedSong(t));
}
async function dna(filter, seed, style, skip=[]) {
  const qs = style ? `style=${encodeURIComponent(style)}&seed=${seed}` : `filter=${encodeURIComponent(filter)}&seed=${seed}`;
  const k = 'dna_' + region() + '_' + Math.floor(Date.now()/3600000) + '_' + (style ? 'st_' + style : filter) + '_' + seed;
  const excluded=new Set([...skip,...S.acc.recentIds,S.cur?.id]);
  const played=new Set(S.acc.playedFingerprints);
  const fresh=x=>x.track && !excluded.has(x.track.id) && !S.acc.playCounts[x.track.id] && !played.has(fpOf(x.track)) && !blockedSong(x.track);
  if (!S.cache[k] || S.cache[k].filter(fresh).length<12 || skip.length) {
    const omit=skip.map(id=>'&skip='+encodeURIComponent(id)).join('');
    S.cache[k]=await getJSON(`/api/dna?${qs}${omit}`, []) || [];
  }
  return S.cache[k].filter(fresh).map(x=>LocaleUI.code==='pt-BR'?x:{...x,reason:tr('Inéditas · {0}',mainArtist(x.track.artist))});
}
function artistArt(name) {
  const custom=customArt("artist:"+artistKey(name)); if(custom)return custom;
  const n = normText(name);
  const t = Object.values(S.acc.tracksById).find(x => normText(mainArtist(x.artist)) === n && x.artworkURL);
  return t ? t.artworkURL : '';
}
function secHead(title, sub, link) {
  return `<div class="sec-head"><div style="min-width:0"><h2 class="sec-title">${esc(title)}</h2>${sub ? `<div class="sec-sub">${esc(sub)}</div>` : ''}</div>${link ? `<button class="sec-link" data-go='${esc(JSON.stringify(link))}'>${esc(tr('Ver tudo'))}</button>` : ''}</div>`;
}
document.addEventListener('click', (e) => { const g = e.target.closest('[data-go]'); if (!g) return; try { const l = JSON.parse(g.dataset.go); go(l[0], l[1] || {}); } catch (_) {} });

VIEWS.home = async (el, p, c) => {
  const a = S.acc, recents = tracksOf(a.recentIds), favs = tracksOf(a.favoriteIds);
  // Offer the most recent listening position without disturbing the local player.
  const resume = !S.playing && a.linkResume?.currentTrack && !blockedSong(a.linkResume.currentTrack)
    ? a.linkResume.currentTrack : null;
  const heroT = resume || S.cur || (a.playback && a.playback.currentTrack) || recents[0];
  const reg = region();
  const quick = [];
  quick.push({ title: 'Músicas curtidas', sub: `${favs.length} músicas`, icon: 'heartf', go: ['library', { tab: 'favs' }] });
  quick.push({ title: forYouLabel(), sub: 'Inéditas na sua conta', icon: 'spark', go: ['foryou'] });
  a.playlists.slice(0, 4).forEach(pl => { const ts = tracksOf(pl.trackIds); quick.push({ title: pl.name, sub: `${ts.length} músicas`, img: customArt("playlist:"+pl.id) || (ts[0] && ts[0].artworkURL) || pl.artworkURL, go: ['playlist', { id: pl.id }] }); });
  recents.slice(0, Math.max(0, 6 - quick.length)).forEach(t => quick.push({ title: t.title, sub: t.artist, img: t.artworkURL || PH, track: t }));

  el.innerHTML = `
    <div class="hero-greet">${greet()}${firstName() ? ', ' + esc(firstName()) : ''}</div>
    ${heroT ? `<section class="hero" id="homeHero">
      <div class="hero-bg" style="background-image:url('${esc(hiRes(heroT.artworkURL))}')"></div><div class="hero-veil"></div>
      <img class="hero-art" src="${esc(hiRes(heroT.artworkURL))}" alt="">
      <div style="min-width:0">
        <div class="hero-kicker">${S.cur && S.playing ? eqbars.replace('eqbars', 'eqbars show') + ' Tocando agora' : 'Continuar de onde parou'}</div>
        <div class="hero-title">${esc(heroT.title)}</div>
        <div class="hero-sub">${esc(heroT.artist)}${!resume && S.ctx ? ' · ' + esc(S.ctx) : ''}</div>
        <div class="hero-actions">
          <button class="btn btn-prism" id="heroPlay">${ic(S.cur && S.playing ? 'pause' : 'play')}${S.cur && S.playing ? 'Pausar' : 'Continuar'}</button>
          <button class="btn btn-ghost" id="heroStage">${ic('disc')}Tocando agora</button>
          <button class="btn btn-ghost" id="heroRadio">${ic('radio')}Rádio desta música</button>
        </div>
      </div></section>` : ''}
    <section class="section"><div class="quick" id="quick">${quick.slice(0, 6).map((q, i) => `
      <button class="quick-item" data-q="${i}">${q.img ? `<img src="${esc(q.img)}" alt="">` : `<span class="q-icon">${ic(q.icon || 'library')}</span>`}
      <span class="q-text"><span class="q-title" style="display:block">${esc(q.title)}</span><span class="q-sub" style="display:block">${esc(q.sub || '')}</span></span><span class="q-play">${ic('play')}</span></button>`).join('')}</div></section>
    <section class="section">${secHead('Mixes do momento', 'Escolha o clima e dê o play', ['explore'])}<div class="mix-grid">${MIXES.map(m => `<button class="mix-card" style="--g:${m.g}" data-mix="${m.id}">${ic(m.icon)}<div class="mix-title">${esc(m.title)}</div><div class="mix-sub">${esc(m.sub)}</div></button>`).join('')}</div></section>
    ${recents.length ? `<section class="section">${secHead('Ouvidas recentemente', '', ['library', { tab: 'recent' }])}${cards(recents.slice(0, 16), 'Recentes')}</section>` : ''}
    <section class="section" id="homeDna">${secHead(forYouLabel(), 'Músicas que você ainda não ouviu', ['foryou'])}${skelCards()}</section>
    <section class="section" id="homeChart">${secHead('Top ' + countryName(reg), 'As mais tocadas agora', ['chart', { c: reg }])}${skelCards()}</section>
    ${favs.length ? `<section class="section">${secHead('Suas curtidas', '', ['library', { tab: 'favs' }])}${cards(favs.slice(0, 16), 'Curtidas')}</section>` : ''}
    ${a.followedArtists.length ? `<section class="section">${secHead('Artistas que você segue', '', ['library', { tab: 'artists' }])}<div class="shelf" id="homeArtists"></div></section>` : ''}
  `;
  if (heroT) {
    const resumeHere = () => {
      if (!resume || S.playing || a!==S.acc || a.linkResume?.currentTrack?.id!==resume.id) return false;
      const pos=a.linkResume.currentTime;
      delete a.linkResume;
      const remaining=(a.playback.queue || []).filter(t=>t.id!==resume.id);
      playList([resume,...remaining],0,'Continuar',pos>2 && (!resume.duration || pos<resume.duration-5) ? pos : 0);
      return true;
    };
    $('#heroPlay').onclick = () => {
      if (!resumeHere()) {
        if (S.cur) togglePlay();
        else playList([heroT].concat((a.playback.queue || []).filter(t => t.id !== heroT.id)), 0, a.playback.contextTitle || 'Continuar', a.playback.currentTime || 0);
      }
      setTimeout(() => route().v === 'home' && render(false), 250);
    };
    $('#heroStage').onclick = () => { if (!resumeHere() && !S.cur) playList([heroT], 0, 'Continuar', a.playback.currentTime || 0); openStage(); };
    $('#heroRadio').onclick = () => playOne(heroT, 'Rádio de ' + heroT.title);
  }
  $$('#quick [data-q]').forEach(b => b.onclick = () => { const q = quick[+b.dataset.q]; if (q.track) playOne(q.track, 'Recentes'); else go(q.go[0], q.go[1] || {}); });
  $$('[data-mix]').forEach(b => b.onclick = () => go('mix', { id: b.dataset.mix }));
  if ($('#homeArtists')) renderArtistCards($('#homeArtists'), a.followedArtists.slice(0, 12));
  const [d, ch] = await Promise.all([dna('all', S.dnaSeed), chart(reg)]);
  if (!c.alive()) return;
  const dl = (d || []).map(x => x.track).filter(Boolean);
  $('#homeDna').innerHTML = secHead(forYouLabel(), 'Músicas que você ainda não ouviu', ['foryou']) + (dl.length ? cards(dl.slice(0, 16), forYouLabel()) : `<div class="empty">Ouça algumas músicas para o radar aprender o seu gosto.</div>`);
  $('#homeChart').innerHTML = secHead('Top ' + countryName(reg), 'As mais tocadas agora', ['chart', { c: reg }]) + (ch.length ? cards(ch.slice(0, 16), 'Top ' + countryName(reg), { sub: t => t.artist }) : `<div class="empty">A parada não carregou agora.</div>`);
};

function renderArtistCards(el, names, arts = {}) {
  const items = [...new Map(names.map(n=>[artistKey(n)||n,n])).values()].map(n => ({ id: 'art_' + n, title: n, artist: tr('Artista'), artworkURL: customArt("artist:"+artistKey(n)) || arts[n] || artistArt(n) || ART_PHOTO[n] || '' }));
  const key = 'L' + (++listSeq);
  LISTS[key] = { tracks: items, ctx: '', o: { onClick: (t) => go('artist', { name: t.title }) } };
  el.dataset.list = key;
  el.innerHTML = items.map((t, i) => `<button class="card" data-i="${i}"><div class="card-art round">${t.artworkURL ? `<img loading="lazy" src="${esc(hiRes(t.artworkURL))}" alt="">` : `<div style="width:100%;height:100%;display:grid;place-items:center;background:var(--prism);color:var(--on-prism);font:700 42px var(--font-d)">${esc(t.title.charAt(0).toUpperCase())}</div>`}</div><div class="card-title" style="text-align:center">${esc(t.title)}</div><div class="card-sub" style="text-align:center">${esc(t.artist)}</div></button>`).join('');
  items.forEach((t, i) => {
    if (!t.artworkURL) { fillArtistPhoto(el, i, t.title); return; }
    const img = el.querySelector(`.card[data-i="${i}"] img`);
    if (img) img.addEventListener('error', () => { ART_PHOTO[t.title] === t.artworkURL && delete ART_PHOTO[t.title]; fillArtistPhoto(el, i, t.title); }, { once: true });
  });
}
const ART_PHOTO = {};
document.addEventListener('wheel', (e) => {
  const c = e.target.closest && e.target.closest('.chips');
  if (!c || c.scrollWidth <= c.clientWidth + 2 || Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
  e.preventDefault(); c.scrollLeft += e.deltaY;
}, { passive: false });
async function fillArtistPhoto(el, i, name) {
  try {
    if (!(name in ART_PHOTO)) {
      const n = normText(name);
      const res = await getJSON('/api/search?q=' + encodeURIComponent(name));
      const hit = (res || []).find(t => normText(mainArtist(t.artist)) === n && t.artworkURL);
      ART_PHOTO[name] = hit ? hit.artworkURL : '';
    }
    const url = ART_PHOTO[name]; const box = el.querySelector(`.card[data-i="${i}"] .card-art`);
    if (!url || !box) return;
    const img = new Image(); img.alt = ''; img.className = 'fade-in';
    img.onload = () => { box.innerHTML = ''; box.appendChild(img); };
    img.src = hiRes(url);
  } catch (e) { }
}

function collHeader(o) {
  const art = o.mosaic && o.mosaic.length >= 4 ? `<div class="coll-art mosaic">${o.mosaic.slice(0, 4).map(u => `<img src="${esc(hiRes(u))}" alt="">`).join('')}</div>`
    : o.art ? `<img class="coll-art${o.round ? ' round' : ''}" src="${esc(hiRes(o.art))}" alt="">`
    : `<div class="coll-art${o.round ? ' round' : ''}" style="${o.g ? 'background:' + o.g : ''}">${ic(o.icon || 'library')}</div>`;
  const bg = o.bgImg ? `<div class="coll-bg img" style="background-image:url('${esc(hiRes(o.bgImg))}')"></div>` : `<div class="coll-bg" style="${o.g ? '--g:' + o.g : ''}"></div>`;
  return `<section class="coll">${bg}<div class="coll-veil"></div>${art}<div>
    <div class="coll-kicker">${esc(o.kicker || '')}</div><div class="coll-title">${esc(o.title)}</div>
    ${o.desc ? `<div class="coll-desc">${esc(o.desc)}</div>` : ''}${o.meta ? `<div class="coll-meta">${esc(o.meta)}</div>` : ''}
    <div class="coll-actions">${o.actions || ''}</div></div></section>`;
}
const playBtns = (id = 'collPlay', shuf = 'collShuffle') => `<button class="play-btn prism" id="${id}" title="${tr('Tocar')}">${ic('play')}</button><button class="btn btn-ghost" id="${shuf}">${ic('shuffle')}${tr('Aleatório')}</button>`;
function bindPlayBtns(list, ctx) {
  const p = $('#collPlay'), s = $('#collShuffle');
  if (p) p.onclick = () => { if (!list.length) return; if (S.shuffle) { S.shuffle = false; paintModes(); } playList(list, 0, ctx); };
  if (s) s.onclick = () => { if (!list.length) return; S.shuffle = true; paintModes(); playList(list, Math.floor(Math.random() * list.length), ctx); };
}
function totalMin(list) { const s = list.reduce((x, t) => x + (t.duration || 0), 0); return s > 0 ? ` · ${s >= 3600 ? Math.floor(s / 3600) + ' h ' : ''}${Math.round((s % 3600) / 60)} min` : ''; }

VIEWS.foryou = async (el, p, c) => {
  const chips = [
    ['all', 'Mix Para você'], ['sertanejo_modao', 'Modão e raiz'], ['sertanejo_univ', 'Sertanejo univ.'],
    ['reggae', 'Reggae'], ['funk_br', 'Funk'], ['pagode', 'Pagode'], ['mpb', 'MPB & Bossa'],
    ['forro', 'Forró & Piseiro'], ['gospel', 'Gospel'], ['pop', 'Pop'], ['rock', 'Rock'],
    ['hiphop', 'Hip-Hop & Rap'], ['eletronica', 'Eletrônica'], ['rnb', 'R&B & Soul'],
    ['country', 'Country'], ['latina', 'Latina'], ['kpop', 'K-Pop'], ['metal', 'Metal'],
    ['indie', 'Indie'], ['jazz', 'Jazz'], ['classica', 'Clássica'], ['soundtrack', 'Trilhas']
  ];
  const curLabel = S.dnaStyle || (chips.find(x => x[0] === S.dnaFilter) || chips[0])[1];
  const desc = S.dnaStyle
    ? `Trava de estilo ativa · só ${S.dnaStyle} inédito na sua conta (nunca tocado antes).`
    : (S.dnaFilter === 'all'
      ? 'Mix personalizado · mistura todos os estilos que você escuta e deixa de fora tudo que já tocou na sua conta.'
      : `Trava de estilo ativa · só ${curLabel} inédito na sua conta (sem misturar outros gêneros).`);
  el.innerHTML = collHeader({ kicker: S.dnaFilter === 'all' && !S.dnaStyle ? 'Mix Lume DNA' : 'Lume GenreLock · Estilo travado', title: forYouLabel(), desc, g: 'linear-gradient(135deg,#FFB27A,#FF7BA9 40%,#AD8CFF 75%,#7CC8FF)', icon: 'spark', actions: playBtns() + `<button class="btn btn-ghost" id="dnaSpin">${ic('spark')}Girar radar</button>` })
    + `<div class="dna-panel">
        <div class="dna-mode ${S.dnaFilter === 'all' && !S.dnaStyle ? 'is-mix' : 'is-lock'}">
          <div class="dna-mode-ic">${ic(S.dnaFilter === 'all' && !S.dnaStyle ? 'spark' : 'check')}</div>
          <div class="dna-mode-tx"><strong>${S.dnaFilter === 'all' && !S.dnaStyle ? 'Mix · todos os seus estilos' : 'Estilo travado · ' + esc(curLabel)}</strong>
          <span>${S.dnaFilter === 'all' && !S.dnaStyle ? 'Mistura tudo o que você ouve e só traz músicas que nunca tocaram na sua conta.' : 'Só esse estilo, sem misturar outros gêneros, e só músicas inéditas na sua conta.'}</span></div>
        </div>
        <div class="dna-label">Escolha o estilo</div>
        <div class="chips wrap" id="dnaChips">${chips.map(([k, l]) => `<button class="chip${!S.dnaStyle && S.dnaFilter === k ? ' on' : ''}${k === 'all' ? ' chip-mix' : ''}" data-f="${k}">${k === 'all' ? ic('spark') : ''}${esc(l)}</button>`).join('')}</div>
        <div class="dna-label">Ou digite outro estilo inédito</div>
        <div class="dna-field${S.dnaStyle ? ' has' : ''}">${ic('search')}<input id="dnaStyleIn" placeholder="Ex.: Reggae Roots, Blues, Lo-Fi, Samba-enredo…" value="${esc(S.dnaStyle || '')}" spellcheck="false">${S.dnaStyle ? `<button class="dna-clear" id="dnaStyleClear" title="Limpar">${ic('close')}</button>` : ''}<button class="btn btn-prism" id="dnaStyleGo">Explorar</button></div>
      </div><div id="dnaList">${skelRows(10)}</div>`;
  $$('#dnaChips .chip').forEach(b => b.onclick = () => { S.dnaStyle = ''; S.dnaFilter = b.dataset.f; render(false); });
  const spin=$('#dnaSpin');
  spin.disabled=true;
  spin.onclick = () => { S.dnaPrevious = { filter:S.dnaFilter,style:S.dnaStyle,ids:[...skip,...list.map(t=>t.id)].slice(-240) }; S.dnaSeed++; render(false); };
  const applyStyle = () => { S.dnaStyle = ($('#dnaStyleIn').value || '').trim(); S.dnaSeed = 0; render(false); };
  $('#dnaStyleGo').onclick = applyStyle;
  $('#dnaStyleIn').onkeydown = (e) => { if (e.key === 'Enter') applyStyle(); };
  if ($('#dnaStyleClear')) $('#dnaStyleClear').onclick = () => { S.dnaStyle = ''; S.dnaSeed = 0; render(false); };
  const prev=S.dnaPrevious;
  const skip=prev && prev.filter===S.dnaFilter && prev.style===S.dnaStyle ? prev.ids : [];
  const items = await dna(S.dnaFilter, S.dnaSeed, S.dnaStyle, skip);
  spin.disabled=false;
  if (!c.alive()) return;
  const list = items.map(x => x.track).filter(Boolean);
  $('#dnaList').innerHTML = trackList(list, S.dnaStyle ? `Lume DNA · ${S.dnaStyle}` : `${forYouLabel()} · ${curLabel}`, { reasons: items.map(x => x.reason), empty: 'Gire o radar ou escolha outro estilo.', emptyTitle: 'Radar sem novidades neste estilo' });
  bindPlayBtns(list, S.dnaStyle ? `Lume DNA · ${S.dnaStyle}` : `${forYouLabel()} · ${curLabel}`);
};

VIEWS.explore = async (el, p, c) => {
  const cc = p.c || region();
  el.innerHTML = `<div class="page-head"><div><h1 class="page-title">${tr("Explorar")}</h1><div class="page-sub">${tr("Escolha um gênero ou um clima")}</div></div></div>
    <section class="section">${secHead(tr('Gêneros'))}<div class="genre-grid">${GENRES.map(g => `<button class="genre" style="--g:${g.g}" data-g="${g.id}"><div class="genre-name">${esc(g.title)}</div><div class="genre-sub">${esc(g.sub)}</div></button>`).join('')}</div></section>
    <section class="section">${secHead(tr('Climas e momentos'))}<div class="mix-grid">${MIXES.map(m => `<button class="mix-card" style="--g:${m.g}" data-mix="${m.id}">${ic(m.icon)}<div class="mix-title">${esc(m.title)}</div><div class="mix-sub">${esc(m.sub)}</div></button>`).join('')}</div></section>
    <section class="section"><div class="sec-head"><div><h2 class="sec-title">${tr("Paradas")}</h2><div class="sec-sub">${tr("Top 50")}</div></div><button class="sec-link" id="chartAll">${tr("Ver tudo")}</button></div>
      <div class="chips" id="ccChips" style="margin-bottom:14px">${COUNTRIES.map(([k, l]) => `<button class="chip${k === cc ? ' on' : ''}" data-c="${k}">${esc(l)}</button>`).join('')}</div>
      <div id="exArtists" class="chips" style="margin-bottom:18px"></div><div id="exChart">${skelCards()}</div></section>`;
  $$('[data-g]').forEach(b => b.onclick = () => go('genre', { id: b.dataset.g }));
  $$('[data-mix]').forEach(b => b.onclick = () => go('mix', { id: b.dataset.mix }));
  $('#chartAll').onclick = () => go('chart', { c: route().p.c || cc });
  const load = async (k) => {
    route().p.c = k;
    $$('#ccChips .chip').forEach(x => x.classList.toggle('on', x.dataset.c === k));
    $('#exChart').innerHTML = skelCards();
    const t = await chart(k);
    if (!c.alive() || route().p.c !== k) return;
    const artists = Array.from(new Set(t.map(song=>mainArtist(song.artist)).filter(Boolean))).slice(0,8);
    $('#exArtists').innerHTML = artists.length ? '<strong>'+esc(tr('Principais artistas'))+'</strong>'+artists.map(artist=>`<button class="chip" data-artist="${esc(artist)}">${esc(artist)}</button>`).join('') : '';
    $('#exChart').innerHTML = t.length ? cards(t.slice(0, 24), 'Top ' + countryName(k), { grid: true, title: x => x.title }) : `<div class="empty">${tr("Parada indisponível")}</div>`;
  };
  $$('#ccChips .chip').forEach(b => b.onclick = () => load(b.dataset.c));
  load(cc);
};

VIEWS.chart = async (el, p, c) => {
  const cc = p.c || region();
  el.innerHTML = collHeader({ kicker: tr('Paradas'), title: tr('Top 50 · {0}',countryName(cc)), desc: tr('Mais tocadas em {0}',countryName(cc)), g: 'linear-gradient(135deg,#FF7BA9,#AD8CFF)', icon: 'chart', actions: playBtns() }) + `<div id="chList">${skelRows(12)}</div>`;
  const t = await chart(cc);
  if (!c.alive()) return;
  $('#chList').innerHTML = trackList(t, 'Top ' + countryName(cc));
  bindPlayBtns(t, 'Top ' + countryName(cc));
};

VIEWS.genre = async (el, p, c) => {
  const g = GENRES.find(x => x.id === p.id), sub = p.sub || 'all';
  if (!g) return go('explore',{},true);
  const subLabel = sub === 'modao' ? ' · Modão e raiz' : sub === 'universitario' ? ' · Universitário' : '';
  el.innerHTML = collHeader({ kicker: tr('Gêneros'), title: g.title + subLabel, desc: g.sub, g: g.g, icon: 'compass', actions: playBtns() + `<button class="btn btn-ghost" id="gSpin">${ic('spark')}${tr('Atualizar')}</button>` })
    + (g.id === 'sertanejo' ? `<div class="toolbar"><div class="chips">${[['all', 'Tudo'], ['modao', 'Modão e raiz'], ['universitario', 'Universitário']].map(([k, l]) => `<button class="chip${sub === k ? ' on' : ''}" data-sub="${k}">${k==="all"?tr("Todos"):l}</button>`).join('')}</div></div>` : '')
    + `<section class="section"><div class="sec-head"><div><h2 class="sec-title">${esc(tr('Inéditas · {0}',g.title))}</h2><div class="sec-sub">${tr("Músicas que ainda não tocaram na sua conta")}</div></div></div><div id="gNew">${skelRows(6)}</div></section>
       <section class="section"><div class="sec-head"><div><h2 class="sec-title">${esc(tr('Mais tocadas em {0}',g.title))}</h2></div></div><div id="gTop">${skelRows(8)}</div></section>`;
  $$('[data-sub]').forEach(b => b.onclick = () => go('genre', { id: g.id, sub: b.dataset.sub }, true));
  let visibleIds=[];
  $('#gSpin').onclick = () => { S.genrePrevious={filter,ids:[...skip,...visibleIds].slice(-240)}; if (S.cache[key]) S.cache[key].at = 0; S.dnaSeed++; render(false); };
  const filter = g.id === 'sertanejo' ? (sub === 'modao' ? 'sertanejo_modao' : sub === 'universitario' ? 'sertanejo_univ' : 'sertanejo') : g.id;
  const skip=S.genrePrevious?.filter===filter ? S.genrePrevious.ids : [];
  const pending = g.query ? Promise.resolve([]) : dna(filter, S.dnaSeed,'',skip);
  const key = 'genre4_' + region() + '_' + g.id + '_' + sub;
  const saved = S.cache[key];
  let top = saved ? saved.tracks.filter(t => !blockedSong(t)) : [];
  const show = () => {
    $('#gTop').innerHTML = trackList(top, g.title, {emptyTitle: tr('Sem músicas por aqui'), empty: tr('Tentar de novo')});
    $('#gTop').parentElement.querySelector('h2').textContent = tr('Mais tocadas em {0}',g.title) + ' · ' + top.length;
    bindPlayBtns(top, g.title);
  };
  if (saved) show();
  if (!saved || saved.tracks.length < 30 || Date.now() - saved.at > 3600000) {
    const gr = g.query ? {tracks: await getJSON('/api/search?explore=1&q='+encodeURIComponent(g.query),[])} : await getJSON(`/api/genre?id=${g.id}&sub=${sub}&country=${encodeURIComponent(region())}`, { tracks: [] });
    if (!c.alive()) return;
    if (gr && gr.tracks && (gr.tracks.length >= 30 || gr.tracks.length > top.length)) {
      S.cache[key] = {tracks: gr.tracks, at: Date.now()};
      top = gr.tracks.filter(t => !blockedSong(t));
    }
    show();
  }
  const d = await pending;
  if (!c.alive()) return;
  if (!d || !d.length) $('#gNew').closest('section').hidden = true;
  const fresh = (d || []).slice(0, 10).map(x => x.track);
  visibleIds=fresh.map(t=>t.id);
  const known = new Set(fresh.map(fpOf));
  $('#gNew').innerHTML = trackList(fresh, 'Inéditas · ' + g.title, { reasons: (d || []).map(x => x.reason), empty: '', emptyTitle: tr('Sem músicas por aqui') });
  bindPlayBtns(fresh.concat(top.filter(t => !known.has(fpOf(t)))), g.title);
};

VIEWS.mix = async (el, p, c) => {
  const m = MIXES.find(x => x.id === p.id) || MIXES[0];
  el.innerHTML = collHeader({ kicker: tr('Climas e momentos'), title: m.title, desc: m.sub, g: m.g, icon: m.icon, actions: playBtns() }) + `<div id="mxList">${skelRows(10)}</div>`;
  const mix = await getJSON('/api/search?explore=1&q=' + encodeURIComponent(m.q), []);
  if (mix && mix.length) S.cache['mix_' + m.id] = mix;
  if (!c.alive()) return;
  const t = (S.cache['mix_' + m.id] || []).filter(t => !blockedSong(t));
  $('#mxList').innerHTML = trackList(t, m.title);
  bindPlayBtns(t, m.title);
};

const searchScopes = [
  ['all','Tudo'], ['songs','Músicas'], ['artists','Artistas'],
  ['albums','Álbuns'], ['playlists','Playlists'], ['lyrics','Letras']
];
let searchTimer, catalogRequest;
function submitSearch(scope) {
  const q = $('#searchInput').value.trim();
  const here = route().v === 'search';
  go('search', {q, scope: scope || (here && route().p.scope) || 'all'}, here);
}

function renderSearchFilters(r) {
  clearTimeout(searchTimer);
  if (catalogRequest) { catalogRequest.abort(); catalogRequest = null; }
  const bar = $('#searchFilters');
  bar.classList.toggle('hidden', r.v !== 'search');
  if (r.v !== 'search') return;
  const input = $('#searchInput');
  if (input.value.trim() !== (r.p.q || '')) input.value = r.p.q || '';
  const scope = r.p.scope || 'all';
  const focused = bar.contains(document.activeElement);
  bar.setAttribute('aria-label', tr('Busca'));
  bar.innerHTML = searchScopes.map(([id,label]) =>
    `<button class="chip${scope === id ? ' on' : ''}" data-scope="${id}" aria-pressed="${scope === id}">${esc(tr(label))}</button>`).join('');
  const buttons = $$('[data-scope]', bar);
  buttons.forEach((button, i) => {
    button.onclick = () => submitSearch(button.dataset.scope);
    button.onkeydown = e => {
      if (e.altKey || e.ctrlKey || e.metaKey) return;
      if (e.key === ' ') { e.stopPropagation(); return; }
      if (e.key === 'ArrowDown') {
        e.preventDefault(); e.stopPropagation();
        $('#view [data-results]:not(.hidden) :is(#topRes,.card,.trow), #view [data-rq], #view [data-g]')?.focus();
        return;
      }
      const step = LocaleUI.code === 'ar' ? -1 : 1;
      const next = {ArrowLeft:i-step, ArrowRight:i+step, Home:0, End:buttons.length-1}[e.key];
      if (next == null && e.key !== 'ArrowUp') return;
      e.preventDefault(); e.stopPropagation();
      if (e.key === 'ArrowUp') input.focus();
      else buttons[(next + buttons.length) % buttons.length].focus();
    };
  });
  bar.dir = LocaleUI.code === 'ar' ? 'rtl' : 'ltr';
  if (focused) $('.on', bar).focus();
}

function enableTrackKeys(container) {
  $$('.trow', container).forEach(row => {
    row.tabIndex = 0;
    row.onkeydown = e => {
      // Os botões internos de curtir e mais opções mantêm a ativação nativa.
      if (e.target !== row || !['Enter', ' '].includes(e.key)) return;
      e.preventDefault(); e.stopPropagation();
      if (!e.repeat) row.click();
    };
  });
}

// As setas navegam na busca e na coleção sem acionar volume ou avanço do player.
function moveSearchFocus(target, key) {
  const horizontal = key === 'ArrowLeft' || key === 'ArrowRight';
  const rtl = LocaleUI.code === 'ar';
  const step = horizontal ? ((key === 'ArrowRight') !== rtl ? 1 : -1) : (key === 'ArrowDown' ? 1 : -1);
  const row = target.closest('.trow');
  if (horizontal && row) {
    const actions = [row, ...$$('button', row)];
    actions[actions.indexOf(target) + step]?.focus();
    return;
  }
  const current = row || target;
  const group = current.closest('.grid,.shelf,.coll-actions,.chips,.genre-grid');
  if (horizontal) {
    if (group) {
      const buttons = $$('button', group);
      buttons[buttons.indexOf(current) + step]?.focus();
    }
    return;
  }
  const items = $$('#view :is(.trow,.card,#topRes,#catalogMore:not(.hidden),[data-rq],[data-g])');
  const i = items.indexOf(current);
  const controls = $('#collPlay') || $('#searchFilters .on');
  if (i < 0) {
    (step < 0 ? controls : items[0])?.focus();
    return;
  }
  let next = i + step;
  if (group && group.matches('.grid,.genre-grid,.shelf,.chips')) {
    const buttons = $$('button', group);
    const columns = group.matches('.grid,.genre-grid')
      ? getComputedStyle(group).gridTemplateColumns.split(' ').length : buttons.length;
    const j = buttons.indexOf(current);
    if (j + step * columns < 0) next = i - j - 1;
    else if (j + step * columns >= buttons.length) next = i - j + buttons.length;
    else next = i + step * columns;
  }
  (next < 0 ? controls : items[next])?.focus();
}

function searchSection(el, kind, rows, q, all) {
  const title = tr(searchScopes.find(([id]) => id === kind)[1]);
  const ctx = tr('Busca') + ': ' + q;
  if (kind === 'songs') {
    if (!all) { el.innerHTML = secHead(title) + trackList(rows, ctx, {single:true}); return; }
    const top = rows[0];
    el.innerHTML = `<div class="search-top">
      <div style="min-width:0">${secHead(tr('Melhor resultado'))}<button class="top-result" id="topRes"><img src="${esc(hiRes(top.artworkURL))}" alt=""><div class="tr-big">${esc(top.title)}</div><div class="tr-small">${esc(top.artist)}${top.album ? ' · ' + esc(top.album) : ''}</div><span class="card-play">${ic('play')}</span></button></div>
      <div style="min-width:0">${secHead(title,null,rows.length > 5 ? ['search',{q,scope:kind}] : null)}${trackList(rows.slice(0, 5), ctx, { compact:true, head:false, single:true })}</div>
    </div>`;
    $('#topRes').onclick = () => playOne(top, ctx);
    return;
  }
  if (kind === 'lyrics') {
    const hits = all ? rows.slice(0,3) : rows;
    el.innerHTML = secHead(tr('Trechos de letras'),null,rows.length > hits.length ? ['search',{q,scope:kind}] : null)
      + trackList(hits.map(h => h.track), ctx, {single:true, reasons:hits.map(h => h.snippet)});
    return;
  }
  if (kind === 'artists') {
    el.innerHTML = secHead(title) + `<div class="${all ? 'shelf' : 'grid'}" id="sArtists"></div>`;
    renderArtistCards($('#sArtists'), rows.map(a => a.title), Object.fromEntries(rows.map(a => [a.title,a.artworkURL])));
    return;
  }
  el.innerHTML = secHead(title) + cards(rows, title, {
    grid: !all, sub: t => [t.artist, t.count && tr('{0} músicas',t.count)].filter(Boolean).join(' · '),
    onClick: item => go('catalog', {scope:kind, item})
  });
}

const recentQ = () => LS.get('recentSearches', []);
VIEWS.search = async (el, p, c) => {
  const q = String(p.q || '').trim();
  if (!q) {
    const rq = recentQ();
    el.innerHTML = `<div class="page-head"><div><h1 class="page-title">Buscar</h1><div class="page-sub">Digite no campo lá em cima: música, artista ou álbum</div></div></div>
      ${rq.length ? `<section class="section"><div class="sec-head"><h2 class="sec-title">Buscas recentes</h2><button class="sec-link" id="clrRecent">Limpar</button></div><div class="chips">${rq.map(x => `<button class="chip" data-rq="${esc(x)}">${ic('search')}${esc(x)}</button>`).join('')}</div></section>` : ''}
      <section class="section">${secHead('Navegue por gênero')}<div class="genre-grid">${GENRES.map(g => `<button class="genre" style="--g:${g.g}" data-g="${g.id}"><div class="genre-name">${esc(g.title)}</div><div class="genre-sub">${esc(g.sub)}</div></button>`).join('')}</div></section>`;
    $$('[data-rq]').forEach(b => b.onclick = () => { $('#searchInput').value = b.dataset.rq; submitSearch(); });
    $$('[data-g]').forEach(b => b.onclick = () => go('genre', { id: b.dataset.g }));
    if ($('#clrRecent')) $('#clrRecent').onclick = () => { LS.set('recentSearches', []); render(false); };
    return;
  }
  const scope = p.scope || 'all';
  const all = scope === 'all';
  const kinds = searchScopes.slice(1).map(([id]) => id).filter(id => all || id === scope);
  const request = catalogRequest = new AbortController();
  LS.set('recentSearches', [q].concat(recentQ().filter(x => x.toLowerCase() !== q.toLowerCase())).slice(0, 10));
  el.innerHTML = `<div class="page-head"><div style="min-width:0"><h1 class="page-title">${esc(q)}</h1></div></div>`
    + kinds.map(kind => `<section class="section hidden" data-results="${kind}"></section>`).join('')
    + `<div id="searchStatus" role="status">${skelRows(3)}</div>`;
  let any = false;
  await Promise.all(kinds.map(async kind => {
    const path = kind === 'songs' ? '/api/search?q=' : '/api/catalog?scope=' + kind + '&q=';
    let rows = await getJSON(path + encodeURIComponent(q), [], request.signal);
    if (!c.alive() || request.signal.aborted || !Array.isArray(rows)) return;
    if (kind === 'songs') rows = rows.filter(t => !blockedSong(t));
    if (kind === 'lyrics') rows = rows.filter(h => h.track && !blockedSong(h.track));
    if (!rows.length) return;
    const section = $(`[data-results="${kind}"]`, el);
    searchSection(section, kind, rows, q, all);
    enableTrackKeys(section);
    section.classList.remove('hidden');
    any = true;
  }));
  if (!c.alive() || request.signal.aborted) return;
  const status = $('#searchStatus');
  if (any) status.remove();
  else status.innerHTML = `<div class="empty"><strong>${esc(tr('Nada encontrado'))}</strong>${esc(scope === 'lyrics'
    ? tr('Digite algumas palavras exatas de um verso da música.') : tr('Não achamos resultados para “{0}”. Confira a grafia ou tente outro termo.',q))}</div>`;
};

// Uma coleção do catálogo abre pela identidade remota, sem adicioná-la à biblioteca.
VIEWS.catalog = async (el, {scope, item}, c) => {
  const request = catalogRequest = new AbortController();
  const kicker = tr(scope === 'albums' ? 'Álbum' : 'Playlist');
  el.innerHTML = collHeader({kicker, title:item.title, meta:item.artist, art:item.artworkURL, actions:playBtns()})
    + `<div id="catalogList">${skelRows(5)}</div><button id="catalogMore" class="btn btn-ghost hidden">${esc(tr('Ver tudo'))}</button>`;
  const tracks = await getJSON('/api/catalog/tracks?scope=' + scope + '&id=' + encodeURIComponent(item.id), [], request.signal);
  if (!c.alive() || request.signal.aborted) return;
  const list = $('#catalogList'), more = $('#catalogMore');
  const show = count => {
    list.innerHTML = trackList(tracks.slice(0,count),item.title,{playQueue:tracks, emptyTitle:tr('Não foi possível carregar as faixas')});
    enableTrackKeys(list);
    more.classList.toggle('hidden', count >= tracks.length);
    more.onclick = () => {
      show(count + 300);
      $('.trow[data-i="' + count + '"]', list)?.focus();
    };
  };
  show(300);
  if (tracks.length) bindPlayBtns(tracks, item.title);
  else $('.coll-actions',el).classList.add('hidden');
};

VIEWS.library = async (el, p) => {
  const tab = p.tab || 'playlists', a = S.acc;
  const tabs = [['playlists', 'Playlists'], ['favs', 'Curtidas'], ['artists', 'Artistas'], ['albums', 'Álbuns'], ['recent', 'Recentes'], ['downloads', 'Baixadas']];
  el.innerHTML = `<div class="page-head"><div><h1 class="page-title">Biblioteca</h1><div class="page-sub">Tudo o que veio do seu celular e o que você salvar aqui</div></div><div class="page-actions"><button class="btn btn-ghost" id="libImport">${ic('link')}Importar</button><button class="btn btn-prism" id="libNew">${ic('plus')}Nova playlist</button></div></div>
    <div class="toolbar"><div class="seg" id="libTabs">${tabs.map(([k, l]) => `<button data-t="${k}" class="${tab === k ? 'on' : ''}">${l}</button>`).join('')}</div></div><div id="libBody"></div>`;
  $('#libImport').onclick = openImportModal;
  $('#libNew').onclick = async () => { const pl = await createPlaylist(); if (pl) go('playlist', { id: pl.id }); };
  $$('#libTabs button').forEach(b => b.onclick = () => go('library', { tab: b.dataset.t }, true));
  const body = $('#libBody');
  if (tab === 'playlists') {
    const favs = tracksOf(a.favoriteIds);
    const items = [{ id: '__favs', title: 'Músicas curtidas', artist: `${favs.length} músicas`, artworkURL: '' }].concat(a.playlists.map(pl => { const ts = tracksOf(pl.trackIds); return { id: pl.id, title: pl.name, artist: `${ts.length} músicas`, artworkURL: customArt("playlist:"+pl.id) || (ts[0] && ts[0].artworkURL) || pl.artworkURL || '' }; }));
    const key = 'L' + (++listSeq);
    LISTS[key] = { tracks: items, ctx: '', o: { onClick: (t) => t.id === '__favs' ? go('library', { tab: 'favs' }, true) : go('playlist', { id: t.id }) } };
    body.innerHTML = `<div class="grid" data-list="${key}">${items.map((t, i) => `<button class="card" data-i="${i}"><div class="card-art">${t.id === '__favs' ? `<div style="width:100%;height:100%;display:grid;place-items:center;background:var(--prism);color:var(--on-prism)"><svg class="ic" style="width:56px;height:56px"><use href="#i-heartf"/></svg></div>` : t.artworkURL ? `<img loading="lazy" src="${esc(hiRes(t.artworkURL))}" alt="">` : `<div style="width:100%;height:100%;display:grid;place-items:center;background:var(--prism-soft);color:var(--text-2)"><svg class="ic" style="width:44px;height:44px"><use href="#i-library"/></svg></div>`}</div><div class="card-title">${esc(t.title)}</div><div class="card-sub">${esc(t.artist)}</div></button>`).join('')}</div>`;
  } else if (tab === 'favs') {
    const l = tracksOf(a.favoriteIds);
    body.innerHTML = `<div class="toolbar"><div class="page-sub" style="margin:0">${l.length} músicas${totalMin(l)}</div><div class="page-actions"><button class="btn btn-prism btn-sm" id="favPlay">${ic('play')}Tocar</button><button class="btn btn-ghost btn-sm" id="favShuf">${ic('shuffle')}${tr('Aleatório')}</button></div></div>` + trackList(l, 'Curtidas', { empty: 'Toque no coração de qualquer música para guardar aqui.', emptyTitle: 'Nenhuma curtida ainda' });
    $('#favPlay').onclick = () => playList(l, 0, 'Curtidas');
    $('#favShuf').onclick = () => { S.shuffle = true; paintModes(); playList(l, Math.floor(Math.random() * l.length), 'Curtidas'); };
  } else if (tab === 'artists') {
    const names = a.followedArtists.slice();
    const byPlays = {}; Object.keys(a.playCounts).forEach(id => { const t = a.tracksById[id]; if (t) { const n = mainArtist(t.artist); byPlays[n] = (byPlays[n] || 0) + a.playCounts[id]; } });
    Object.keys(byPlays).sort((x, y) => byPlays[y] - byPlays[x]).forEach(n => { if (names.indexOf(n) < 0) names.push(n); });
    body.innerHTML = names.length ? `<div class="grid" id="libArtists"></div>` : '<div class="empty"><strong>Nenhum artista ainda</strong>Siga artistas no celular ou aqui na página do artista.</div>';
    if (names.length) renderArtistCards($('#libArtists'), names.slice(0, 60));
  } else if (tab === 'albums') {
    const al = a.savedAlbums;
    const key = 'L' + (++listSeq);
    LISTS[key] = { tracks: al, ctx: '', o: { onClick: (t) => go('album', { id: t.id }) } };
    body.innerHTML = al.length ? `<div class="grid" data-list="${key}">${al.map((t, i) => `<button class="card" data-i="${i}"><div class="card-art"><img loading="lazy" src="${esc(hiRes(t.artworkURL))}" alt=""><span class="card-play">${ic('play')}</span></div><div class="card-title">${esc(t.title)}</div><div class="card-sub">${esc(t.artist)}${t.year ? ' · ' + esc(t.year) : ''}</div></button>`).join('')}</div>` : '<div class="empty"><strong>Nenhum álbum salvo</strong>Os álbuns que você salvar no celular aparecem aqui.</div>';
  } else if (tab === 'recent') {
    body.innerHTML = trackList(tracksOf(a.recentIds), 'Recentes', { empty: 'O que você ouvir por mais de 30 segundos aparece aqui.', emptyTitle: 'Nada ouvido ainda' });
  } else {
    body.innerHTML = trackList(tracksOf(a.downloadedIds), 'Baixadas', { downloads: true, empty: 'Use o menu de qualquer música e escolha “Baixar no computador”.', emptyTitle: 'Nenhuma música baixada' });
  }
};

VIEWS.playlist = async (el, p) => {
  const pl = S.acc.playlists.find(x => x.id === p.id);
  if (!pl) { el.innerHTML = '<div class="empty"><strong>Playlist não encontrada</strong>Ela pode ter sido apagada.</div>'; return; }
  const ts = tracksOf(pl.trackIds);
  const INITIAL_LIMIT = 300;
  const shown = ts.length > INITIAL_LIMIT ? ts.slice(0, INITIAL_LIMIT) : ts;
  el.innerHTML = collHeader({ kicker: pl.sourceBadge ? 'Playlist · ' + pl.sourceBadge : 'Playlist', title: pl.name, meta: `${ts.length} músicas${totalMin(ts)}`, mosaic: customArt("playlist:"+pl.id) ? [] : ts.slice(0, 12).map(t => t.artworkURL).filter(Boolean), art: customArt("playlist:"+pl.id) || (ts[0] && ts[0].artworkURL) || pl.artworkURL, icon: 'library', actions: playBtns() + `<button class="icon-btn round lg" id="plMore" title="Mais opções">${ic('more')}</button>` })
    + `<div id="plTrackWrap">${trackList(shown, pl.name, { playlistId: pl.id, playQueue: ts, empty: 'Use o menu ⋯ de qualquer música e escolha “Adicionar à playlist”.', emptyTitle: 'Playlist vazia' })}</div>`
    + (ts.length > INITIAL_LIMIT ? `<div style="display:flex;justify-content:center;padding:18px 0 36px"><button class="btn btn-ghost" id="plLoadMore">Mostrar mais músicas (${shown.length} de ${ts.length})</button></div>` : '');
  bindPlayBtns(ts, pl.name);
  if (ts.length > INITIAL_LIMIT) {
    let curCount = shown.length;
    const moreBtn = $('#plLoadMore');
    moreBtn.onclick = () => {
      curCount = Math.min(ts.length, curCount + 500);
      $('#plTrackWrap').innerHTML = trackList(ts.slice(0, curCount), pl.name, { playlistId: pl.id, playQueue: ts });
      if (curCount >= ts.length) moreBtn.remove();
      else moreBtn.textContent = `Mostrar mais músicas (${curCount} de ${ts.length})`;
    };
  }
  $('#plMore').onclick = (e) => openMenu([
    ...(S.acc.access.isLifetime ? [
      { label:'Compartilhar por link', icon:'copy', run:()=>AccountLibrary.send(pl) },
      { label:'Cancelar links da playlist', icon:'close', run:()=>AccountLibrary.send(pl,true) }
    ] : []),
    ...coverActions('playlist:'+pl.id),
    { label: 'Renomear', icon: 'edit', run: async () => { const n = await dialog({ title: 'Renomear playlist', input: true, value: pl.name, ok: 'Salvar' }); if (n) { const live=S.acc.playlists.find(x=>x.id===pl.id); if(!live)return; LumeLibrary.rename(S.acc,live.id,n); AccountLibrary.soon(); persist(); renderSidePlaylists(); render(false); } } },
    { label: 'Adicionar tudo à fila', icon: 'queue', run: () => ts.forEach(addToQueue) },
    '-',
    { label: 'Apagar playlist', icon: 'trash', danger: true, run: async () => { if (await dialog({ title: 'Apagar “' + pl.name + '”?', sub: 'As músicas continuam na sua biblioteca. Só a playlist some.', ok: 'Apagar', danger: true })) { LumeLibrary.deletePlaylist(S.acc,pl.id); AccountLibrary.soon(); persist(); renderSidePlaylists(); go('library', {}, true); toast('Playlist apagada', 'trash'); } } },
  ], e.clientX, e.clientY, e.currentTarget);
};

VIEWS.album = async (el, p, c) => {
  const al = S.acc.savedAlbums.find(x => x.id === p.id);
  if (!al) { el.innerHTML = '<div class="empty"><strong>Álbum não encontrado</strong></div>'; return; }
  el.innerHTML = collHeader({ kicker: 'Álbum', title: al.title, meta: [al.artist, al.year, al.genre].filter(Boolean).join(' · '), art: al.artworkURL, bgImg: al.artworkURL, actions: playBtns() }) + `<div id="alList">${skelRows(10)}</div>`;
  let ts = al.tracks || [];
  if (!ts.length) { const r = await getJSON('/api/search?q=' + encodeURIComponent(al.title + ' ' + al.artist), []); ts = (r || []).filter(t => normText(t.album || '') === normText(al.title) || normText(mainArtist(t.artist)) === normText(mainArtist(al.artist))); }
  if (!c.alive()) return;
  $('#alList').innerHTML = trackList(ts, al.title);
  bindPlayBtns(ts, al.title);
};

VIEWS.artist = async (el, p, c) => {
  const name = p.name || '';
  const following = () => S.acc.followedArtists.some(x => artistKey(x) === artistKey(name));
  el.innerHTML = collHeader({ kicker: 'Artista', title: name, art: artistArt(name), bgImg: artistArt(name), round: true, icon: 'artist', actions: playBtns() + `<button class="btn btn-ghost" id="arCover">Capa</button><button class="btn btn-ghost" id="arBlock">${blockedArtists.has(artistKey(name)) ? "Desbloquear artista" : "Bloquear artista"}</button><button class="btn btn-ghost" id="arFollow">${following() ? ic('check') + 'Seguindo' : ic('plus') + 'Seguir'}</button><button class="btn btn-ghost" id="arRadio">${ic('radio')}Rádio do artista</button>` })
    + `<section class="section">${secHead('Populares')}<div id="arTop">${skelRows(8)}</div></section><section class="section" id="arMoreSec">${secHead('Mais músicas')}<div id="arMore">${skelCards()}</div></section>`;
  $('#arCover').onclick = e => openMenu(coverActions('artist:'+artistKey(name)), e.clientX, e.clientY,e.currentTarget);
  $('#arBlock').onclick = () => toggleBlock(name);
  $('#arFollow').onclick = () => {
    if (following()) S.acc.followedArtists = S.acc.followedArtists.filter(x => artistKey(x) !== artistKey(name));
    else S.acc.followedArtists.unshift(name);
    LumeLibrary.mark(S.acc,'artist',name,!following()); AccountLibrary.soon();
    persist(); $('#arFollow').innerHTML = following() ? ic('check') + 'Seguindo' : ic('plus') + 'Seguir';
    toast(following() ? 'Seguindo ' + name : 'Deixou de seguir', following() ? 'check' : 'close');
  };
  const queries = catalogNames(name);
  const lists = await Promise.all(queries.map(q => getJSON('/api/search?q=' + encodeURIComponent(q), [])));
  if (!c.alive()) return;
  const found = new Set();
  const r = lists.flat().filter(t => {
    if (!t) return false;
    const id = t.videoId || t.id;
    if (id && found.has(id)) return false;
    found.add(id); return true;
  });
  const mine = r.filter(t => queries.some(q => normText(t.artist).includes(normText(q))));
  const list = mine.length ? mine : (r || []);
  const art = list[0] && list[0].artworkURL;
  if (art && !artistArt(name)) { const img = $('.coll-art'); if (img && img.tagName !== 'IMG') img.outerHTML = `<img class="coll-art round" src="${esc(hiRes(art))}" alt="">`; const bg = $('.coll-bg'); if (bg) { bg.className = 'coll-bg img'; bg.style.backgroundImage = `url('${hiRes(art)}')`; } }
  $('#arTop').innerHTML = trackList(list.slice(0, 10), name, { albumHead: 'Álbum' });
  if (list.length > 10) $('#arMore').innerHTML = cards(list.slice(10, 30), name); else $('#arMoreSec').remove();
  bindPlayBtns(list, name);
  $('#arRadio').onclick = () => { S.shuffle = true; paintModes(); playList(list, 0, 'Rádio de ' + name); extendRadio(true); };
};

VIEWS.radios = async (el, p, c) => {
  const cc = (p.c || region()).toUpperCase(), tag = p.tag || '';
  const tags = cc === 'BR' ? [RADIO_TAGS[0], ['br-rn', 'Rio Grande do Norte (RN)'], ...RADIO_TAGS.slice(1)] : RADIO_TAGS;
  const ccs = [['BR', 'Brasil'], ['PT', 'Portugal'], ['US', 'EUA'], ['GB', 'Reino Unido'], ['ES', 'Espanha'], ['MX', 'México'], ['AR', 'Argentina'], ['FR', 'França']];
  el.innerHTML = `<div class="page-head"><div><h1 class="page-title">Rádios ao vivo</h1><div class="page-sub">Estações do mundo inteiro, tocando agora</div></div></div>
    <div class="toolbar"><div class="chips">${ccs.map(([k, l]) => `<button class="chip${k === cc ? ' on' : ''}" data-cc="${k}">${l}</button>`).join('')}</div></div>
    <div class="toolbar"><div class="chips">${tags.map(([k, l]) => `<button class="chip${k === tag ? ' on' : ''}" data-tag="${k}">${l}</button>`).join('')}</div></div>
    <div id="radList" class="station-grid">${Array.from({ length: 12 }, () => '<div class="sk" style="height:72px;border-radius:14px"></div>').join('')}</div>`;
  $$('[data-cc]').forEach(b => b.onclick = () => go('radios', { c: b.dataset.cc, tag: tag === 'br-rn' ? '' : tag }, true));
  $$('[data-tag]').forEach(b => b.onclick = () => go('radios', { c: cc, tag: b.dataset.tag }, true));
  const st = await getJSON(`/api/radios?country=${cc}${tag ? '&tag=' + encodeURIComponent(tag) : ''}`, []);
  if (!c.alive()) return;
  const tracks = (st || []).filter(s => s.url_resolved).map(s => ({
    id: 'rad_' + (s.stationuuid || s.name), title: String(s.name || 'Rádio').trim(), artist: String(s.stationuuid || '').startsWith('curated_rn_') ? s.state : String(s.tags || 'Ao vivo').split(',').slice(0, 3).join(' · ') || 'Ao vivo',
    album: s.state || '', artworkURL: s.favicon || '', videoId: 'radio:' + s.url_resolved, sourceService: 'Radio', duration: 0,
  }));
  if (!tracks.length) { $('#radList').outerHTML = '<div class="empty"><strong>Nenhuma estação encontrada</strong>Tente outro país ou estilo.</div>'; return; }
  const key = 'L' + (++listSeq);
  LISTS[key] = { tracks, ctx: 'Rádio ao vivo', o: { onClick: (t) => playList([t], 0, 'Rádio ao vivo') } };
  const box = $('#radList'); box.dataset.list = key;
  box.innerHTML = tracks.map((t, i) => `<button class="station${S.cur && S.cur.id === t.id ? ' playing' : ''}" data-i="${i}" data-id="${esc(t.id)}">${t.artworkURL ? `<img class="st-logo" src="${esc(t.artworkURL)}" alt="" onerror="this.outerHTML='<span class=&quot;st-logo fallback&quot;>${ic('radio').replace(/"/g, '&quot;')}</span>'">` : `<span class="st-logo fallback">${ic('radio')}</span>`}<span class="st-text"><span class="st-name" style="display:block">${esc(t.title)}</span><span class="st-tags" style="display:block">${esc(t.artist)}</span></span><span class="live">AO VIVO</span></button>`).join('');
};

VIEWS.podcasts = async (el, p, c) => {
  const q = p.q || 'brasil';
  el.innerHTML = `<div class="page-head"><div><h1 class="page-title">Podcasts</h1><div class="page-sub">Programas e episódios para ouvir aqui</div></div>
    <div class="page-actions"><label class="search" style="width:300px;max-width:300px">${ic('search')}<input id="podQ" type="text" placeholder="Buscar podcasts" value="${p.q ? esc(p.q) : ''}"></label></div></div>
    <div class="chips" style="margin-bottom:18px">${['brasil', 'humor', 'notícias', 'tecnologia', 'histórias', 'esportes', 'negócios', 'saúde'].map(x => `<button class="chip${x === q ? ' on' : ''}" data-pq="${x}">${x.charAt(0).toUpperCase() + x.slice(1)}</button>`).join('')}</div>
    <div id="podGrid">${skelCards(8).replace('shelf', 'grid')}</div>`;
  $('#podQ').onkeydown = (e) => { if (e.key === 'Enter' && e.target.value.trim()) go('podcasts', { q: e.target.value.trim() }, true); };
  $$('[data-pq]').forEach(b => b.onclick = () => go('podcasts', { q: b.dataset.pq }, true));
  const shows = await getJSON('/api/podcasts?q=' + encodeURIComponent(q), []);
  if (!c.alive()) return;
  const items = (shows || []).map(s => ({ id: 'pod_' + s.collectionId, title: s.collectionName || '', artist: s.artistName || '', artworkURL: s.artworkUrl600 || s.artworkUrl100 || '', feed: s.feedUrl, genre: s.primaryGenreName }));
  const key = 'L' + (++listSeq);
  LISTS[key] = { tracks: items, ctx: '', o: { onClick: (t) => t.feed ? go('podcast', { feed: t.feed, title: t.title, artist: t.artist, art: t.artworkURL }) : toast('Esse podcast não tem episódios abertos', 'close') } };
  $('#podGrid').innerHTML = items.length ? `<div class="grid" data-list="${key}">${items.map((t, i) => `<button class="card" data-i="${i}"><div class="card-art"><img loading="lazy" src="${esc(t.artworkURL)}" alt=""></div><div class="card-title">${esc(t.title)}</div><div class="card-sub">${esc(t.artist)}</div></button>`).join('')}</div>` : '<div class="empty"><strong>Nada encontrado</strong>Tente outra palavra.</div>';
};

function extractPodcastChapterNum(title) {
  if (!title) return null;
  const m = title.match(/(?:cap[ií]tulo|cap\.?|epis[oó]dio|episode|ep\.?|part[e]?)\s*#?\s*(\d{1,4})\b/i)
    || title.match(/^\s*#?\s*(\d{1,4})\s*[\.\-:)\]]/);
  return m ? parseInt(m[1], 10) : null;
}

// Ordena episódios do mais antigo para o mais novo (Cap 1 -> Cap 2 -> Cap 3) para a fila de reprodução avançar sempre para o próximo capítulo!
function chronologicalPodcastEpisodes(list) {
  if (!list || list.length <= 1) return (list || []).slice();
  const indexed = list.map((ep, idx) => ({
    ep, idx,
    epNum: ep.episodeNumber > 0 ? ep.episodeNumber : null,
    season: ep.seasonNumber > 0 ? ep.seasonNumber : 0,
    ts: ep.pubTimestamp > 0 ? ep.pubTimestamp : 0,
    titleNum: extractPodcastChapterNum(ep.title),
  }));
  const withEpNum = indexed.filter(x => x.epNum !== null).length;
  if (withEpNum >= Math.ceil(indexed.length / 2)) {
    return indexed.sort((a, b) => {
      if (a.season !== b.season) return a.season - b.season;
      const an = a.epNum ?? a.titleNum ?? 999999, bn = b.epNum ?? b.titleNum ?? 999999;
      if (an !== bn) return an - bn;
      if (a.ts !== b.ts) return a.ts - b.ts;
      return b.idx - a.idx;
    }).map(x => x.ep);
  }
  const distinctTs = new Set(indexed.filter(x => x.ts > 0).map(x => x.ts));
  if (distinctTs.size >= 2) {
    return indexed.sort((a, b) => {
      if (a.ts && b.ts && a.ts !== b.ts) return a.ts - b.ts;
      if (a.titleNum !== null && b.titleNum !== null && a.titleNum !== b.titleNum) return a.titleNum - b.titleNum;
      return b.idx - a.idx;
    }).map(x => x.ep);
  }
  const withTitleNum = indexed.filter(x => x.titleNum !== null).length;
  if (withTitleNum >= 2) {
    return indexed.sort((a, b) => {
      const an = a.titleNum ?? 999999, bn = b.titleNum ?? 999999;
      if (an !== bn) return an - bn;
      return b.idx - a.idx;
    }).map(x => x.ep);
  }
  return list[0].serialFeed ? list.slice() : list.slice().reverse();
}

VIEWS.podcast = async (el, p, c) => {
  el.innerHTML = collHeader({ kicker: 'Podcast', title: p.title || 'Podcast', meta: p.artist || '', art: p.art, bgImg: p.art, actions: `<button class="play-btn prism" id="collPlay">${ic('play')}</button><button class="btn btn-ghost btn-sm" id="podSortBtn">Do 1º episódio</button>` }) + `<div id="epList">${skelRows(8)}</div>`;
  const eps = await getJSON('/api/podcasts?feed=' + encodeURIComponent(p.feed), []);
  if (!c.alive()) return;
  const list = (eps || []).map(t => Object.assign({ artworkURL: p.art, sourceService: 'Podcast' }, t, { artworkURL: t.artworkURL || p.art }));
  const chrono = chronologicalPodcastEpisodes(list);
  let oldestFirst = false;
  const drawList = () => {
    const shown = oldestFirst ? chrono : chrono.slice().reverse();
    $('#podSortBtn').textContent = oldestFirst ? 'Mais novos primeiro' : 'Do 1º episódio';
    $('#epList').innerHTML = trackList(shown, p.title, { playQueue: chrono, albumHead: 'Publicado', albumCol: t => t.album || '', empty: 'O feed desse podcast não respondeu agora.', emptyTitle: 'Sem episódios' });
  };
  drawList();
  $('#podSortBtn').onclick = () => { oldestFirst = !oldestFirst; drawList(); };
  $('#collPlay').onclick = () => { if (chrono.length) { const startIdx = oldestFirst ? 0 : chrono.length - 1; playList(chrono, startIdx, p.title); } };
};

VIEWS.offline = async (el) => {
  const l = tracksOf(S.acc.downloadedIds);
  el.innerHTML = collHeader({ kicker: 'No computador', title: 'Baixadas', desc: 'Tocam mesmo sem internet. Ficam guardadas na pasta do Lume Music no seu usuário do Windows.', meta: `${l.length} músicas${totalMin(l)}`, g: 'linear-gradient(135deg,#6FE3C1,#7CC8FF)', icon: 'download', actions: playBtns() })
    + trackList(l, 'Baixadas', { downloads: true, empty: 'Use o menu ⋯ de qualquer música e escolha “Baixar no computador”.', emptyTitle: 'Nenhuma música baixada' });
  bindPlayBtns(l, 'Baixadas');
};

VIEWS.replay = async (el) => {
  const a = S.acc;
  const plays = Object.values(a.playCounts).reduce((x, y) => x + y, 0);
  const mins = Math.round((a.totalListeningSeconds || 0) / 60);
  const top = Object.keys(a.playCounts).sort((x, y) => a.playCounts[y] - a.playCounts[x]).map(id => a.tracksById[id]).filter(Boolean).slice(0, 25);
  const byArt = {}; Object.keys(a.playCounts).forEach(id => { const t = a.tracksById[id]; if (t) { const n = mainArtist(t.artist); byArt[n] = (byArt[n] || 0) + a.playCounts[id]; } });
  const topArt = Object.keys(byArt).sort((x, y) => byArt[y] - byArt[x]).slice(0, 12);
  el.innerHTML = collHeader({ kicker: 'Seu Replay', title: 'O que você mais ouviu', desc: 'Somando o celular e o computador, desde o primeiro play.', g: 'linear-gradient(135deg,#AD8CFF,#7CC8FF)', icon: 'chart', actions: playBtns() })
    + `<button class="sec-link" id="clearListens">Limpar histórico de reprodução</button>
    <div class="stats"><div class="stat prism"><div class="stat-v">${mins.toLocaleString('pt-BR')}</div><div class="stat-l">minutos ouvidos</div></div>
      <div class="stat"><div class="stat-v">${plays.toLocaleString('pt-BR')}</div><div class="stat-l">plays</div></div>
      <div class="stat"><div class="stat-v">${a.playedFingerprints.length.toLocaleString('pt-BR')}</div><div class="stat-l">músicas diferentes</div></div>
      <div class="stat"><div class="stat-v">${a.favoriteIds.length.toLocaleString('pt-BR')}</div><div class="stat-l">curtidas</div></div></div>
    ${topArt.length ? `<section class="section">${secHead('Seus artistas')}<div class="shelf" id="rpArt"></div></section>` : ''}
    <section class="section">${secHead('Suas mais tocadas')}${trackList(top, 'Seu Replay', { albumHead: 'Plays', albumCol: t => a.playCounts[t.id] + (a.playCounts[t.id] === 1 ? ' play' : ' plays'), empty: 'Ouça algumas músicas e volte aqui.', emptyTitle: 'Ainda sem dados' })}</section>`;
  if ($('#rpArt')) renderArtistCards($('#rpArt'), topArt);
  bindPlayBtns(top, 'Seu Replay');
  $('#clearListens').onclick=async()=>{
    if(await dialog({title:'Limpar histórico de reprodução?',sub:'Isso remove as músicas recentes e as estatísticas nos aparelhos desta conta. As playlists e curtidas continuam salvas.',ok:'Limpar',danger:true}) && S.acc===a) {
      LumeLibrary.clearHistory(a); AccountLibrary.soon(); persist(true); render(false);
    }
  };
};

VIEWS.settings = async (el) => {
  const a = S.acc, pr = a.preferences;
  const lite = document.body.classList.contains('lite');
  const sw = (id, on) => `<button class="switch${on ? ' on' : ''}" id="${id}" role="switch" aria-checked="${on}"></button>`;
  const xf = pr.crossfadeSeconds;
  el.innerHTML = `<div class="page-head"><div><h1 class="page-title">${tr("Ajustes")}</h1><div class="page-sub">Lume Music para computador · versão ${APP_VERSION}</div></div></div>
  <div class="settings">
    <div class="set-card wide">${LocaleUI.controls()}</div>
    <div class="set-card wide">
      <div class="acct"><div class="avatar">${esc((firstName() || 'L').charAt(0).toUpperCase())}</div>
        <div style="min-width:0;flex:1"><div class="acct-name">${esc(a.userName || 'Sua conta')}</div><div class="acct-sub">Conectado a ${esc(a.sourceDevice || 'seu celular')}</div></div>
        <div class="plan-badge${a.access.isLifetime ? '' : ' trial'}" style="font-size:12.5px;padding:4px 12px">${esc(planLabel(a))}</div></div>
      <div class="field-row"><div><div class="fr-title">Seu nome</div><div class="fr-sub">Aparece na saudação e em “${esc(forYouLabel())}”</div></div><div class="fr-ctrl"><input class="input" id="setName" maxlength="40" value="${esc(a.userName || '')}" placeholder="Como quer ser chamado"></div></div>
      <div class="field-row"><div><div class="fr-title">Biblioteca da conta</div><div class="fr-sub" id="cloudStatus">${esc(AccountLibrary.label())}</div><div class="fr-sub">Use o QR apenas para trocar o vínculo.</div></div><div class="fr-ctrl"><button class="btn btn-ghost btn-sm" id="setRepair">${ic('qr')}Mostrar QR Code</button></div></div>
      <div class="field-row"><div><div class="fr-title">Desconectar este computador</div><div class="fr-sub">Remove a conta deste PC. Para usar de novo, é só ler o QR com o celular.</div></div><div class="fr-ctrl"><button class="btn btn-danger btn-sm" id="setUnpair">Desconectar</button></div></div>
    </div>
    <div class="set-col">
    <div class="set-card">
      <div class="set-card-title"><span class="set-icon" style="background:linear-gradient(135deg,#FF7BA9,#AD8CFF)">${ic('eq')}</span>Som</div>
      <div class="field-row"><div><div class="fr-title">Equalizador</div><div class="fr-sub" id="setEqProfileSub">Perfil atual: ${esc(pr.soundProfile || 'Natural')}</div></div><div class="fr-ctrl"><button class="btn btn-ghost btn-sm" id="setEq">Abrir</button></div></div>
      <div class="field-row"><div><div class="fr-title">Transição entre músicas</div><div class="fr-sub">“Inteligente” detecta o final suave e mistura sem silêncio</div></div><div class="fr-ctrl"><div class="seg" id="setXf">${[[0, 'Não'], [-1, 'Inteligente'], [3, '3 s'], [6, '6 s'], [9, '9 s']].map(([v, l]) => `<button data-v="${v}" class="${(v === -1 ? xf < 0 : xf === v) ? 'on' : ''}">${l}</button>`).join('')}</div></div></div>
      <div class="field-row"><div><div class="fr-title">Pular silêncio</div><div class="fr-sub">Corta silêncio morto só no começo e no fim da faixa</div></div><div class="fr-ctrl">${sw('setSkipSilence', !!pr.skipSilence)}</div></div>
      <div class="field-row"><div><div class="fr-title">Rádio inteligente</div><div class="fr-sub">Quando a fila acaba, continua com músicas parecidas</div></div><div class="fr-ctrl">${sw('setRadio', LS.get('autoRadio', true))}</div></div>
    </div>
    <div class="set-card">
      <div class="set-card-title"><span class="set-icon" style="background:linear-gradient(135deg,#AD8CFF,#7CC8FF)">${ic('moon')}</span>Aparência</div>
      <div class="field-row"><div><div class="fr-title">Tema</div><div class="fr-sub">Muda o fundo do app e do player. Capas, animações e Palcos mantêm suas cores.</div></div><div class="fr-ctrl"><div class="seg" id="setTheme">${[['dark', 'Escuro'], ['light', 'Claro'], ['system', 'Sistema']].map(([k, l]) => `<button data-v="${k}" class="${(pr.theme || 'dark') === k ? 'on' : ''}">${l}</button>`).join('')}</div></div></div>
      <div class="field-row"><div><div class="fr-title">Fundo com as cores da capa</div><div class="fr-sub">O app ganha o tom da música que está tocando</div></div><div class="fr-ctrl">${sw('setAmb', LS.get('ambient', true))}</div></div>
      <div class="field-row"><div><div class="fr-title">Modo leve</div><div class="fr-sub">Menos efeitos de vidro, para computadores mais simples</div></div><div class="fr-ctrl">${sw('setLite', lite)}</div></div>
    </div>
    </div>
    <div class="set-col">
    <div class="set-card">
      <div class="set-card-title"><span class="set-icon" style="background:linear-gradient(135deg,#FFB27A,#FF7BA9)">${ic('disc')}</span>Tocando agora</div>
      <div class="field-row"><div><div class="fr-title">Palco</div></div><div class="fr-ctrl"><select id="setStage" class="input" aria-label="Palco" style="width:180px;height:36px">${stageOptions()}</select></div></div>
      <div class="field-row"><div><div class="fr-title">Disco de vinil</div><div class="fr-sub">Edição do disco no toca-discos</div></div><div class="fr-ctrl"><select class="input" id="setVinyl" style="width:180px;height:36px">${VINYL_EDITIONS.map(v => `<option${vinylEd() === v ? ' selected' : ''}>${v}</option>`).join('')}</select></div></div>
    </div>
    <div class="set-card">
      <div class="set-card-title"><span class="set-icon" style="background:linear-gradient(135deg,#6FE3C1,#7CC8FF)">${ic('keyboard')}</span>Atalhos do teclado</div>
      <div class="kbd-grid">${[['Tocar / pausar', 'Espaço'], ['Próxima / anterior', 'Ctrl ← →'], ['Avançar / voltar 5 s', '← →'], ['Volume', '↑ ↓'], ['Mudo', 'M'], ['Buscar', 'Ctrl K'], ['Tocando agora', 'F'], ['Letra', 'L'], ['A seguir', 'Q'], ['Aleatório', 'S'], ['Repetir', 'R'], ['Curtir', 'Ctrl D'], ['Voltar a tela', 'Alt ←']].map(([l, k]) => `<div class="kbd-row"><span>${l}</span><kbd>${k}</kbd></div>`).join('')}</div>
    </div>
    </div>
    <div class="set-card wide">
      <div class="set-card-title"><span class="set-icon" style="background:var(--prism)">${ic('spark')}</span>Sobre</div>
      <div class="field-row"><div><div class="fr-title">Lume Music para computador</div><div class="fr-sub">Versão ${APP_VERSION} (build ${APP_BUILD}) · Windows 7, 8, 10 e 11 · Desenvolvido por A.A · Demerzel Studio</div></div><div class="fr-ctrl" style="display:flex;align-items:center;gap:10px"><button class="btn btn-ghost btn-sm" id="setCheckUpdate">${ic('download')}Buscar e baixar atualização</button><span class="plan-badge">${esc(planLabel(a))}</span></div></div>
    </div>
  </div>`;
  for (const key of ['desktopLanguage','desktopCountry']) {
    $('#'+key).onchange = e => { LS.set(key, e.target.value);
      LocaleUI=readDesktopLocale();
      GENRES=LocaleUI.genres(BASE_GENRES);
      MIXES=LocaleUI.mixes(BASE_MIXES);
      COUNTRIES=countryChoices();
      S.cache={};
      for(const entry of H.stack) if(entry.v==='explore') delete entry.p.c;
      paintChrome();
      render(false); };
  }
  $('#setName').onchange = (e) => { a.userName = e.target.value.trim(); paintChrome(); persist(); toast('Nome salvo', 'check'); };
  $('#setRepair').onclick = () => showGate(true);
  $('#setUnpair').onclick = async () => {
    if (!await dialog({ title: 'Desconectar este computador?', sub: 'A conta sai deste PC. As músicas baixadas continuam na pasta, e você volta lendo o QR com o celular.', ok: 'Desconectar', danger: true })) return;
    try { S.wantPlay = false; clearTimeout(loadTimer); endMix(); activeDeck().pause(); } catch (_) {}
    S.playing = false;
    clearTimeout(saveT);
    const res = await fetch('/api/state',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({paired:false,linkVersion:2})}).catch(()=>null);
    if (!res?.ok) { toast('Não foi possível guardar a biblioteca. Tente novamente.','close'); return; }
    S.acc = null;
    location.reload();
  };
  $('#setEq').onclick = openEq;
  $$('#setXf button').forEach(b => b.onclick = () => { pr.crossfadeSeconds = +b.dataset.v; $$('#setXf button').forEach(x => x.classList.toggle('on', x === b)); persist(); });
  $('#setSkipSilence').onclick = (e) => { pr.skipSilence = !pr.skipSilence; e.currentTarget.classList.toggle('on', pr.skipSilence); e.currentTarget.setAttribute('aria-checked', String(pr.skipSilence)); resetSilenceMeter(S.cur ? S.cur.id : ''); persist(); };
  $('#setRadio').onclick = (e) => { const on = !LS.get('autoRadio', true); LS.set('autoRadio', on); e.currentTarget.classList.toggle('on', on); };
  $('#setStage').onchange = e => {
    const mode = Number(e.target.value);
    if (!STAGE_IDS.includes(mode)) return;
    S.acc.stage = {mode, at:Math.max(Date.now(), (S.acc.stage?.at || 0)+1)};
    persist(true);
    S.stageMode = ({1:'vinyl',3:'tape'})[mode] || 'cover';
    LS.set('stageMode', S.stageMode);
  };
  $('#setVinyl').onchange = (e) => { S.vinylEd = e.target.value; LS.set('vinylEd', S.vinylEd); vinylCache = null; };
  $$('#setTheme button').forEach(b => b.onclick = () => { pr.theme = b.dataset.v; applyTheme(); $$('#setTheme button').forEach(x => x.classList.toggle('on', x === b)); persist(); });
  $('#setAmb').onclick = (e) => { const on = !LS.get('ambient', true); LS.set('ambient', on); e.currentTarget.classList.toggle('on', on); setAmbient(S.cur && S.cur.artworkURL); };
  $('#setLite').onclick = (e) => { const on = !document.body.classList.contains('lite'); document.body.classList.toggle('lite', on); LS.set('lite', on); e.currentTarget.classList.toggle('on', on); };
  $('#setCheckUpdate').onclick = async () => {
    const btn = $('#setCheckUpdate');
    const saved=btn.innerHTML;btn.disabled=true;btn.textContent='Consultando site e GitHub…';
    try { await checkAppUpdate(true); } finally { btn.disabled=false;btn.innerHTML=saved; }
  };
};

// ---------------------------------------------------------------- Atualizações (controladas pelo painel)
let activeUpdateOffer = null;
function updateDeferKey(info) {
  return 'update.postponed.' + (info.build > 0 ? info.build : ('v.' + info.versionName));
}
function showUpdateModal(info) {
  activeUpdateOffer = info;
  $('#updTitle').textContent = `Nova versão ${info.versionName} disponível`;
  $('#updSub').textContent = 'Suas curtidas, playlists e músicas baixadas continuam intactas após atualizar.';
  const notes = $('#updNotes');
  if (info.notes) { notes.textContent = info.notes; notes.classList.remove('hidden'); }
  else { notes.textContent = ''; notes.classList.add('hidden'); }
  const st = $('#updStatus'); st.textContent = ''; st.classList.add('hidden');
  $('#updBrowser').classList.add('hidden');
  $('#updLater').classList.toggle('hidden', !!info.mandatory);
  const nowBtn = $('#updNow'); nowBtn.disabled = false; nowBtn.innerHTML = `${ic('download')}Atualizar agora`;
  $('#updateModal').classList.remove('hidden');
}
async function checkAppUpdate(manual = false) {
  if(!manual && (!$('#updateModal').classList.contains('hidden')||document.hidden||$('#setCheckUpdate')?.disabled))return;
  const res = await getJSON('/api/app/update' + (manual ? '?manual=1' : ''), null);
  if (!res || res.offline || !res.ok) {
    if (manual) toast('Não foi possível verificar as atualizações.', 'close');
    return;
  }
  if (!res.available) {
    if (manual) toast(`Você já está na versão mais recente (${APP_VERSION}).`, 'check');
    return;
  }
  const deferUntil = LS.get(updateDeferKey(res), 0);
  if (!manual && !res.mandatory && Date.now() < deferUntil) return;
  if(!manual && !$('#updateModal').classList.contains('hidden'))return;
  showUpdateModal(res);
  const status = $('#updStatus');
  status.textContent='Baixando e verificando a atualização…'; status.classList.remove('hidden');
  try {
    const staged=await fetch('/api/app/update/install',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({url:res.url,prepareOnly:true})});
    if(!staged.ok || !(await staged.json()).ready) throw Error();
    if(activeUpdateOffer===res && !$('#updNow').disabled) status.textContent='Atualização verificada. Clique em Atualizar agora para instalar.';
  } catch (_) {
    if(activeUpdateOffer===res && !$('#updNow').disabled) status.textContent='Não foi possível preparar a atualização. Clique em Atualizar agora para tentar novamente.';
  }
}
async function runAppUpdateInstall(openBrowser = false) {
  if (!activeUpdateOffer || !activeUpdateOffer.url) return;
  const nowBtn = $('#updNow'), st = $('#updStatus'), brBtn = $('#updBrowser');
  nowBtn.disabled = true;
  st.textContent = openBrowser ? 'Abrindo download no navegador…' : 'Baixando o instalador oficial… aguarde um instante.';
  st.classList.remove('hidden');
  try {
    const r = await fetch('/api/app/update/install', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: activeUpdateOffer.url, openBrowser }),
    });
    if (!r.ok) throw new Error(await r.text());
    const data = await r.json();
    if (data.launched) {
      st.textContent = 'Instalador aberto! Siga na tela do instalador para concluir a atualização.';
      toast('Instalador da atualização iniciado', 'download');
    } else {
      st.textContent = 'Download aberto no seu navegador.';
      if (!activeUpdateOffer.mandatory) $('#updateModal').classList.add('hidden');
    }
  } catch (_) {
    st.textContent = 'Não foi possível baixar automaticamente. Você pode baixar pelo navegador.';
    brBtn.classList.remove('hidden');
    nowBtn.disabled = false;
  }
}

// ---------------------------------------------------------------- Chrome (barra lateral, player)
function paintChrome() {
  const a = S.acc;
  $('#navForYou').textContent = forYouLabel();
  $('#profileName').textContent = a.userName || 'Sua conta';
  $('#avatar').textContent = (firstName() || 'L').charAt(0).toUpperCase();
  const b = $('#planBadge'); b.textContent = planLabel(a); b.classList.toggle('trial', !a.access.isLifetime);
  $('#syncText').textContent = a.sourceDevice ? 'Conectado · ' + a.sourceDevice : 'Conectado';
  renderSidePlaylists();
}
function renderSidePlaylists() {
  const box = $('#sidePlaylists'), pls = S.acc.playlists;
  if (!pls.length) { box.innerHTML = '<div class="side-empty">Crie uma playlist com o + ou pelo menu de qualquer música.</div>'; return; }
  box.innerHTML = pls.map(p => { const t = tracksOf(p.trackIds); const cover = customArt("playlist:"+p.id) || (t[0] && t[0].artworkURL) || p.artworkURL; return `<button class="pl-link${route().v === 'playlist' && route().p.id === p.id ? ' on' : ''}" data-pl="${esc(p.id)}" title="${esc(p.name)}"><span class="pl-mini">${cover ? `<img src="${esc(cover)}" alt="">` : ic('library')}</span><span class="pl-link-text"><span class="pl-link-name" style="display:block">${esc(p.name)}</span><span class="pl-link-sub" style="display:block">Playlist · ${t.length}</span></span></button>`; }).join('');
  $$('.pl-link', box).forEach(b => b.onclick = () => go('playlist', { id: b.dataset.pl }));
}
function applyTheme() {
  const t = S.acc ? S.acc.preferences.theme : 'dark';
  const dark = t === 'system' ? !(window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches) : t !== 'light';
  document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
  const btn = $('#btnTheme');
  btn.innerHTML = ic(dark ? 'moon' : 'sun');
  btn.title = dark ? 'Mudar para modo claro' : 'Mudar para modo escuro';
  btn.setAttribute('aria-label', btn.title);
  if (typeof window.syncStudioTheme === 'function') window.syncStudioTheme();
}
let ambFlip = false, ambUrl = '';
function setAmbient(url) {
  const on = LS.get('ambient', true) && url;
  const A = $('#ambA'), B = $('#ambB');
  if (!on) { A.classList.remove('on'); B.classList.remove('on'); ambUrl = ''; return; }
  url = hiRes(url);
  if (url === ambUrl) return;
  ambUrl = url;
  const img = new Image();
  img.onload = () => { if (ambUrl !== url) return; ambFlip = !ambFlip; const x = ambFlip ? A : B, y = ambFlip ? B : A; x.style.backgroundImage = `url("${url}")`; x.classList.add('on'); y.classList.remove('on'); };
  img.src = url;
}

function onTrackChanged() {
  const t = S.cur; if (!t) return;
  const art = hiRes(t.artworkURL);
  $('#plArt').src = art || '/favicon.png';
  $('#plTitle').textContent = t.title; $('#plTitle').title = t.title;
  $('#plArtist').innerHTML = `${isLive(t) ? '<span class="live">AO VIVO</span> ' : ''}<a data-artist="${esc(mainArtist(t.artist))}">${esc(t.artist || '')}</a>`;
  $('#stageTitle').textContent = t.title; $('#stageArtist').textContent = t.artist || '';
  $('#stageContext').textContent = S.ctx || 'Tocando agora';
  $('#stageCover').src = art || '/favicon.png';
  $('#stageBg').style.backgroundImage = art ? `url("${art}")` : '';
  setAmbient(t.artworkURL);
  document.title = `${t.title} · ${t.artist} — Lume Music`;
  $$('.trow, .card, .station').forEach(r => r.classList.toggle('playing', r.dataset.id === t.id));
  const live = isLive(t);
  $('#seek').classList.toggle('live-bar', live); $('#sSeek').classList.toggle('live-bar', live);
  paintPlayState(); paintModes(); paintFavs(); renderSidePanel(); loadLyrics(t); mediaSession(t);
  if (!$('#stage').classList.contains('hidden')) syncStageMode();
}
function paintPlayState() {
  const pIc = ic(S.playing ? 'pause' : 'play');
  $('#btnPlay').innerHTML = pIc; $('#sPlay').innerHTML = pIc;
  document.body.classList.toggle('paused', !S.playing);
  $$('.trow.playing .eqbars, .hero-kicker .eqbars').forEach(() => {});
  if ('mediaSession' in navigator) navigator.mediaSession.playbackState = S.playing ? 'playing' : 'paused';
}
function paintModes() {
  [['#btnShuffle', '#sShuffle']].forEach(([a, b]) => { $(a).classList.toggle('on', S.shuffle); $(b).classList.toggle('on', S.shuffle); });
  const r = ic(S.repeat === 'one' ? 'repeat1' : 'repeat');
  ['#btnRepeat', '#sRepeat'].forEach(s => { $(s).innerHTML = r; $(s).classList.toggle('on', S.repeat !== 'off'); });
}
function paintVolume() {
  const v = S.muted ? 0 : S.vol;
  $('#volFill').style.width = (v * 100) + '%'; $('#volKnob').style.left = (v * 100) + '%';
  $('#btnMute').innerHTML = ic(v === 0 ? 'vol0' : 'vol');
}

// Barras de arrastar (progresso / volume)
function makeBar(el, o) {
  let drag = false;
  const frac = (e) => { const r = el.getBoundingClientRect(); return clamp((e.clientX - r.left) / r.width, 0, 1); };
  el.addEventListener('pointerdown', (e) => { if (el.classList.contains('live-bar')) return; drag = true; el.classList.add('drag'); el.setPointerCapture(e.pointerId); o.move(frac(e)); });
  el.addEventListener('pointermove', (e) => { if (o.hover) o.hover(frac(e), e); if (drag) o.move(frac(e)); });
  const end = (e) => { if (!drag) return; drag = false; el.classList.remove('drag'); o.end(frac(e)); };
  el.addEventListener('pointerup', end); el.addEventListener('pointercancel', end);
  return { get dragging() { return drag; } };
}
let seekPreview = null;
function curDur() { const d = activeDeck(); return d && isFinite(d.duration) && d.duration > 0 ? d.duration : (S.cur && S.cur.duration) || 0; }
const seekBars = [['#seek', '#seekFill', '#seekKnob'], ['#sSeek', '#sSeekFill', '#sSeekKnob']].map(([b]) => makeBar($(b), {
  move: (f) => { seekPreview = f; },
  hover: (f) => { const tip = $('#seekTip'); if (tip && b === '#seek') { tip.textContent = fmt(f * curDur()); tip.style.left = (f * 100) + '%'; } },
  end: (f) => { const d = activeDeck(), dur = curDur(); if (d && dur) { if (d.getAttribute('src')) { endMix(); d.currentTime = f * dur; } else S.resumeAt = f * dur; } seekPreview = null; persist(); },
}));
makeBar($('#volBar'), { move: (f) => setVolume(f), end: (f) => setVolume(f) });

// ---------------------------------------------------------------- Painel lateral: fila e letra
function openSide(tab) {
  const open = document.body.classList.contains('side-open');
  if (open && S.sideTab === tab) { document.body.classList.remove('side-open'); $('#btnQueue').classList.remove('on'); $('#btnLyrics').classList.remove('on'); return; }
  S.sideTab = tab; document.body.classList.add('side-open');
  $$('#spSeg button').forEach(b => b.classList.toggle('on', b.dataset.tab === tab));
  $('#btnQueue').classList.toggle('on', tab === 'queue'); $('#btnLyrics').classList.toggle('on', tab === 'lyrics');
  renderSidePanel();
}
function queueRow(t, i, now) {
  return `<div class="qrow${now ? ' now' : ''}" data-q="${i}" draggable="false"><img draggable="false" src="${esc(t.artworkURL || '')}" alt=""><div class="tr-text"><div class="tr-title">${esc(t.title)}</div><div class="tr-artist">${esc(t.artist || '')}</div></div>${now ? eqbars.replace('eqbars', 'eqbars show') : `<button class="row-grip" aria-label="Reordenar" title="Arraste para mover ou use as teclas de direção"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M4 12h16M4 17h16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg></button><button class="row-remove" aria-label="Tirar da fila" title="Tirar da fila"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 6h16m-11 0V3h6v3M6 6l1 14h10l1-14M10 10v6m4-6v6" stroke="currentColor" stroke-width="2" fill="none"/></svg></button>`}</div>`;
}
function renderSidePanel() {
  if (!document.body.classList.contains('side-open')) { renderStageSide(); return; }
  const body = $('#spBody');
  if (S.sideTab === 'lyrics') { body.innerHTML = `<div class="lyr-panel">${lyricsHTML()}</div>`; bindLyrics(body); renderStageSide(); return; }
  const up = S.queue.slice(S.idx + 1);
  body.innerHTML = (S.cur ? `<div class="sp-label">Tocando agora</div>${queueRow(S.cur, S.idx, true)}` : '')
    + `<div class="sp-label"><span>A seguir${S.ctx ? ' · ' + esc(S.ctx) : ''}</span>${up.length ? '<button id="qClear">Limpar</button>' : ''}</div>`
    + (up.length ? up.slice(0, 120).map((t, k) => queueRow(t, S.idx + 1 + k, false)).join('') : `<div class="lyr-empty">A fila está vazia.<br>${LS.get('autoRadio', true) ? 'O rádio inteligente continua com músicas parecidas.' : ''}</div>`);
  if ($('#qClear')) $('#qClear').onclick = () => { S.queue = S.queue.slice(0, S.idx + 1); S.orig = null; renderSidePanel(); persist(); };
  bindQueue(body);
  renderStageSide();
}
function reorderUpcoming(from,to){
  if(![from,to].every(i=>Number.isInteger(i)&&i>S.idx&&i<S.queue.length)||from===to)return;
  S.queue.splice(to,0,S.queue.splice(from,1)[0]);
  S.prewarmId=null;
  renderSidePanel();persist()
}
function bindQueue(body) {
  const rows=$$('.qrow:not(.now)',body);
  rows.forEach(r=>{
    const i=+r.dataset.q,track=S.queue[i],grip=r.querySelector('.row-grip');
    const valid=()=>r.isConnected&&S.queue[i]===track&&i>S.idx;
    const drop=()=>{if(!valid())return;S.queue.splice(i,1);S.prewarmId=null;renderSidePanel();persist()};
    let pointer=null,block=0;
    r.onclick=e=>{
      if(Date.now()<block||!valid())return;
      if(e.target.closest('.row-grip')){grip.focus();return}
      if(e.target.closest('.row-remove')){drop();return}
      S.idx=i;playCurrent()
    };
    r.oncontextmenu=e=>{e.preventDefault();e.stopPropagation();if(valid())trackMenu(track,e,null)};
    grip.onkeydown=e=>{
      if(!valid())return;
      if(e.key==='Delete'){e.preventDefault();e.stopPropagation();drop();return}
      if(e.key!=='ArrowUp'&&e.key!=='ArrowDown')return;
      e.preventDefault();e.stopPropagation();
      const to=i+(e.key==='ArrowUp'?-1:1);
      if(!rows.some(n=>+n.dataset.q===to))return;
      reorderUpcoming(i,to);body.querySelector('[data-q="'+to+'"] .row-grip')?.focus()
    };
    r.onpointerdown=e=>{
      if(!valid()||e.button!==0||!e.isPrimary||e.target.closest('.row-remove'))return;
      pointer={id:e.pointerId,x:e.clientX,y:e.clientY,move:!!e.target.closest('.row-grip')||e.pointerType==='mouse',grip:!!e.target.closest('.row-grip'),to:i,start:body.scrollTop};
      if(pointer.grip)grip.focus({preventScroll:true})
    };
    r.onpointermove=e=>{
      if(!pointer||e.pointerId!==pointer.id)return;
      const d=pointer,dy=e.clientY-d.y,dx=e.clientX-d.x;
      if(!d.axis){
        if(Math.max(Math.abs(dy),Math.abs(dx))<7)return;
        if(!d.move&&Math.abs(dy)>=Math.abs(dx)){pointer=null;return}
        d.axis=d.grip||Math.abs(dy)>Math.abs(dx)?'move':'remove';
        r.setPointerCapture(d.id);
      }
      e.preventDefault();
      if(d.axis==='move'){
        const rect=body.getBoundingClientRect();
        if(e.clientY<rect.top+24)body.scrollTop-=12;
        if(e.clientY>rect.bottom-24)body.scrollTop+=12;
        const offset=dy+body.scrollTop-d.start;
        d.to=clamp(i+Math.round(offset/r.offsetHeight),+rows[0].dataset.q,+rows[rows.length-1].dataset.q);
        r.classList.add('queue-lift');r.style.transform='translateY('+offset+'px)';
        rows.forEach(n=>{const j=+n.dataset.q;if(n!==r)n.style.transform=j>i&&j<=d.to?'translateY(-100%)':j<i&&j>=d.to?'translateY(100%)':''})
      }else{
        if(isLive(track))return; d.dx=dx;swipeHint(r,dx);

        r.classList.add('queue-swipe')
      }
    };
    const end=e=>{
      if(!pointer||e.pointerId!==pointer.id||e.type==='lostpointercapture'&&e.target!==r)return;
      const d=pointer;pointer=null;
      if(!d.axis)return;
      block=Date.now()+400;
      rows.forEach(n=>{n.style.transform='';n.classList.remove('queue-lift','queue-swipe','swipe-left','swipe-right','swipe-ready')});
      if(e.type!=='pointerup'||!valid())return;
      if(d.axis==='move')reorderUpcoming(i,d.to);
      else if(Math.abs(d.dx)>=64)swipeAction(track,d.dx,e);
      else grip.focus({preventScroll:true})
    };
    r.onpointerup=r.onpointercancel=r.onlostpointercapture=end
  });
}

// ---------------------------------------------------------------- Letras
async function loadLyrics(t) {
  if (S.lyricsFor === t.id) return;
  S.lyricsFor = t.id; S.lyrics = []; S.lyricsSynced = false; lyrIdx = -2;
  if (isLive(t) || t.sourceService === 'Podcast') { renderSidePanel(); return; }
  renderSidePanel();
  const d = await getJSON(`/api/lyrics?title=${encodeURIComponent(t.title)}&artist=${encodeURIComponent(t.artist)}`, { found: false });
  if (S.lyricsFor !== t.id) return;
  if (d && d.syncedLyrics) {
    S.lyrics = String(d.syncedLyrics).split('\n').map(l => { const m = l.match(/\[(\d+):(\d+(?:\.\d+)?)\]\s*(.*)/); return m ? { t: +m[1] * 60 + parseFloat(m[2]), text: m[3].trim() } : null; }).filter(x => x && x.text);
    S.lyricsSynced = S.lyrics.length > 0;
  } else if (d && d.plainLyrics) {
    S.lyrics = String(d.plainLyrics).split('\n').map(x => x.trim()).filter(Boolean).map(text => ({ t: -1, text }));
  }
  lyrIdx = -2; renderSidePanel();
}
function lyricsHTML() {
  if (!S.cur) return `<div class="lyr-empty">${ic('lyrics')}<br>Toque uma música para ver a letra.</div>`;
  if (S.lyricsFor === S.cur.id && !S.lyrics.length) return `<div class="lyr-empty">${ic('lyrics')}<br>${isLive(S.cur) ? 'Rádio ao vivo não tem letra.' : 'Não achamos a letra desta música.'}</div>`;
  return S.lyrics.map((l, i) => `<div class="lyr-line" data-l="${i}">${esc(l.text)}</div>`).join('') + (S.lyricsSynced ? '' : '<div class="lyr-empty" style="padding-top:18px">Letra sem sincronia de tempo.</div>');
}
function bindLyrics(root) {
  if (!S.lyricsSynced) return;
  $$('.lyr-line', root).forEach(el => el.onclick = () => {
    const l = S.lyrics[+el.dataset.l];
    if (l && l.t >= 0) { activeDeck().currentTime = l.t; syncLyrics(l.t); }
  });
  // Reopening the lyrics while paused must also restore the current verse.
  lyrIdx = -2;
  syncLyrics(activeDeck().currentTime || 0);
}
let lyrIdx = -2;
function syncLyrics(cur) {
  if (!S.lyricsSynced) return;
  let k = -1;
  for (let i = 0; i < S.lyrics.length; i++) { if (S.lyrics[i].t <= cur + 0.18) k = i; else break; }
  if (k === lyrIdx) return;
  lyrIdx = k;
  [$('#spBody'), $('#stageLyrics')].forEach(root => {
    if (!root) return;
    $$('.lyr-line', root).forEach(el => { const i = +el.dataset.l; el.classList.toggle('on', i === k); el.classList.toggle('past', i < k);
      if (i === k) el.setAttribute('aria-current', 'true'); else el.removeAttribute('aria-current'); });
    const on = root.querySelector('.lyr-line.on');
    if (on && root.offsetParent !== null) { const top = on.offsetTop - root.clientHeight * 0.38; root.scrollTo({ top, behavior: 'smooth' }); }
  });
}

// ---------------------------------------------------------------- Tocando agora (palco)
const vinylEd = () => S.vinylEd || (VINYL_EDITIONS.indexOf(S.acc.preferences.vinylEdition) >= 0 ? S.acc.preferences.vinylEdition : VINYL_EDITIONS[0]);
const tapeStyle = () => S.tapeStyle || (TAPE_STYLES.indexOf(S.acc.preferences.cassetteStyle) >= 0 ? S.acc.preferences.cassetteStyle : TAPE_STYLES[0]);
function openStage(mode) {
  if (S.cur && !mode && window.openStudio) return window.openStudio(false);
  if (!S.cur) { toast('Escolha uma música primeiro', 'play'); return; }
  if (mode) { S.stageMode = mode; LS.set('stageMode', mode); }
  const st = $('#stage'); st.classList.remove('hidden', 'closing');
  syncStageMode(); renderStageSide(); lyrIdx = -2;
}
function openPalcos() {
  if (!S.cur) {
    const fallback = tracksOf(S.acc?.recentIds || [])[0] || S.feed?.topBrazil?.[0] || S.feed?.topGlobal?.[0];
    if (fallback) playList([fallback], 0, 'Palcos');
    else { toast('Escolha uma música para ver os Palcos', 'play'); return; }
  }
  closeStage();
  if (window.openStudio) window.openStudio(true);
  else openStage();
}
function closeStage() { const st = $('#stage'); if (st.classList.contains('hidden')) return; st.classList.add('closing'); setTimeout(() => { st.classList.add('hidden'); st.classList.remove('closing'); }, 280); }
function syncStageMode() {
  const m = S.stageMode;
  $$('#stageModes button').forEach(b => b.classList.toggle('on', b.dataset.mode === m));
  $('#cover3d').classList.toggle('hidden', m !== 'cover');
  $('#stageCanvas').classList.toggle('hidden', m === 'cover');
  const tools = $('#stageTools');
  const chipRow = (list, cur, key, title) => list.map(v => `<button class="chip${v === cur ? ' on' : ''}" data-${key}="${esc(v)}">${esc(title ? title(v) : v)}</button>`).join('');
  if (m === 'vinyl') tools.innerHTML = `<button class="chip${S.rpm45 ? ' on' : ''}" id="tRpm">${S.rpm45 ? '45 RPM' : '33⅓ RPM'}</button>` + chipRow(VINYL_EDITIONS, vinylEd(), 'ed');
  else if (m === 'tape') tools.innerHTML = chipRow(TAPE_STYLES, tapeStyle(), 'tp');
  else tools.innerHTML = '';
  if ($('#tRpm')) $('#tRpm').onclick = () => { S.rpm45 = !S.rpm45; const d = activeDeck(); if (d) d.playbackRate = S.rpm45 ? 1.15 : 1; syncStageMode(); };
  $$('[data-ed]', tools).forEach(b => b.onclick = () => { S.vinylEd = b.dataset.ed; LS.set('vinylEd', S.vinylEd); vinylCache = null; syncStageMode(); });
  $$('[data-tp]', tools).forEach(b => b.onclick = () => { S.tapeStyle = b.dataset.tp; LS.set('tapeStyle', S.tapeStyle); syncStageMode(); });
  sizeCanvas();
}
function renderStageSide() {
  const box = $('#stageLyrics'); if (!box || $('#stage').classList.contains('hidden')) return;
  if (S.cur && S.lyrics.length) { box.innerHTML = lyricsHTML(); bindLyrics(box); return; }
  const up = S.queue.slice(S.idx + 1, S.idx + 9);
  box.innerHTML = `<div class="sp-label" style="color:rgba(255,255,255,.55);padding-left:6px">${S.lyricsFor === (S.cur && S.cur.id) ? 'A seguir' : 'Carregando a letra…'}</div><div class="stage-upnext">${up.map((t, k) => queueRow(t, S.idx + 1 + k, false)).join('') || '<div class="lyr-empty">A fila acaba aqui.</div>'}</div>`;
  bindQueue(box);
}
// Brilho da capa e do vinil seguindo o mouse (o "girar o celular" do computador)
let tiltX = 0, tiltY = 0, tiltTX = 0, tiltTY = 0;
$('#stage').addEventListener('mousemove', (e) => { tiltTX = (e.clientX / window.innerWidth - 0.5) * 2; tiltTY = (e.clientY / window.innerHeight - 0.5) * 2; });
$('#stage').addEventListener('mouseleave', () => { tiltTX = 0; tiltTY = 0; });

const cv = $('#stageCanvas'); let cx2 = cv.getContext('2d'), CW = 0, CH = 0, DPR = 1;
function sizeCanvas() {
  const r = cv.getBoundingClientRect(); if (!r.width) return;
  DPR = Math.min(2, window.devicePixelRatio || 1);
  CW = r.width; CH = r.height - 44;
  cv.width = Math.round(r.width * DPR); cv.height = Math.round(r.height * DPR);
  cx2.setTransform(DPR, 0, 0, DPR, 0, 0);
  vinylCache = null;
}
window.addEventListener('resize', debounce(() => { sizeCanvas(); moveNavIndicator(); }, 120));
const coverImg = new Image(); coverImg.crossOrigin = 'anonymous'; let coverSrc = '';
function rr(c, x, y, w, h, r) { c.beginPath(); c.moveTo(x + r, y); c.arcTo(x + w, y, x + w, y + h, r); c.arcTo(x + w, y + h, x, y + h, r); c.arcTo(x, y + h, x, y, r); c.arcTo(x, y, x + w, y, r); c.closePath(); }
let spin = 0, armAng = 0.05, reelL = 0, reelR = 0, vuL = 0, vuR = 0, lastTs = 0, vinylCache = null, smooth = new Float32Array(64);
function level(from, to) { if (!freq || !S.playing) return 0; let s = 0; for (let i = from; i < to; i++) s += freq[i]; return s / ((to - from) * 255); }
function vinylDisc(R) {
  const key = vinylEd() + '|' + Math.round(R);
  if (vinylCache && vinylCache.key === key) return vinylCache.c;
  const c = document.createElement('canvas'); const s = Math.ceil(R * 2 * DPR); c.width = c.height = s;
  const g = c.getContext('2d'); g.scale(DPR, DPR); g.translate(R, R);
  const ed = vinylEd(); let base;
  if (ed === 'Ouro Limitado') base = ['#F5D67B', '#B8862F', '#6E4E14'];
  else if (ed === 'Mármore Branco') base = ['#FFFFFF', '#E4E1EA', '#BDB8C8'];
  else if (ed === 'Cristal Prisma') base = null;
  else base = ['#26262E', '#141418', '#08080B'];
  if (base) { const rg = g.createRadialGradient(0, 0, R * 0.2, 0, 0, R); rg.addColorStop(0, base[0]); rg.addColorStop(0.55, base[1]); rg.addColorStop(1, base[2]); g.fillStyle = rg; }
  else { const cg = g.createLinearGradient(-R, -R, R, R); cg.addColorStop(0, 'rgba(255,178,122,.85)'); cg.addColorStop(.35, 'rgba(255,123,169,.85)'); cg.addColorStop(.7, 'rgba(173,140,255,.85)'); cg.addColorStop(1, 'rgba(124,200,255,.85)'); g.fillStyle = cg; }
  g.beginPath(); g.arc(0, 0, R, 0, Math.PI * 2); g.fill();
  const light = ed === 'Mármore Branco' || ed === 'Ouro Limitado';
  for (let r = R * 0.36; r < R * 0.985; r += 1.6) { g.strokeStyle = light ? `rgba(0,0,0,${0.035 + Math.random() * 0.04})` : `rgba(255,255,255,${0.025 + Math.random() * 0.035})`; g.lineWidth = 0.8; g.beginPath(); g.arc(0, 0, r, 0, Math.PI * 2); g.stroke(); }
  [0.52, 0.68, 0.84].forEach(f => { g.strokeStyle = light ? 'rgba(0,0,0,.12)' : 'rgba(0,0,0,.45)'; g.lineWidth = 2.2; g.beginPath(); g.arc(0, 0, R * f, 0, Math.PI * 2); g.stroke(); });
  g.strokeStyle = 'rgba(255,255,255,.12)'; g.lineWidth = 1.5; g.beginPath(); g.arc(0, 0, R - 0.75, 0, Math.PI * 2); g.stroke();
  vinylCache = { key, c };
  return c;
}
function drawVinyl(c, W, H, dt) {
  if (S.playing) spin = (spin + (S.rpm45 ? 270 : 200) * dt) % 360;
  const bh = Math.min(H * 0.92, W * 0.66), bw = bh * 1.34, bx = (W - bw) / 2, by = (H - bh) / 2;
  // base do toca-discos
  const pg = c.createLinearGradient(bx, by, bx, by + bh); pg.addColorStop(0, '#2A2A31'); pg.addColorStop(1, '#141418');
  c.save(); c.shadowColor = 'rgba(0,0,0,.6)'; c.shadowBlur = 60; c.shadowOffsetY = 30; rr(c, bx, by, bw, bh, 26); c.fillStyle = pg; c.fill(); c.restore();
  rr(c, bx + 1, by + 1, bw - 2, bh - 2, 25); c.strokeStyle = 'rgba(255,255,255,.08)'; c.lineWidth = 1; c.stroke();
  const cx = bx + bh * 0.52, cy = by + bh / 2, R = bh * 0.43;
  // prato
  c.beginPath(); c.arc(cx, cy, R * 1.03, 0, Math.PI * 2); c.fillStyle = '#0c0c0f'; c.fill();
  c.save(); c.translate(cx, cy); c.rotate(spin * Math.PI / 180);
  c.drawImage(vinylDisc(R), -R, -R, R * 2, R * 2);
  const lr = R * 0.33;
  c.save(); c.beginPath(); c.arc(0, 0, lr, 0, Math.PI * 2); c.clip();
  if (coverImg.complete && coverImg.naturalWidth) c.drawImage(coverImg, -lr, -lr, lr * 2, lr * 2); else { c.fillStyle = '#FF7BA9'; c.fill(); }
  c.restore();
  c.beginPath(); c.arc(0, 0, lr, 0, Math.PI * 2); c.strokeStyle = 'rgba(0,0,0,.35)'; c.lineWidth = 2; c.stroke();
  c.restore();
  c.beginPath(); c.arc(cx, cy, 5, 0, Math.PI * 2); c.fillStyle = '#D9D9E0'; c.fill();
  // reflexo que segue o mouse
  const ang = Math.atan2(tiltY, tiltX || 0.0001) + Math.PI;
  c.save(); c.translate(cx, cy); c.rotate(ang + Math.PI * 0.25);
  const sh = c.createLinearGradient(-R, 0, R, 0);
  sh.addColorStop(0, 'rgba(255,255,255,0)'); sh.addColorStop(0.44, 'rgba(255,255,255,.0)'); sh.addColorStop(0.5, `rgba(255,255,255,${0.1 + Math.hypot(tiltX, tiltY) * 0.06})`); sh.addColorStop(0.56, 'rgba(255,255,255,0)'); sh.addColorStop(1, 'rgba(255,255,255,0)');
  c.beginPath(); c.arc(0, 0, R, 0, Math.PI * 2); c.fillStyle = sh; c.fill();
  c.rotate(Math.PI); c.beginPath(); c.arc(0, 0, R, 0, Math.PI * 2); c.fillStyle = sh; c.globalAlpha = 0.6; c.fill();
  c.restore();
  // braço
  const target = S.playing ? 0.42 : 0.04; armAng += (target - armAng) * Math.min(1, dt * 3);
  const px = bx + bw - bh * 0.2, py = by + bh * 0.2, L = bh * 0.62;
  c.beginPath(); c.arc(px, py, bh * 0.075, 0, Math.PI * 2); const kg = c.createRadialGradient(px - 6, py - 6, 2, px, py, bh * 0.075); kg.addColorStop(0, '#F2F2F5'); kg.addColorStop(1, '#7D7D88'); c.fillStyle = kg; c.fill();
  c.save(); c.translate(px, py); c.rotate(armAng);
  c.lineCap = 'round'; c.strokeStyle = '#C9C9D2'; c.lineWidth = bh * 0.018; c.beginPath(); c.moveTo(0, 0); c.lineTo(-bh * 0.02, L * 0.82); c.lineTo(-bh * 0.07, L); c.stroke();
  c.fillStyle = '#E6E6EC'; rr(c, -bh * 0.1, L - 4, bh * 0.07, bh * 0.08, 4); c.fill();
  c.fillStyle = 'rgba(255,123,169,.9)'; c.fillRect(-bh * 0.09, L + bh * 0.06, bh * 0.05, 3);
  c.restore();
  // controles da base
  const lx = bx + bw - bh * 0.2, ly = by + bh * 0.82;
  c.beginPath(); c.arc(lx, ly, bh * 0.045, 0, Math.PI * 2); c.fillStyle = '#1B1B20'; c.fill(); c.strokeStyle = 'rgba(255,255,255,.12)'; c.stroke();
  c.beginPath(); c.arc(lx, ly, 3, 0, Math.PI * 2); c.fillStyle = S.playing ? '#6FE3C1' : '#555'; c.fill();
}
function drawTape(c, W, H, dt) {
  const style = tapeStyle();
  const cw = Math.min(W * 0.82, H * 1.25), ch = cw / 1.6, x = (W - cw) / 2, y = (H - ch) / 2 - ch * 0.08;
  const body = style === 'Clássica Branca' ? ['#F4F2F7', '#D9D6E0'] : style === 'Cristal' ? ['rgba(220,225,240,.28)', 'rgba(160,170,200,.18)'] : ['rgba(40,40,48,.92)', 'rgba(20,20,26,.96)'];
  c.save(); c.shadowColor = 'rgba(0,0,0,.55)'; c.shadowBlur = 50; c.shadowOffsetY = 26;
  const bg = c.createLinearGradient(x, y, x, y + ch); bg.addColorStop(0, body[0]); bg.addColorStop(1, body[1]); rr(c, x, y, cw, ch, 20); c.fillStyle = bg; c.fill(); c.restore();
  rr(c, x + 1, y + 1, cw - 2, ch - 2, 19); c.strokeStyle = 'rgba(255,255,255,.18)'; c.lineWidth = 1.2; c.stroke();
  const dark = style !== 'Clássica Branca';
  // parafusos
  [[0.04, 0.06], [0.96, 0.06], [0.04, 0.94], [0.96, 0.94], [0.5, 0.94]].forEach(([fx, fy]) => { c.beginPath(); c.arc(x + cw * fx, y + ch * fy, cw * 0.011, 0, Math.PI * 2); c.fillStyle = dark ? '#5A5A66' : '#A9A5B4'; c.fill(); });
  // etiqueta
  const lx = x + cw * 0.07, ly = y + ch * 0.1, lw = cw * 0.86, lh = ch * 0.6;
  const lg = c.createLinearGradient(lx, ly, lx + lw, ly + lh); lg.addColorStop(0, '#FFE3CC'); lg.addColorStop(0.35, '#FFD0E0'); lg.addColorStop(0.7, '#E3D8FF'); lg.addColorStop(1, '#D4ECFF');
  rr(c, lx, ly, lw, lh, 10); c.fillStyle = lg; c.fill();
  const band = c.createLinearGradient(lx, 0, lx + lw, 0); band.addColorStop(0, '#FFB27A'); band.addColorStop(.35, '#FF7BA9'); band.addColorStop(.7, '#AD8CFF'); band.addColorStop(1, '#7CC8FF');
  c.fillStyle = band; c.fillRect(lx, ly + lh * 0.2, lw, lh * 0.07);
  c.fillStyle = '#2A2233'; c.font = `700 ${Math.round(ch * 0.055)}px "Segoe Print","Segoe UI",sans-serif`; c.textBaseline = 'middle';
  const title = S.cur ? S.cur.title : '', artist = S.cur ? S.cur.artist : '';
  const fit = (s, w) => { let t = s; while (t.length > 2 && c.measureText(t).width > w) t = t.slice(0, -2); return t === s ? s : t.trim() + '…'; };
  c.fillText(fit(title, lw * 0.72), lx + lw * 0.05, ly + lh * 0.1);
  c.font = `600 ${Math.round(ch * 0.04)}px "Segoe UI",sans-serif`; c.fillStyle = 'rgba(42,34,51,.7)';
  c.fillText(fit(artist, lw * 0.6), lx + lw * 0.05, ly + lh * 0.37);
  c.textAlign = 'right'; c.font = `800 ${Math.round(ch * 0.07)}px "Segoe UI",sans-serif`; c.fillStyle = 'rgba(42,34,51,.85)'; c.fillText('A', lx + lw * 0.95, ly + lh * 0.1); c.textAlign = 'left';
  // janela
  const wx = x + cw * 0.22, wy = y + ch * 0.34, ww = cw * 0.56, wh = ch * 0.3;
  rr(c, wx, wy, ww, wh, wh / 2); c.fillStyle = 'rgba(10,10,14,.92)'; c.fill();
  const d = activeDeck(); const prog = d && isFinite(d.duration) && d.duration ? clamp(d.currentTime / d.duration, 0, 1) : 0.3;
  if (S.playing) { reelL -= (120 + 80 * prog) * dt; reelR -= (200 - 80 * prog) * dt; }
  const reel = (rx, ry, ang, pack) => {
    c.beginPath(); c.arc(rx, ry, pack, 0, Math.PI * 2); const tg = c.createRadialGradient(rx, ry, pack * 0.3, rx, ry, pack); tg.addColorStop(0, '#4A3020'); tg.addColorStop(1, '#24170F'); c.fillStyle = tg; c.fill();
    c.save(); c.translate(rx, ry); c.rotate(ang * Math.PI / 180);
    const hr = wh * 0.27; c.beginPath(); c.arc(0, 0, hr, 0, Math.PI * 2); c.fillStyle = '#F5F5F8'; c.fill();
    c.fillStyle = '#101014'; for (let i = 0; i < 6; i++) { c.save(); c.rotate(i * Math.PI / 3); c.fillRect(-hr * 0.1, hr * 0.45, hr * 0.2, hr * 0.4); c.restore(); }
    c.beginPath(); c.arc(0, 0, hr * 0.3, 0, Math.PI * 2); c.fillStyle = '#101014'; c.fill();
    c.restore();
  };
  reel(wx + ww * 0.22, wy + wh / 2, reelL, wh * (0.48 - prog * 0.18));
  reel(wx + ww * 0.78, wy + wh / 2, reelR, wh * (0.3 + prog * 0.18));
  rr(c, wx, wy, ww, wh, wh / 2); c.strokeStyle = 'rgba(255,255,255,.14)'; c.lineWidth = 1.5; c.stroke();
  // VU
  const tL = level(1, 12) * 1.5, tR = level(8, 40) * 1.7;
  vuL += (clamp(tL, 0, 1) - vuL) * Math.min(1, dt * 9); vuR += (clamp(tR, 0, 1) - vuR) * Math.min(1, dt * 9);
  const vw = Math.min(150, cw * 0.22), vh = vw * 0.5, vy = y + ch + 22;
  if (vy + vh < H + 40) [[W / 2 - vw - 10, vuL], [W / 2 + 10, vuR]].forEach(([vx, v]) => {
    rr(c, vx, vy, vw, vh, 10); const vg = c.createLinearGradient(0, vy, 0, vy + vh); vg.addColorStop(0, '#FFF6E8'); vg.addColorStop(1, '#F1E3CC'); c.fillStyle = vg; c.fill();
    c.strokeStyle = 'rgba(0,0,0,.25)'; c.lineWidth = 1; c.beginPath(); c.arc(vx + vw / 2, vy + vh - 4, vh * 0.78, Math.PI * 1.15, Math.PI * 1.85); c.stroke();
    c.strokeStyle = '#E0457B'; c.lineWidth = 2; c.beginPath(); c.arc(vx + vw / 2, vy + vh - 4, vh * 0.78, Math.PI * 1.7, Math.PI * 1.85); c.stroke();
    c.save(); c.translate(vx + vw / 2, vy + vh - 4); c.rotate(-0.75 + v * 1.5); c.strokeStyle = '#1A1A1E'; c.lineWidth = 1.8; c.beginPath(); c.moveTo(0, 0); c.lineTo(0, -vh * 0.84); c.stroke(); c.restore();
    c.fillStyle = 'rgba(0,0,0,.5)'; c.font = '700 9px "Segoe UI",sans-serif'; c.fillText('VU', vx + 8, vy + 13);
  });
}
function stageFrame(ts) {
  const dt = lastTs ? Math.min(0.1, (ts - lastTs) / 1000) : 0.016; lastTs = ts;
  tiltX += (tiltTX - tiltX) * 0.08; tiltY += (tiltTY - tiltY) * 0.08;
  if (S.stageMode === 'cover') {
    $('#cover3d').style.transform = `rotateY(${tiltX * 7}deg) rotateX(${-tiltY * 7}deg) scale(${1 + (S.playing ? level(1, 6) * 0.025 : 0)})`;
    $('#coverGloss').style.setProperty('--gx', (50 - tiltX * 40) + '%'); $('#coverGloss').style.setProperty('--gy', (40 - tiltY * 40) + '%');
    return;
  }
  if (!CW) sizeCanvas();
  if (S.cur && coverSrc !== S.cur.artworkURL) { coverSrc = S.cur.artworkURL; coverImg.src = hiRes(coverSrc); }
  if (analyser && S.playing) analyser.getByteFrequencyData(freq);
  cx2.clearRect(0, 0, cv.width, cv.height);
  if (S.stageMode === 'vinyl') drawVinyl(cx2, CW, CH, dt);
  else if (S.stageMode === 'tape') drawTape(cx2, CW, CH, dt);
}

// ---------------------------------------------------------------- Laço de quadros (HyperCore Desktop: pausa quando minimizado + zero escrita DOM redundante)
let lastPaint = -200, lastSec = -1, lastLyr = 0, lastPct = '', lastBufPct = '', rafId = 0;
function frame(ts) {
  rafId = 0;
  if (document.hidden) return;
  const stageOpen = !$('#stage').classList.contains('hidden');
  const d = activeDeck();
  if (!stageOpen && ts - lastPaint < (S.playing ? 48 : 200)) { rafId = requestAnimationFrame(frame); return; }
  lastPaint = ts;
  if (S.cur && d) {
    const idle = !d.getAttribute('src');
    const dur = curDur(), cur = seekPreview != null ? seekPreview * dur : (idle ? (S.resumeAt || 0) : (d.currentTime || 0));
    const live = isLive(S.cur);
    const f = live ? 1 : (dur ? clamp(cur / dur, 0, 1) : 0);
    const pct = (Math.round(f * 2000) / 20) + '%';
    if (pct !== lastPct) {
      lastPct = pct;
      $('#seekFill').style.width = pct; $('#seekKnob').style.left = pct; $('#sSeekFill').style.width = pct; $('#sSeekKnob').style.left = pct;
    }
    if (d.buffered && d.buffered.length && dur) {
      const bp = (Math.round(clamp(d.buffered.end(d.buffered.length - 1) / dur, 0, 1) * 200) / 2) + '%';
      if (bp !== lastBufPct) { lastBufPct = bp; $('#seekBuf').style.width = bp; }
    }
    const sec = Math.floor(cur);
    if (sec !== lastSec) {
      lastSec = sec;
      const a = live ? 'AO VIVO' : fmt(cur), b = live ? '' : fmt(dur);
      $('#tCur').textContent = a; $('#tDur').textContent = b; $('#sCur').textContent = a; $('#sDur').textContent = b;
    }
    if (S.lyricsSynced && ts - lastLyr > 200 && (S.playing || stageOpen || (S.sideTab === 'lyrics' && document.body.classList.contains('side-open')))) {
      lastLyr = ts;
      syncLyrics(cur);
    }
  }
  if (stageOpen) stageFrame(ts);
  rafId = requestAnimationFrame(frame);
}
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && !rafId) { lastTs = 0; rafId = requestAnimationFrame(frame); }
});

// ---------------------------------------------------------------- Equalizador
function openEq() {
  const pr = S.acc.preferences;
  const draw = () => {
    const c = $('#eqCurve'), g = c.getContext('2d'), W = c.width, Hh = c.height;
    g.clearRect(0, 0, W, Hh);
    g.strokeStyle = 'rgba(128,128,140,.25)'; g.lineWidth = 1; g.beginPath(); g.moveTo(0, Hh / 2); g.lineTo(W, Hh / 2); g.stroke();
    const pts = pr.customEQGains.map((v, i) => [W * (0.08 + i * 0.21), Hh / 2 - (v / 12) * (Hh / 2 - 10)]);
    const grad = g.createLinearGradient(0, 0, W, 0); grad.addColorStop(0, '#FFB27A'); grad.addColorStop(.35, '#FF7BA9'); grad.addColorStop(.7, '#AD8CFF'); grad.addColorStop(1, '#7CC8FF');
    g.beginPath(); g.moveTo(0, pts[0][1]);
    pts.forEach((p, i) => { if (i === 0) g.lineTo(p[0], p[1]); else { const q = pts[i - 1], mx = (q[0] + p[0]) / 2; g.bezierCurveTo(mx, q[1], mx, p[1], p[0], p[1]); } });
    g.lineTo(W, pts[4][1]); g.strokeStyle = grad; g.lineWidth = 3; g.stroke();
    g.lineTo(W, Hh); g.lineTo(0, Hh); g.closePath(); g.globalAlpha = 0.14; g.fillStyle = grad; g.fill(); g.globalAlpha = 1;
    pts.forEach(p => { g.beginPath(); g.arc(p[0], p[1], 4.5, 0, Math.PI * 2); g.fillStyle = '#fff'; g.fill(); });
  };
  const paint = () => {
    $('#eqPresets').innerHTML = Object.keys(EQ_PRESETS).concat(pr.soundProfile === 'Personalizado' ? ['Personalizado'] : []).map(k => `<button class="chip${pr.soundProfile === k ? ' on' : ''}" data-p="${k}">${k}</button>`).join('');
    $$('#eqPresets .chip').forEach(b => b.onclick = () => { if (!EQ_PRESETS[b.dataset.p]) return; pr.soundProfile = b.dataset.p; pr.customEQGains = EQ_PRESETS[b.dataset.p].slice(); applyEQ(); persist(); paint(); });
    $('#eqBands').innerHTML = EQ_LABELS.map((l, i) => `<div class="eq-band"><span class="eq-val">${pr.customEQGains[i] > 0 ? '+' : ''}${pr.customEQGains[i]} dB</span><input class="vslider" type="range" min="-12" max="12" step="0.5" value="${pr.customEQGains[i]}" data-b="${i}"><span class="eq-f">${l}</span></div>`).join('');
    $$('#eqBands input').forEach(inp => inp.oninput = () => { const i = +inp.dataset.b; pr.customEQGains[i] = parseFloat(inp.value); if (pr.soundProfile !== 'Personalizado') { pr.soundProfile = 'Personalizado'; $$('#eqPresets .chip').forEach(x => x.classList.remove('on')); } inp.parentNode.querySelector('.eq-val').textContent = (pr.customEQGains[i] > 0 ? '+' : '') + pr.customEQGains[i] + ' dB'; applyEQ(); draw(); persist(); });
    const xf = pr.crossfadeSeconds;
    $('#xfSeg').innerHTML = [[0, 'Não'], [-1, 'Inteligente'], [3, '3 s'], [6, '6 s'], [9, '9 s']].map(([v, l]) => `<button data-v="${v}" class="${(v === -1 ? xf < 0 : xf === v) ? 'on' : ''}">${l}</button>`).join('');
    $$('#xfSeg button').forEach(b => b.onclick = () => { pr.crossfadeSeconds = +b.dataset.v; persist(); paint(); });
    const sk = $('#eqSkipSilence');
    if (sk) {
      sk.classList.toggle('on', !!pr.skipSilence);
      sk.setAttribute('aria-checked', String(!!pr.skipSilence));
      sk.onclick = () => { pr.skipSilence = !pr.skipSilence; resetSilenceMeter(S.cur ? S.cur.id : ''); persist(); paint(); const sBtn = $('#setSkipSilence'); if (sBtn) { sBtn.classList.toggle('on', pr.skipSilence); sBtn.setAttribute('aria-checked', String(pr.skipSilence)); } };
    }
    draw();
  };
  paint();
  $('#eqModal').classList.remove('hidden');
}
$$('[data-close]').forEach(b => b.onclick = () => b.closest('.modal').classList.add('hidden'));
$('#eqModal').onclick = (e) => { if (e.target.id === 'eqModal') e.target.classList.add('hidden'); };

// ---------------------------------------------------------------- Media Session (teclas de mídia e a janelinha do Windows)
function mediaSession(t) {
  if (!('mediaSession' in navigator) || !window.MediaMetadata) return;
  try {
    navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist || '', album: t.album || S.ctx || 'Lume Music', artwork: t.artworkURL ? [{ src: hiRes(t.artworkURL), sizes: '600x600', type: 'image/jpeg' }] : [] });
  } catch (_) {}
}
if ('mediaSession' in navigator) {
  const ms = navigator.mediaSession, set = (a, f) => { try { ms.setActionHandler(a, f); } catch (_) {} };
  set('play', () => { if (!S.playing) togglePlay(); }); set('pause', () => { if (S.playing) togglePlay(); });
  set('previoustrack', prev); set('nexttrack', () => next());
  set('seekto', (e) => { const d = activeDeck(); if (d && e.seekTime != null) d.currentTime = e.seekTime; });
}

// ---------------------------------------------------------------- Portão / pareamento
let gateRefreshTimer = null;
function fitPairQR(img) {
  if (!img.naturalWidth) return;
  const grid = img.naturalWidth / 12, scale = window.devicePixelRatio || 1;
  const limit = img.id === 'qrImage' ? 290 : Math.min(innerWidth - 64, innerHeight - 110, 780);
  const pixels = Math.max(1, Math.floor(limit * scale / grid));
  img.style.width = img.style.height = (pixels * grid / scale) + 'px';
}
function closePairZoom() {
  if ($('#largeQR').open) $('#largeQR').close();
}
function bindPairControls() {
  const img = $('#qrImage'), zoom = $('#qrZoom'), dialog = $('#largeQR');
  for (const el of [img, zoom]) el.onload = () => fitPairQR(el);
  window.addEventListener('resize', () => { fitPairQR(img); fitPairQR(zoom); });
  $('#btnZoomQR').onclick = () => {
    if (!img.naturalWidth) return;
    zoom.src = img.src;
    dialog.showModal();
  };
  $('#btnCloseQR').onclick = closePairZoom;
  $('#btnCopyLink').onclick = async () => {
    if (!S.pair?.qrUrl) return;
    try {
      await navigator.clipboard.writeText(S.pair.qrUrl);
      toast('Link privado copiado. Cole no Lume Music do seu celular.', 'copy');
    } catch (_) {
      toast('Não foi possível copiar. Use Ampliar QR.', 'copy');
    }
  };
}
async function refreshGateQR() {
  const previous = S.pair;
  const fresh = await getJSON('/api/pair-info', null);
  if (!fresh || S.pair !== previous) return;
  // An interrupted EventSource may miss the completion event. Only accept
  // a new handshake, never the previous account when opening from Settings.
  if (previous && fresh.paired && fresh.pairRevision > previous.pairRevision &&
      $('#gateWelcome').classList.contains('hidden')) {
    const state = await getJSON('/api/state', null);
    if (!state || S.pair !== previous || !$('#gateWelcome').classList.contains('hidden') ||
        $('#gate').classList.contains('hidden')) return;
    if (state.paired) {
      S.pair = fresh;
      return acceptPair(normalizeAccount(state));
    }
  }
  const img = $('#qrImage');
  S.pair = fresh;
  const ready = !!fresh.qrUrl;
  $('#btnCopyLink').disabled = $('#btnZoomQR').disabled = !ready;
  if (!ready || previous?.qrUrl !== fresh.qrUrl || (img.complete && !img.naturalWidth)) {
    closePairZoom();
    if (ready) img.src = '/api/pair-qr.png?t=' + Date.now();
    else img.removeAttribute('src');
  }
  img.classList.toggle("hidden", !ready);
  $('#qrDevice').textContent = (ready ? fresh.host + ' · ' : '') + (fresh.deviceName || '');
  $('#gateStatus').classList.toggle('err', !ready);
  $('#gateStatusText').textContent = ready
    ? 'Aguardando o celular · Se necessário, permita o Lume Music no firewall da rede privada.'
    : 'Aguardando a rede local do computador. O QR será atualizado automaticamente.';
}
async function showGate(fromApp) {
  S.pair = null;
  await refreshGateQR();
  $('#btnGateBack').classList.toggle('hidden', !fromApp);
  $('#gateWelcome').classList.add('hidden');
  $('#gate').classList.remove('hidden');
  document.body.classList.add('gated');
  clearInterval(gateRefreshTimer);
  gateRefreshTimer = setInterval(() => {
    if (!$('#gate').classList.contains('hidden') && $('#gateWelcome').classList.contains('hidden')) refreshGateQR();
  }, 4000);
}
function hideGate() { closePairZoom(); clearInterval(gateRefreshTimer); gateRefreshTimer = null; $('#gate').classList.add('hidden'); document.body.classList.remove('gated'); setTimeout(moveNavIndicator, 60); }
// Materialize the linked list serially. Leave space for updates and local files.
let linkDownloading = false;
async function fetchLinkedDownload() {
  const a = S.acc;
  if (!hasAccess(a) || !a.access.isLifetime || linkDownloading || S.playing || !navigator.onLine || navigator.connection?.saveData) return;
  const pl = a.playlists.find(p=>p.id === 'lume_link_downloads');
  if (!pl) return;
  const seen = new Set([...(a.linkAttempted || []), ...a.downloadedIds]);
  const t = pl.trackIds.filter(id=>!seen.has(id)).map(id=>a.tracksById[id]).find(x=>x && /^[a-zA-Z0-9_-]{1,128}$/.test(x.id) && !x.id.startsWith('device_') && !['Radio','Podcast','Aparelho'].includes(x.sourceService));
  if (!t) return;
  linkDownloading = true;
  try {
    const r = await fetch('/api/download',{method:'POST',headers:{'Content-Type':'application/json','X-Lume-Automatic':'1'},body:JSON.stringify(t)});
    if (S.acc !== a || !hasAccess(a) || r.status === 507) return;
    (a.linkAttempted ||= []).push(t.id);
    if (r.ok && !a.downloadedIds.includes(t.id)) { a.downloadedIds.unshift(t.id); if (route().v==='offline') render(false); }
    persist();
  } catch (_) {} finally { linkDownloading = false; }
}
async function acceptPair(fresh) {
  closePairZoom();
  const wasIn = hasAccess(S.acc) && !document.body.classList.contains('gated');
  S.acc = fresh; AccountLibrary.soon();
  applyTheme(); paintChrome();
  if (!hasAccess(fresh)) {
    $('#gateStatus').classList.add('err');
    $('#gateStatusText').textContent = 'Esse celular ainda não tem acesso liberado. Ative o Lume Music nele e leia de novo.';
    return;
  }
  $('#welcomeTitle').textContent = 'Olá' + (firstName() ? ', ' + firstName() : '') + '!';
  $('#welcomeSub').textContent = planLabel(fresh) + ' ativo · trazido de ' + (fresh.sourceDevice || 'seu celular');
  if (!wasIn) { $('#gate').classList.remove('hidden'); $('#gateWelcome').classList.remove('hidden'); await sleep(1700); hideGate(); }
  else { hideGate(); toast('Sincronizado com ' + (fresh.sourceDevice || 'o celular'), 'phone'); }
  const pb = fresh.playback;
  if (pb && pb.currentTrack && !blockedSong(pb.currentTrack)) {
    S.shuffle = !!pb.shuffleEnabled; S.repeat = pb.repeatMode || 'off'; S.orig = null;
    const q = pb.queue && pb.queue.length ? pb.queue : [pb.currentTrack];
    let i = q.findIndex(t => t.id === pb.currentTrack.id); if (i < 0) { q.unshift(pb.currentTrack); i = 0; }
    S.queue = q.filter(t=>!blockedSong(t)); S.styleAnchor=null; S.idx = S.queue.indexOf(q[i]); S.ctx = pb.contextTitle || 'Do seu celular';
    playCurrent(pb.currentTime || 0, true);
  }
  go('home', {}, true);
}

function connectSSE() {
  let es;
  const open = () => {
    es = new EventSource('/api/events');
    es.addEventListener('stage', e => {
      if (!hasAccess(S.acc)) return;
      const value = JSON.parse(e.data), old = S.acc.stage;
      if (!STAGE_IDS.includes(value.mode) || (old && (old.at>value.at || (old.at===value.at && old.mode>=value.mode)))) return;
      S.acc.stage = value;
      S.stageMode = ({1:'vinyl',3:'tape'})[value.mode] || 'cover';
      const select = $('#setStage');
      if (select) select.value = String(value.mode);
    });
    es.addEventListener('library', e => {
      const a = S.acc;
      if (!hasAccess(a)) return;
      const m = JSON.parse(e.data);
      const union = (left,right) => Array.from(new Set([...left,...right]));
      for (const field of ['favorites','playlistTracks','recentTracks','downloadedTracks']) {
        for (const t of m[field] || []) if (!Object.prototype.hasOwnProperty.call(a.tracksById,t.id)) a.tracksById[t.id] = t;
      }
      const byId = new Map(a.playlists.map(pl => [pl.id,pl]));
      for (const pl of m.playlists || []) {
        if (!pl.trackIds) pl.trackIds = [];
        const old=byId.get(pl.id);
        if(old && (pl.partial || old.partial)){
          const base=pl.partial && !old.partial ? old : pl;
          byId.set(pl.id,{...base,trackIds:union(base.trackIds,base===pl?old.trackIds:pl.trackIds),updatedAt:Math.max(pl.updatedAt||0,old.updatedAt||0)});
        }else if (!old || (pl.updatedAt || 0) > (old.updatedAt || 0)) {
          pl.trackIds=union(pl.trackIds,(old?.trackIds||[]).filter(id=>!a.tracksById[id]));
          byId.set(pl.id,pl);
        }
      }
      const removed = new Map();
      for (const t of [...(a.deletedPlaylists || []), ...(m.deletedPlaylists || [])]) removed.set(t.id,Math.max(t.at,removed.get(t.id)||0));
      a.deletedPlaylists = Array.from(removed,([id,at])=>({id,at}));
      a.playlists = Array.from(byId.values()).filter(pl => !removed.has(pl.id) || removed.get(pl.id) < Math.max(pl.updatedAt||0,pl.createdAt||0));
      a.favoriteIds = union(a.favoriteIds,(m.favorites||[]).map(t=>t.id));
      a.followedArtists = union(a.followedArtists,m.followedArtists||[]);
      for (const album of m.savedAlbums||[]) if (!a.savedAlbums.some(x=>x.id===album.id)) a.savedAlbums.push(album);
      LumeLibrary.history(a,m,S.playing);
      LumeLibrary.reconcile(a,m.marks);
      if (m.progressOnly) return;
      AccountLibrary.soon();
      persist(); renderSidePlaylists();
      if (['library','home','playlist','replay'].includes(route().v)) render(false);
    });
    es.addEventListener('paired', e => acceptPair(normalizeAccount(JSON.parse(e.data))));
    es.onerror = () => { es.close(); setTimeout(open, 3000); };
  };
  open();
}

// ---------------------------------------------------------------- Teclado
window.addEventListener('keydown', (e) => {
  const typing = e.target.tagName === 'INPUT' || e.target.tagName === 'TEXTAREA' || e.target.tagName === 'SELECT';
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault();
    if (document.body.classList.contains('gated')) return;
    $('#searchInput').focus(); $('#searchInput').select();
    return;
  }
  if (e.key === 'Escape') {
    if (!$('#ctx').classList.contains('hidden')) return closeMenu();
    if (!$('#dlg').classList.contains('hidden')) return;
    if ($('#importModal') && !$('#importModal').classList.contains('hidden')) return $('#importModal').classList.add('hidden');
    if (!$('#eqModal').classList.contains('hidden')) return $('#eqModal').classList.add('hidden');
    if (!$('#stage').classList.contains('hidden')) return closeStage();
    if (document.body.classList.contains('side-open')) return openSide(S.sideTab);
    if (typing) e.target.blur();
    return;
  }
  if (typing || document.body.classList.contains('gated')) return;
  if (e.altKey && e.key === 'ArrowLeft') { e.preventDefault(); return back(); }
  if (e.altKey && e.key === 'ArrowRight') { e.preventDefault(); return fwd(); }
  if (e.defaultPrevented || e.target.isContentEditable) return;
  if (e.code === 'Space' && e.target.closest?.('button,a,[role="button"],[tabindex="0"]')) return;
  if (e.key.startsWith('Arrow') && !e.ctrlKey && !e.metaKey && e.target.closest?.('#view') && ['search','catalog'].includes(route().v)) {
    e.preventDefault();
    moveSearchFocus(e.target, e.key);
    return;
  }
  const d = activeDeck();
  if (e.code === 'Space') { e.preventDefault(); togglePlay(); }
  else if (e.ctrlKey && e.key === 'ArrowRight') { e.preventDefault(); next(); }
  else if (e.ctrlKey && e.key === 'ArrowLeft') { e.preventDefault(); prev(); }
  else if (e.ctrlKey && e.key.toLowerCase() === 'd') { e.preventDefault(); toggleFav(S.cur, $('#plFav')); }
  else if (e.key === 'ArrowRight' && d && S.cur && !isLive(S.cur)) d.currentTime = Math.min(curDur() - 1, d.currentTime + 5);
  else if (e.key === 'ArrowLeft' && d && S.cur && !isLive(S.cur)) d.currentTime = Math.max(0, d.currentTime - 5);
  else if (e.key === 'ArrowUp') { e.preventDefault(); setVolume(S.vol + 0.05); }
  else if (e.key === 'ArrowDown') { e.preventDefault(); setVolume(S.vol - 0.05); }
  else if (e.key.toLowerCase() === 'm') { toggleMute(); }
  else if (e.key.toLowerCase() === 'f') { $('#stage').classList.contains('hidden') ? openStage() : closeStage(); }
  else if (e.key.toLowerCase() === 'p') openPalcos();
  else if (e.key.toLowerCase() === 'l') openSide('lyrics');
  else if (e.key.toLowerCase() === 'q') openSide('queue');
  else if (e.key.toLowerCase() === 's') toggleShuffle();
  else if (e.key.toLowerCase() === 'r') cycleRepeat();
  else if (e.key.toLowerCase() === 'e') openEq();
});
window.addEventListener('mouseup', (e) => { if (e.button === 3) back(); if (e.button === 4) fwd(); });

// ---------------------------------------------------------------- Início
async function boot() {
  const auto = (navigator.hardwareConcurrency && navigator.hardwareConcurrency <= 2) || (navigator.deviceMemory && navigator.deviceMemory <= 2);
  document.body.classList.toggle('lite', LS.get('lite', !!auto));
  S.acc = normalizeAccount(await getJSON('/api/state', {}));
  if (hasAccess(S.acc) && !S.acc.stage && STAGE_IDS.includes(LS.get('studio8', {})?.mode) && !LS.get('stageMigrated', false)) {
    S.acc.stage = {mode:stageChoice(),at:1};
    LS.set('stageMigrated',true);
  }
  applyTheme();
  if (window.matchMedia) { const mq = window.matchMedia('(prefers-color-scheme: light)'); const f = () => { if (S.acc.preferences.theme === 'system') applyTheme(); }; mq.addEventListener ? mq.addEventListener('change', f) : mq.addListener(f); }
  paintChrome(); paintVolume();
  if (master == null) { $('#deckA').volume = S.vol; $('#deckB').volume = S.vol; }
  connectSSE();
  setInterval(fetchLinkedDownload,12000);

  // Controles
  $$('.nav-item[data-view]').forEach(b => b.onclick = () => go(b.dataset.view));
  if ($('#navPalcos')) $('#navPalcos').onclick = openPalcos;
  $('#btnBack').onclick = back; $('#btnFwd').onclick = fwd;
  const si = $('#searchInput');
  si.addEventListener('input', () => {
    clearTimeout(searchTimer);
    if (catalogRequest) catalogRequest.abort();
    if (!si.value.trim()) { submitSearch('all'); return; }
    searchTimer = setTimeout(() => submitSearch(), 380);
  });
  si.addEventListener('keydown', e => {
    if (e.isComposing) return;
    if (e.key === 'Enter') { e.preventDefault(); submitSearch(); }
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      if (route().v !== 'search' || route().p.q !== si.value.trim()) submitSearch();
      $('#searchFilters .on').focus();
    }
  });
  si.addEventListener('focus', () => { if (!si.value.trim() && route().v !== 'search' && !document.body.classList.contains('gated')) submitSearch('all'); });
  $('#btnTheme').onclick = () => { const p = S.acc.preferences; p.theme = document.documentElement.getAttribute('data-theme') === 'dark' ? 'light' : 'dark'; applyTheme(); persist(); if (route().v === 'settings') render(false); };
  $('#btnSettings').onclick = () => go('settings'); $('#profileCard').onclick = () => go('settings');
  $('#btnNewPlaylistSide').onclick = async () => { const pl = await createPlaylist(); if (pl) go('playlist', { id: pl.id }); };
  if ($('#btnImportSide')) $('#btnImportSide').onclick = openImportModal;
  if ($('#impClose')) $('#impClose').onclick = () => $('#importModal').classList.add('hidden');
  if ($('#impCancel')) $('#impCancel').onclick = () => $('#importModal').classList.add('hidden');
  if ($('#impRun')) $('#impRun').onclick = () => {
    const raw = ($('#impInput').value || '').trim();
    if (!raw) { $('#impStatus').textContent = 'Cole um link ou lista de músicas primeiro.'; $('#impStatus').classList.remove('hidden'); return; }
    runImportPayload({ input: raw });
  };
  if ($('#impFile')) $('#impFile').onchange = async (e) => {
    const file = e.target.files && e.target.files[0];
    e.target.value = '';
    if (!file) return;
    const text = await file.text();
    runImportPayload({ input: text, filename: file.name });
  };
  $('#btnPlay').onclick = togglePlay; $('#sPlay').onclick = togglePlay;
  $('#btnNext').onclick = () => next(); $('#sNext').onclick = () => next();
  $('#btnPrev').onclick = prev; $('#sPrev').onclick = prev;
  $('#btnShuffle').onclick = toggleShuffle; $('#sShuffle').onclick = toggleShuffle;
  $('#btnRepeat').onclick = cycleRepeat; $('#sRepeat').onclick = cycleRepeat;
  $('#plFav').onclick = (e) => toggleFav(S.cur, e.currentTarget); $('#sFav').onclick = (e) => toggleFav(S.cur, e.currentTarget);
  $('#btnMute').onclick = () => { toggleMute(); };
  $('#plArtBtn').onclick = () => openStage(); $('#btnStage').onclick = () => openStage();
  if ($('#btnPalcos')) $('#btnPalcos').onclick = openPalcos;
  $('#btnStageClose').onclick = closeStage;
  $$('#stageModes button[data-mode]').forEach(b => b.onclick = () => { S.stageMode = b.dataset.mode; LS.set('stageMode', S.stageMode); syncStageMode(); });
  if ($('#btnStagePalcos')) $('#btnStagePalcos').onclick = openPalcos;
  $('#btnLyrics').onclick = () => openSide('lyrics'); $('#btnQueue').onclick = () => openSide('queue');
  $('#sQueue').onclick = () => { closeStage(); setTimeout(() => openSide('queue'), 300); };
  $('#btnCloseSide').onclick = () => openSide(S.sideTab);
  $$('#spSeg button').forEach(b => b.onclick = () => { S.sideTab = b.dataset.tab; $$('#spSeg button').forEach(x => x.classList.toggle('on', x === b)); $('#btnQueue').classList.toggle('on', S.sideTab === 'queue'); $('#btnLyrics').classList.toggle('on', S.sideTab === 'lyrics'); lyrIdx = -2; renderSidePanel(); });
  $('#btnEq').onclick = openEq;
  bindPairControls();
  $('#btnGateBack').onclick = hideGate;
  $('#scroller').addEventListener('scroll', () => $('#topbar').classList.toggle('scrolled', $('#scroller').scrollTop > 8), { passive: true });
  ['#deckA', '#deckB'].forEach(sel => {
    const el = $(sel);
    el.addEventListener('ended', () => {
      if (el !== activeDeck() || !el.ended || !S.wantPlay) return;
      if (!isLive(S.cur) && S.cur.sourceService!=='Podcast' && el.currentTime<1 && (!Number.isFinite(el.duration)||el.duration>2)) return recover(el,S.playGen);
      endMix();
      if (!isLive(S.cur) && S.cur.sourceService !== 'Podcast' && el.currentTime < 0.25) return recover(el, S.playGen);
      if (S.repeat === 'one') { el.currentTime = 0; startDeck(el, S.playGen); return; }
      next(false);
    });
    el.addEventListener('error', () => {
      if (el.error && el.getAttribute('src') && el===activeDeck() && S.wantPlay) recover(el, S.playGen);
    });
    el.addEventListener('timeupdate', () => {
      if (el===activeDeck() && !el.paused && el.currentTime>0 && el.readyState>=2) S.waitingForProgress=false;
    });
    el.addEventListener('waiting', () => { if (el === activeDeck() && S.wantPlay && !S.waitingForProgress) { S.waitingForProgress=true; watchStart(el, S.playGen); } });
    el.addEventListener('playing', () => {
      if (el === activeDeck() && S.wantPlay && !el.paused) { playbackNotice(); S.playing = true; paintPlayState(); }
    });
    el.addEventListener('pause', () => { if (el === activeDeck() && el.paused && !S.xfading) { S.playing = false; paintPlayState(); } });
  });
  $('#updNow').onclick = () => runAppUpdateInstall(false);
  $('#updBrowser').onclick = () => runAppUpdateInstall(true);
  $('#updLater').onclick = () => {
    if (activeUpdateOffer && !activeUpdateOffer.mandatory) {
      LS.set(updateDeferKey(activeUpdateOffer), Date.now() + 24 * 3600 * 1000);
    }
    $('#updateModal').classList.add('hidden');
  };
  setTimeout(() => checkAppUpdate(false), 2500);
  let lastPoll = Date.now();
  const pollUpdates = () => {
    if (document.hidden || Date.now()-lastPoll < 20000 || !$('#updateModal').classList.contains('hidden')) return;
    lastPoll=Date.now(); checkAppUpdate(false);
  };
  setInterval(pollUpdates, 60 * 1000);
  window.addEventListener('focus',pollUpdates);
  window.addEventListener('online',pollUpdates);
  document.addEventListener('visibilitychange',pollUpdates);
  setInterval(() => fetch('/api/heartbeat').catch(() => {}), 4000);

  // Restaura a sessão (pausada, como no celular)
  const pb = S.acc.playback;
  if (hasAccess(S.acc) && pb && pb.currentTrack && !blockedSong(pb.currentTrack)) {
    S.queue = pb.queue && pb.queue.length ? pb.queue.filter(t=>!blockedSong(t)) : [pb.currentTrack];
    S.idx = Math.max(0, S.queue.findIndex(t => t.id === pb.currentTrack.id)); if (S.queue[S.idx].id !== pb.currentTrack.id) { S.queue.unshift(pb.currentTrack); S.idx = 0; }
    S.cur = S.queue[S.idx]; S.ctx = pb.contextTitle || ''; S.shuffle = !!pb.shuffleEnabled; S.repeat = pb.repeatMode || 'off';
    onTrackChanged();
    S.resumeAt = pb.currentTime || 0;
  } else paintModes();

  go('home', {}, true);
  if (!hasAccess(S.acc)) await showGate(false);
  document.body.classList.remove('booting');
  AccountLibrary.start();
  syncActions();setInterval(syncActions,10000);
  rafId = requestAnimationFrame(frame);
  setTimeout(moveNavIndicator, 80);
}
boot();
