// Per-device settings keep a synced account from overwriting the desktop locale.
function readDesktopLocale() {
  const {languages, codes, strings, labels, local} = exploreData;
  const stored = (key) => { try { return JSON.parse(localStorage.getItem('lume.' + key)) || 'auto'; } catch (_) { return 'auto'; } };
  const auto = navigator.language || 'en';
  const lang = stored('desktopLanguage');
  const detected = auto.startsWith('zh') ? (/TW|HK|Hant/i.test(auto) ? 'zh-Hant' : 'zh-Hans') :
    (languages.find(x=>x.code.split('-')[0]===auto.split('-')[0]) || {code:'en'}).code;
  const code = languages.some(x=>x.code===lang) ? lang : detected;
  const dict = strings[code] || {};
  const tr = (s, arg='') => (dict[s] || s).replace('{0}', () => arg);
  let device;
  try { device = new Intl.Locale(auto).maximize().region.toLowerCase(); } catch (_) {device = auto.split('-').pop().toLowerCase();}
  const preferred = stored('desktopCountry');
  const country = preferred === 'world' || codes.includes(preferred) ? preferred : codes.includes(device) ? device : 'world';
  let display;
  try { display = new Intl.DisplayNames([code],{type:'region'}); } catch (_) {}
  const name = cc => cc==='world' ? tr('Global') : display && codes.includes(cc) ? display.of(cc.toUpperCase()) : cc.toUpperCase();
  const options = (list, selected) => list.map(([key,text])=>'<option value="'+key+'"'+(key===selected?' selected':'')+'>'+text+'</option>').join('');
  const controls = () => {
    const choices = codes.map(k=>[k,name(k)]).sort((a,b)=>a[1].localeCompare(b[1],code));
    const label = (k, id, rows, pref) => '<label class="field-row"><span class="fr-title">'+tr(k)+'</span><select style="max-width:58%;padding:8px;border-radius:10px;color:#111;background:#fff" id="'+id+'">'+options([['auto',tr('Automático')],...rows],pref)+'</select></label>';
    return label('Idioma','desktopLanguage',languages.map(x=>[x.code,x.name]),lang)+label('País da música','desktopCountry',[['world',tr('Global')],...choices],preferred);
  };
  const genres = all => {
    const native = (local[country]||[]).map(([title,query],i)=>({title,query,id:'local_'+country+'_'+i,sub:tr('Do seu país'),g:all[i%all.length].g}));
    const regular=all.filter(g=>country==='br'||!['sertanejo','funk_br','pagode','mpb','forro','gospel'].includes(g.id))
        .map(g=>({...g,title:tr(labels[g.id][0]),sub:tr(labels[g.id][1])}));
    return native.filter(x=>!regular.some(y=>y.title===x.title)).concat(regular);
  };
  const moodTitles=['Manhã Leve','Foco','Treino','Estrada & Viagem','Festa & Balada','Relaxar & Chill','Romântica','Madrugada'];
  const moodQueries=['morning acoustic','focus instrumental lo-fi','workout hits','road trip hits','party dance hits','relax chill acoustic','love songs','late night R&B'];
  const mixes=all=>all.map((m,i)=>({...m,title:tr(moodTitles[i]),sub:tr('Climas e momentos'),q:country==='br'?m.q:moodQueries[i]+(country==='world'?'':' '+name(country))}));
  document.documentElement.lang=code;
  document.getElementById('view').dir=code==='ar'?'rtl':'ltr';
  const nav=['Início','Para você','Explorar','Buscar','Biblioteca','Rádios Ao Vivo','Podcasts','Baixadas','Replay'];
  document.querySelectorAll('.nav-item[data-view] span').forEach((span,i)=>{if(nav[i])span.textContent=tr(nav[i]);});
  document.querySelectorAll('#navPalcos span, #btnPalcos span').forEach(span=>{span.textContent=tr('Palcos');});
  return {country,code,name,tr,controls,genres,mixes};
}
let LocaleUI=readDesktopLocale();
