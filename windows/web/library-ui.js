// Direct changes are sent after a short debounce. The complete local state is
// durable, so the first exchange after a restart can always retry offline edits.
const AccountLibrary = (() => {
  'use strict';
  let owner,revision=0,last='',lastPlayed='',status='',busy=false,queued=false,inviting=false,timer;
  function label() { return status || 'Biblioteca automática entre aparelhos da mesma conta.'; }
  function show(text) {
    status=text;
    const node=$('#cloudStatus');
    if(node) node.textContent=label();
  }
  async function call(a,route,payload={}) {
    if (!hasAccess(a) || LS.get('offlineMode',false)) throw Error('Conecte o Lume Music à internet.');
    const res=await fetch('/api/cloud/'+route,{method:'POST',headers:{'Content-Type':'application/json'},
      body:JSON.stringify({profile:a.access.deviceId||'',payload})});
    if (S.acc!==a) throw Error('A conta mudou.');
    const data=await res.json().catch(()=>null);
    if (!res.ok || !data?.ok) {
      throw Error(({
        401:'Abra o Lume Music atualizado no celular para validar a conta.',
        403:'Abra o Lume Music atualizado no celular para validar o vínculo.',
        404:route==='read'?'Link inválido, expirado ou cancelado.':'Recurso indisponível nesta versão do servidor.',
        413:'A lista ultrapassa o limite. Seus dados locais continuam salvos.',
        429:route==='sync'?'Muitas alterações. A sincronização será retomada em breve.':'Limite de links atingido. Tente novamente mais tarde.'
      })[res.status] || 'Sem conexão com a biblioteca. Tentaremos novamente.');
    }
    return data;
  }
  function soon(){clearTimeout(timer);timer=setTimeout(sync,650);}
  async function sync() {
    const a=S.acc;
    if(!hasAccess(a) || !a.access.isLifetime) return;
    if(busy){queued=true;return;}
    if(a!==owner) {owner=a;revision=0;last='';lastPlayed='';show('');}
    if(LS.get('offlineMode',false)) { show('Modo offline. A biblioteca será sincronizada ao reconectar.');return; }
    busy=true;
    try {
      if (S.playing) snapshotPlayback();
      const library=LumeLibrary.snapshot(a),signature=LumeLibrary.identity(library);
      const track=library.playback?.currentTrack?.id;
      const upload=signature!==last || (S.playing && track && track!==lastPlayed);
      const tick=(!upload && S.playing && track) ? {id:track,seconds:library.playback.currentTime,at:library.listenedAt}:undefined;
      const result=await call(a,'sync',{v:1,revision,library:upload?library:undefined,tick});
      if(S.acc!==a)return;
      if(result.library) {
        // A local edit during the request must be sent before consuming a new revision.
        if(LumeLibrary.identity(LumeLibrary.snapshot(a))!==signature){queued=true;return;}
        const settingsBefore=JSON.stringify(a.cloudPrefs), clockBefore=a.listenedAt;
        const beforeResume=a.linkResume?.currentTrack?.id;
        LumeLibrary.merge(a,result.library,S.playing);
        if(settingsBefore!==JSON.stringify(a.cloudPrefs)) {
          applyEQ();paintChrome();
          if (route().v==='settings' && !document.activeElement?.matches('input,textarea')) render(false);
        }
        last=LumeLibrary.identity(LumeLibrary.snapshot(a));
        lastPlayed=track;
        if(last!==signature || clockBefore!==a.listenedAt) {
          const changed=(route().v==='home' && beforeResume!==a.linkResume?.currentTrack?.id) ||
            library.playlists.length!==a.playlists.length || JSON.stringify(library.playlists)!==JSON.stringify(result.library.playlists) ||
            JSON.stringify(library.favorites)!==JSON.stringify(result.library.favorites) || JSON.stringify(library.followedArtists)!==JSON.stringify(result.library.followedArtists) ||
            JSON.stringify(library.savedAlbums)!==JSON.stringify(result.library.savedAlbums) || JSON.stringify(library.recentTracks)!==JSON.stringify(result.library.recentTracks);
          persist(true); paintFavs(); renderSidePlaylists();
          if (changed && ['home','library','playlist','album','replay'].includes(route().v)) render(false);
        }
      } else if(!result.revision) {last='';}
      else {
        if (upload && result.unchanged) {
          if (LumeLibrary.identity(LumeLibrary.snapshot(a))!==signature) {queued=true;return;}
          last=signature;lastPlayed=track;
        }
        const before=a.linkResume?.currentTrack?.id;
        if (LumeLibrary.tick(a,result.tick,S.playing)) {
          persist(true);
          if (route().v==='home' && before!==result.tick.id) render(false);
        }
      }
      revision=result.revision;
      show('Sincronizada às '+new Date().toLocaleTimeString([], {hour:'2-digit',minute:'2-digit'})+' · mesma conta, mesmo acervo.');
    } catch(e) { if(S.acc===a)show(e.message); }
    finally {busy=false;if(queued){queued=false;soon();}}
  }
  async function send(pl,revoke=false) {
    const a=S.acc;
    if(!a?.access?.isLifetime) return toast('Para gerar links pelo computador, use uma conta Vitalício.','close');
    try {
      if(revoke) {
        if(!await dialog({title:'Cancelar links desta playlist?',sub:'Os links que você gerou vão parar de funcionar. Cópias já importadas continuam com os amigos.',ok:'Cancelar links',danger:true}))return;
        if(a!==S.acc)return;
        await call(a,'revoke',{playlistId:pl.id});
        toast('Links cancelados.');return;
      }
      const info=LumeLibrary.share(a,pl),skip=pl.trackIds.length-info.tracks.length;
      if(!await dialog({title:'Compartilhar “'+pl.name+'”?',sub:'Qualquer pessoa com o link poderá ver e copiar as '+info.tracks.length+' músicas por 30 dias.'+
        (skip?' Itens locais ou indisponíveis ficam de fora ('+skip+').':'')+' Mudanças posteriores não alteram a cópia.',ok:'Gerar link'}))return;
      if(a!==S.acc)return;
      const result=await call(a,'share',info);
      if(!/^[\w-]{43}$/.test(result.key))throw Error('O servidor não devolveu o link.');
      const url=LumeLibrary.url(result.key);
      try {await navigator.clipboard.writeText(url);toast('Link copiado. Válido por 30 dias.','copy');}
      catch(_) { await dialog({title:'Link da playlist',sub:'Pressione Ctrl+C para copiar.',input:true,readOnly:true,value:url,ok:'Concluir'}); }
    } catch(e) { if(S.acc===a)toast(e.message,'close'); }
  }
  async function receive(key,alsoFav=false) {
    const a=S.acc;
    if(inviting || !hasAccess(a))return false;
    inviting=true;
    try {
      const {playlist:p}=await call(a,'read',{key});
      if(S.acc!==a||!p?.tracks?.length) return false;
      const sample=p.tracks.slice(0,3).map(t=>t.title+' · '+t.artist).join(' / ');
      if(!await dialog({title:p.name,sub:p.tracks.length+' músicas. '+sample+(p.tracks.length>3?'…':'')+' Salvar uma cópia independente na sua biblioteca?',ok:'Importar'})) return false;
      if(S.acc!==a)return false;
      const pl=LumeLibrary.addCopy(a,p,alsoFav);
      persist(true);soon();renderSidePlaylists();paintFavs();go('playlist',{id:pl.id});toast('Playlist na sua biblioteca.');
      return true;
    }catch(e){if(S.acc===a)toast(e.message,'close');return false;}
    finally{inviting=false;}
  }
  let checking=false;
  async function check() {
    if(checking||inviting||document.hidden||!hasAccess(S.acc)||document.querySelector('.modal:not(.hidden)'))return;
    checking=true;
    try {
      const {key}=await call(S.acc,'inbox');
      if(key)await receive(key);
    }catch(_){} finally{checking=false;}
  }
  function flush() {
    const a=S.acc;
    if(!hasAccess(a) || !a.access.isLifetime || LS.get('offlineMode',false)) return;
    try {
      const library=LumeLibrary.snapshot(a);
      if(a!==owner || LumeLibrary.identity(library)===last) return;
      const raw=JSON.stringify({profile:a.access.deviceId||'',payload:{v:1,revision,library}});
      const blob=new Blob([raw],{type:'application/json'});
      // Browsers have a small shared keepalive budget. A larger edit keeps its
      // local copy for normal sync and the automatic retry on the next launch.
      if(blob.size<=60000 && navigator.sendBeacon('/api/cloud/sync',blob)) return;
      sync();
    } catch(_) { /* The locally persisted edit will be retried. */ }
  }
  function start(){
    sync();check();setInterval(sync,20000);setInterval(check,4000);
    window.addEventListener('online',sync);
    window.addEventListener('pagehide',flush);
    window.addEventListener('focus',()=>{check();soon();});
    document.addEventListener('visibilitychange',()=>{if(document.hidden)sync();else {check();soon();}});
  }
  return {start,soon,receive,send,label};
})();
