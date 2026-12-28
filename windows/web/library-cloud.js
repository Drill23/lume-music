// Shared editing protocol. Never serialize the account, queue, paths or download records.
const LumeLibrary = (() => {
  'use strict';
  const base = 'https://lume-music-painel.adriano-s-almeida.chatgpt.site/p/#';
  const keyOf = raw => /^(?:https:\/\/lume-music-painel\.adriano-s-almeida\.chatgpt\.site\/p\/?#|lumemusic:\/\/playlist\/)([A-Za-z0-9_-]{43})$/.exec(String(raw).trim())?.[1] || null;
  const safeID = id => typeof id==='string' && id.length>0 && id.length<=512 && !/^(?:device_|files_|ipod_|radio:|podcast:|ipod-library:|content:|file:|https?:|\/|[a-z]:\\|__proto__$|prototype$|constructor$)/i.test(id) && !/[\x00-\x1f]/.test(id);
  const playable = t => t && safeID(t.id) && !!t.title && !/^(?:Aparelho|Arquivos|Podcast|Radio|Local)$/i.test(t.sourceService) && !/^(?:radio:|podcast:|ipod-library:)/i.test(t.videoId);
  const art = value => /^https:\/\/(?:[a-z0-9-]+\.)*(?:ytimg\.com|googleusercontent\.com|ggpht\.com|dzcdn\.net|mzstatic\.com|scdn\.co|spotifycdn\.com|deezer\.com)\//i.test(value) ? value.split(/[?#]/)[0] : '';
  const when = v => Math.min(Date.now()+300000,Math.max(0,Math.round(Number(v)||0)));
  const nextTime = (now,...previous) => Math.min(now+300000, Math.max(now,...previous.map(v=>(Number(v)||0)+1)));
  function track(t,sharing=false) {
    return {id:t.id,title:t.title,artist:t.artist||'',album:t.album||'',duration:t.duration||0,isExplicit:!!t.isExplicit,
      artworkURL:sharing?'':art(t.artworkURL),sourceService:t.sourceService||'Lume',
      videoId:/^[a-zA-Z0-9_-]{11}$/.test(t.videoId)?t.videoId:undefined};
  }
  const union = (left,right) => [...new Set([...(left||[]),...(right||[])])];
  function selected(a,ids) {
    const out=[];
    for (const id of new Set(ids||[])) {
      if(!safeID(id)) continue;
      const t=a.tracksById[id];
      if(playable(t)) out.push(t);
    }
    return out;
  }
  function share(a,p) {
    const tracks=selected(a,p.trackIds).map(t=>track(t,true));
    if(!tracks.length) throw Error('Só é possível compartilhar músicas do catálogo.');
    return {playlistId:p.id,name:p.name,tracks};
  }
  // Seed existing choices once. Future edits change the clock of just that setting.
  function capturePrefs(a,now=Date.now()) {
    const p=a.preferences||{}, current=a.cloudPrefs||{};
    const name=String(a.userName||'').trim().slice(0,128);
    const fade=Number.isFinite(p.crossfadeSeconds)?Math.min(12,Math.max(-1,p.crossfadeSeconds)):0;
    const mode=['Natural','Grave Intenso','Voz & Karaokê','Cinema 3D','Modo Noite','Personalizado'].includes(p.soundProfile)?p.soundProfile:'Natural';
    const gains=Array.from({length:5},(_,i)=>Math.max(-12,Math.min(12,Number(p.customEQGains?.[i])||0)));
    const next={...current};
    function put(key,value,custom,extra={}) {
      const prior=current[key];
      if (prior && prior.value===value && (key!=='sound'||JSON.stringify(prior.gains)===JSON.stringify(gains))) return;
      next[key]={value,...extra,at:prior?Math.max(now,prior.at+1):Number(custom)};
    }
    put('name',name,!!name); put('fade',fade,fade!==0); put('sound',mode,mode!=='Natural',{gains});
    if(Object.keys(next).every(k=>current[k]===next[k])) return false;
    a.cloudPrefs=next;
    return true;
  }
  function settings(a,incoming) {
    if (!incoming) return;
    capturePrefs(a);
    const p=a.preferences ||= {};
    for (const key of ['name','fade','sound']) {
      const n=incoming[key];
      if (!n || (a.cloudPrefs[key]?.at||0)>n.at) continue;
      a.cloudPrefs[key]=n;
      if (key==='name') a.userName=n.value;
      if (key==='fade') p.crossfadeSeconds=n.value;
      if (key==='sound') {p.soundProfile=n.value;p.customEQGains=n.gains.slice();}
    }
  }
  function identity(doc) {
    // Position-only changes use the compact clock route instead of transmitting the library.
    return JSON.stringify({...doc,playback:undefined,listenedAt:undefined,totalListeningSeconds:undefined});
  }
  function tick(a,t,playing) {
    const track=t && a.tracksById[t.id];
    if(playing || !playable(track) || !(t.at>Math.max(a.listenedAt||0,a.historyClearedAt||0))) return false;
    a.listenedAt=t.at;
    a.linkResume={currentTrack:track,currentTime:t.seconds,isPlaying:false,queue:[]};
    return true;
  }
  function snapshot(a) {
    capturePrefs(a);
    const catalog=new Map();
    const playlists=a.playlists.filter(p=>p.id!=='lume_link_downloads').map(p=>{
      const ts=selected(a,p.trackIds);
      for(const t of ts) catalog.set(t.id,t);
      const partial=p.partial || p.trackIds.some(id=>safeID(id)&&!a.tracksById[id]);
      return {...(partial?{partial:true}:{}),id:p.id,name:p.name,subtitle:p.subtitle||'',artworkURL:art(p.artworkURL),sourceBadge:p.sourceBadge||'Lume',
        trackIds:ts.map(t=>t.id),createdAt:when(p.createdAt)||1,updatedAt:when(p.updatedAt||p.createdAt)||1};
    });
    const playCounts=Object.create(null);
    for(const t of selected(a,Object.keys(a.playCounts))) {
      if(a.playCounts[t.id]>0) {playCounts[t.id]=a.playCounts[t.id];catalog.set(t.id,t);}
    }
    const savedAlbums=a.savedAlbums.filter(x=>safeID(x.id)).map(x=>({id:x.id,title:x.title,artist:x.artist,
      artworkURL:art(x.artworkURL),genre:x.genre||'',year:x.year||'',releaseDate:x.releaseDate||'',tracks:(x.tracks||[]).filter(playable).map(t=>track(t))}));
    const pb=a.linkResume||a.playback, current=pb?.currentTrack;
    let playback;
    if(playable(current) && (!a.historyClearedAt || a.listenedAt>a.historyClearedAt)) {
      catalog.set(current.id,current);
      playback={currentTrack:track(current),currentTime:Math.max(0,Math.round(pb.currentTime||0))};
    }
    return {playlists,historyClearedAt:when(a.historyClearedAt),prefs:a.cloudPrefs,deletedPlaylists:(a.deletedPlaylists||[]).filter(x=>x.id!=='lume_link_downloads').map(x=>({id:x.id,at:when(x.at)})),
      playlistTracks:[...catalog.values()].map(t=>track(t)),favorites:selected(a,a.favoriteIds).map(t=>track(t)),
      followedArtists:a.followedArtists.slice(),savedAlbums,recentTracks:selected(a,a.recentIds).slice(0,120).map(t=>track(t)),
      playCounts,totalListeningSeconds:Math.floor(a.totalListeningSeconds||0),listenedAt:when(a.listenedAt),playback,
      marks:(a.marks||[]).filter(m=>m.list!=='lume_link_downloads' && (m.kind==='artist'||safeID(m.id)))
        .map(m=>({kind:m.kind,id:m.id,list:m.list||undefined,at:when(m.at),removed:!!m.removed,name:m.kind==='rename'?m.name:undefined}))};
  }
  const editKey = m => JSON.stringify([m.kind,m.list||'',m.kind==='artist'?m.id.toLowerCase():m.id]);
  function reconcile(a,edits) {
    const all=new Map();
    for(const m of [...(a.marks||[]),...(edits||[])]) {
      const key=editKey(m),old=all.get(key);
      if(!old || m.at>old.at || (m.at===old.at && (m.removed || m.kind==='rename'))) all.set(key,m);
    }
    a.marks=[...all.values()];
    const gone=(kind,id)=>all.get(editKey({kind,id}))?.removed;
    a.favoriteIds=a.favoriteIds.filter(id=>!gone('favorite',id));
    a.followedArtists=a.followedArtists.filter(id=>!gone('artist',id));
    a.savedAlbums=a.savedAlbums.filter(x=>!gone('album',x.id));
    const changes=new Map();
    for(const m of a.marks) if(m.kind==='track'){
      if(!changes.has(m.list)) changes.set(m.list,[]);
      changes.get(m.list).push(m);
    }
    for(const p of a.playlists) {
      const name=all.get(editKey({kind:'rename',id:p.id}))?.name;
      if(name) p.name=name;
      if(!changes.has(p.id))continue;
      const ids=new Set(p.trackIds);
      for(const m of changes.get(p.id)) {
        if(m.removed) ids.delete(m.id);
        else if(a.tracksById[m.id]) ids.add(m.id);
      }
      p.trackIds=[...ids];
    }
  }
  function rename(a,id,raw,at=Date.now()) {
    const p=a.playlists.find(x=>x.id===id), name=raw.trim().slice(0,60);
    if(!p||!name)return;
    at=nextTime(at,p.createdAt,p.updatedAt,previous(a,'rename',id));
    p.name=name; p.updatedAt=at;
    reconcile(a,[{kind:'rename',id,removed:false,at,name}]);
  }
  function previous(a,kind,id,list) {
    const key=editKey({kind,id,list});
    return a.marks?.find(m=>editKey(m)===key)?.at;
  }
  function mark(a,kind,id,removed,list,now=Date.now()) {
    if(kind!=='artist' && !safeID(id))return;
    const at=nextTime(now,previous(a,kind,id,list));
    reconcile(a,[{kind,id,list:list||undefined,at,removed}]);
  }
  function markFavorites(a,ids,now=Date.now()) {
    const times=new Map((a.marks||[]).filter(m=>m.kind==='favorite').map(m=>[m.id,m.at]));
    reconcile(a,ids.map(id=>({kind:'favorite',id,at:nextTime(now,times.get(id)),removed:false})));
  }
  function editTrack(a,p,id,removed,now=Date.now()) {
    const at=nextTime(now,p.updatedAt,p.createdAt,previous(a,'track',id,p.id));
    p.updatedAt=at;
    if(removed)p.trackIds=p.trackIds.filter(x=>x!==id);
    else if(!p.trackIds.includes(id))p.trackIds.push(id);
    if(safeID(id)) reconcile(a,[{kind:'track',id,list:p.id,at,removed}]);
  }
  function receiveAddition(a,e) {
    const id=e.track?.id,list=e.playlistId;
    if(!list || !playable(e.track) || !Number.isSafeInteger(e.at) || e.at<1 ||
      a.deletedPlaylists?.some(d=>d.id===list))return false;
    const at=when(e.at), prior=previous(a,'track',id,list);
    if(prior>=at)return false;
    let p=a.playlists.find(x=>x.id===list);
    if(!p) {
      p={id:list,name:e.playlistName,createdAt:1,updatedAt:1,trackIds:[],partial:true};
      a.playlists.unshift(p);
    }
    if(!prior && !p.partial && p.updatedAt>at && !p.trackIds.includes(id))return false;
    if(!a.tracksById[id])a.tracksById[id]=e.track;
    p.updatedAt=Math.max(at,p.updatedAt||0);
    reconcile(a,[{kind:'track',id,list,at,removed:false}]);
    return true;
  }
  function deletePlaylist(a,id,now=Date.now()) {
    const p=a.playlists.find(x=>x.id===id);
    if(!p)return;
    const old=(a.deletedPlaylists||[]).filter(t=>t.id===id).reduce((v,t)=>Math.max(v,t.at),0);
    const at=nextTime(now,p.updatedAt,p.createdAt,old);
    a.deletedPlaylists=[...(a.deletedPlaylists||[]).filter(t=>t.id!==id),{id,at}];
    a.playlists=a.playlists.filter(x=>x.id!==id);
  }
  function clearHistory(a,now=Date.now()) {
    const historyClearedAt=nextTime(now,a.listenedAt,a.historyClearedAt);
    history(a,{historyClearedAt},false);
  }
  // Put shared entries in the account's order, preserving private and pending items in place.
  function inAccountOrder(items,ids,key) {
    if (items.length<2 || ids.length<2) return items;
    const shared=new Set(ids), byId=new Map(items.map(item=>[key(item),item]));
    const ordered=[...shared].filter(id=>byId.has(id)).map(id=>byId.get(id));
    if (ordered.length!==items.filter(item=>shared.has(key(item))).length) return items;
    let i=0;
    return items.map(item=>shared.has(key(item))?ordered[i++]:item);
  }
  function merge(a,b,playing=false) {
    const missing=new Set();
    for (const p of a.playlists) for(const id of p.trackIds) if(!a.tracksById[id])missing.add(id);
    for (const t of [...(b.playlistTracks||[]),...(b.favorites||[]),...(b.recentTracks||[])]) {
      if(playable(t) && !a.tracksById[t.id]) a.tracksById[t.id]=t;
    }
    const tomb=new Map();
    for(const d of [...(a.deletedPlaylists||[]),...(b.deletedPlaylists||[])]) tomb.set(d.id,Math.max(d.at,tomb.get(d.id)||0));
    a.deletedPlaylists=Array.from(tomb,([id,at])=>({id,at}));
    const lists=new Map(a.playlists.map(p=>[p.id,p]));
    for (const p of b.playlists||[]) {
      const old=lists.get(p.id);
      if (old && !old.partial && !p.partial && (old.updatedAt||old.createdAt||0)>(p.updatedAt||p.createdAt||0)) continue;
      const base=(p.partial && old && !old.partial)?old:p;
      const ids=old && (old.partial || p.partial) ? union(base.trackIds,base===old?p.trackIds:old.trackIds) : [...p.trackIds];
      const present=new Set(ids);
      for (const [i,id] of (old?.trackIds||[]).entries()) if ((missing.has(id)||!playable(a.tracksById[id])) && !present.has(id)) {
        ids.splice(i,0,id);present.add(id);
      }
      lists.set(p.id,{...base,trackIds:ids,updatedAt:Math.max(old?.updatedAt||0,p.updatedAt||p.createdAt||0)});
    }
    a.playlists=[...lists.values()].filter(p=>!tomb.has(p.id)||tomb.get(p.id)<(p.updatedAt||p.createdAt||0));
    a.favoriteIds=union(a.favoriteIds,(b.favorites||[]).map(t=>t.id));
    const artists=new Map();
    for(const name of union(a.followedArtists,b.followedArtists)) if(!artists.has(name.toLowerCase()))artists.set(name.toLowerCase(),name);
    a.followedArtists=[...artists.values()];
    const albums=new Map(a.savedAlbums.map(x=>[x.id,x]));
    for(const x of b.savedAlbums||[]) if(!albums.has(x.id)) albums.set(x.id,x);
    a.savedAlbums=[...albums.values()];
    settings(a,b.prefs);
    history(a,b,playing);
    reconcile(a,b.marks);
    a.playlists=inAccountOrder(a.playlists,(b.playlists||[]).map(p=>p.id),p=>p.id);
    a.favoriteIds=inAccountOrder(a.favoriteIds,(b.favorites||[]).map(t=>t.id),id=>id);
    a.followedArtists=inAccountOrder(a.followedArtists,(b.followedArtists||[]).map(s=>s.toLowerCase()),s=>s.toLowerCase());
    a.savedAlbums=inAccountOrder(a.savedAlbums,(b.savedAlbums||[]).map(x=>x.id),x=>x.id);
  }
  function history(a,b,playing) {
    if ((b.historyClearedAt||0)<(a.historyClearedAt||0)) return;
    if ((b.historyClearedAt||0)>(a.historyClearedAt||0)) {
      a.historyClearedAt=b.historyClearedAt;
      a.recentIds=[];a.playCounts={};a.playedFingerprints=[];a.totalListeningSeconds=0;a.listenedAt=0;delete a.linkResume;
    }
    for(const [id,n] of Object.entries(b.playCounts||{})) if(safeID(id)) a.playCounts[id]=Math.max(n,a.playCounts[id]||0);
    a.totalListeningSeconds=Math.max(a.totalListeningSeconds||0,b.totalListeningSeconds||0);
    const recent=(b.recentTracks||[]).map(t=>t.id);
    if (!playing && b.listenedAt>(a.listenedAt||0)) {
      a.listenedAt=b.listenedAt;
      a.linkResume=b.linkResume||b.playback;
      a.recentIds=union(recent,a.recentIds).slice(0,150);
    } else a.recentIds=union(a.recentIds,recent).slice(0,150);
  }
  function addCopy(a,p,alsoFav) {
    const ts=p.tracks.filter(playable);
    const ids=[...new Set(ts.map(t=>t.id))];
    if (!ids.length) throw Error('Playlist sem músicas disponíveis.');
    const present=a.playlists.find(x=>x.name===p.name && x.trackIds.length===ids.length && ids.every((id,i)=>x.trackIds[i]===id));
    const at=Date.now();
    for(const t of ts) if(!a.tracksById[t.id])a.tracksById[t.id]=track(t);
    if(alsoFav) {
      a.favoriteIds=union(a.favoriteIds,ids);
      markFavorites(a,ids,at);
    }
    if(present)return present;
    const fresh={id:'pl_'+at.toString(36)+'_'+Math.random().toString(36).slice(2,10),name:p.name,
      sourceBadge:'Lume Music',trackIds:ids,createdAt:at,updatedAt:at};
    a.playlists.unshift(fresh);
    return fresh;
  }
  return {keyOf,url:key=>base+key,snapshot,merge,mark,rename,editTrack,deletePlaylist,clearHistory,markFavorites,receiveAddition,nextTime,reconcile,share,addCopy,capturePrefs,tick,identity,history};
})();
if(typeof module!=='undefined') module.exports=LumeLibrary;
