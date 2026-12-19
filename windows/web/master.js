// Studio is a local view over the existing audio decks. No second audio engine.
(() => {
  const splash=document.createElement('div');
  splash.id='lumeIntro';
  splash.innerHTML='<div class="soundprint"><i></i><i></i><i></i><img src="/sigil.png?build=82" alt=""></div><strong>Lume Music</strong>';
  splash.onclick=()=>splash.remove();
  if(LS.get('intro8',true)&&!matchMedia('(prefers-reduced-motion: reduce)').matches){
    document.body.append(splash);setTimeout(()=>splash.remove(),1450)
  }
  let queueRev=0, startup;
  let frame, poll, secondary, floating, mini, previous, qKey, lyrics, deadline=0, minutes=0, count=0, startWithScenes=false;
  const stop = () => {
    clearTimeout(startup);
    if(frame)frame.remove();
    if(secondary&&!secondary.closed)secondary.close();
    if(floating)floating.remove();
    if(mini)mini.remove();
    secondary=floating=mini=frame=null;clearInterval(poll)
  };
  function compact(kind){
    stop();
    const holder=document.createElement('section');
    holder.className='studio-card '+kind;
    const label=document.createElement('span');holder.append(label);
    for(const [name,run] of [['Anterior',prev],['Tocar ou pausar',togglePlay],['Próxima',()=>next()],['Expandir',()=>openStudio()],['Fechar',stop]]){
      const b=document.createElement('button');b.title=b.ariaLabel=name;
      b.innerHTML=ic(['prev','play','next','expand','close'][holder.children.length-1]);
      b.onclick=run;holder.append(b)
    }
    if(kind==='float')floating=holder;else mini=holder;
    document.body.append(holder);
    let drag=null;
    label.onpointerdown=e=>{label.setPointerCapture(e.pointerId);const r=holder.getBoundingClientRect();drag=[e.clientX-r.x,e.clientY-r.y]};
    label.onpointermove=e=>{if(!drag)return;holder.style.left=clamp(e.clientX-drag[0],0,innerWidth-holder.offsetWidth)+'px';holder.style.top=clamp(e.clientY-drag[1],0,innerHeight-holder.offsetHeight)+'px';holder.style.bottom=holder.style.right='auto'};
    label.onpointerup=label.onpointercancel=()=>drag=null;
    refresh();poll=setInterval(refresh,250)
  }
  function display(){
    const popup=window.open('','lume-display','popup,width=1024,height=640');
    if(!popup){frame?.contentWindow.document.body.classList.add('cinema');return}
    secondary=popup;
    popup.document.title='Lume Music';
    const v=popup.document.createElement('iframe');
    v.style='border:0;position:fixed;inset:0;width:100%;height:100%';v.src='/studio.html?build=82';
    v.style.visibility='hidden';
    popup.document.body.replaceChildren(v);
    popup.addEventListener('message',receive);
    v.onload=()=>{previous=null;refresh();v.contentWindow.focus()}
  }
  function fallback(created){
    if(!created||frame!==created)return;
    stop();
    openStage(S.stageMode || 'cover')
  }
  function update(view,data){
    if(!view)return;
    try{
      const target=view.contentWindow;
      if(typeof target.lume!=='function')return;
      if(target.lume(data)===true&&view.style.visibility==='hidden'){
        if(view===frame)clearTimeout(startup);
        view.style.visibility='visible';
        target.focus()
      }
    }catch(_){
      if(view===frame)fallback(view);
      else if(secondary&&!secondary.closed)secondary.close()
    }
  }
  function refresh(){
    const t=S.cur;
    if(!t||!S.acc||!$('#gate').classList.contains('hidden'))return stop();
    const a=activeDeck(),time=a.currentTime||0;
    if(floating||mini){
      const box=floating||mini;
      let text=t.title+' • '+t.artist;
      if(floating&&S.lyricsSynced)for(const l of S.lyrics){if(l.t>time+.18)break;text=l.text||text}
      box.firstChild.textContent=text;
      if(box.dataset.play!==String(S.playing)){box.dataset.play=S.playing;box.children[2].innerHTML=ic(S.playing?'pause':'play')}
      return
    }
    if(document.hidden&&(!secondary||secondary.closed))return;
    let buffer=0;
    for(let i=0;i<a.buffered.length;i++)if(a.buffered.start(i)<=time+.1&&a.buffered.end(i)>=time)buffer=a.buffered.end(i);
    const pref=S.acc.preferences;
    const data={stage:S.acc.stage,lang:LocaleUI.code,appearance:document.documentElement.getAttribute('data-theme')||'dark',opaque:document.documentElement.classList.contains('solid'),lowPower:document.body.classList.contains('lite'),volume:S.muted?0:S.vol,time,duration:Number.isFinite(a.duration)?a.duration:t.duration||0,buffer,playing:S.playing,loading:!!S.wantPlay&&a.readyState<3,liked:isFav(t),shuffle:S.shuffle,repeat:S.repeat!=='off',eq:pref.customEQGains,xf:pref.crossfadeSeconds,sleep:minutes};
    if(analyser&&S.playing){
      analyser.getByteFrequencyData(freq);
      data.bands=Array.from({length:24},(_,i)=>freq[Math.floor(Math.pow(i/24,2)*freq.length)]/255);
      data.level=data.bands.reduce((v,n)=>v+n,0)/24
    }
    if(previous!==t){
      Object.assign(data,{id:t.id,title:t.title,artist:t.artist,album:t.album,art:hiRes(t.artworkURL),brand:'/favicon.png',source:t.sourceService,live:isLive(t),local:S.acc.downloadedIds.includes(t.id),win:true,quality:'Lume Music',prefs:JSON.stringify(LS.get('studio8',{}))});
      if(startWithScenes){data.openScenes=true;startWithScenes=false}
      previous=t;lyrics=null;qKey=null;count=0
    }
    if(lyrics!==S.lyrics){
      lyrics=S.lyrics;data.lines=lyrics.map(l=>[l.t,l.text,l.translated||'']);data.synced=S.lyricsSynced
    }
    if(count++%5===0){
      const q=S.queue.slice(S.idx+1,S.idx+41),sig=S.idx+':'+q.map(x=>x.id).join('|');
      if(qKey!==sig){data.queueRev=++queueRev;data.queue=q.map((x,j)=>[j+S.idx+1,x.title,x.artist,x.artworkURL]);qKey=sig}
    }
    update(frame,data);
    if(secondary&&!secondary.closed)update(secondary.document.querySelector('iframe'),data)
  }
  window.openStudio=(showScenes=false)=>{
    stop();previous=null;startWithScenes=!!showScenes;
    frame=document.createElement('iframe');frame.title='Lume Music • Tocando agora';frame.id='lumeStudio';
    const created=frame;
    // Keep the current player visible while the new one receives its first song.
    created.style.visibility='hidden';
    created.onerror=()=>fallback(created);
    startup=setTimeout(()=>fallback(created),5000);
    created.onload=()=>{
      if(frame!==created)return;
      if(typeof created.contentWindow.lume!=='function'){fallback(created);return}
      previous=null;refresh();
      if(frame===created)poll=setInterval(refresh,105)
    };
    created.src='/studio.html?build=82';document.body.append(created)
  };
  function receive(e){
    if(!frame||e.origin!==location.origin)return;
    const other=secondary&&!secondary.closed&&e.source===secondary.frames[0];
    if(e.source!==frame.contentWindow&&!other)return;
    const {name,arg}=e.data||{},i=Number(arg),p=S.acc.preferences;
    switch(name){
      case 'ready':previous=null;break;
      case 'close':if(other)secondary.close();else stop();return;
      case 'classic':stop();openStage(S.stageMode);return;
      case 'prefs':try{const view=JSON.parse(arg);LS.set('studio8',view);
        const select=document.getElementById('setStage');if(select)select.value=String(view.mode);
        if(!S.acc.stage)previous=null}catch{}break;
      case 'prev':prev();break;
      case 'next':next();break;
      case 'volume':if(Number.isFinite(i))setVolume(i);break;
      case 'mute':toggleMute();break;
      case 'play':togglePlay();break;
      case 'random':toggleShuffle();break;
      case 'repeat':cycleRepeat();break;
      case 'love':toggleFav(S.cur);break;
      case 'seek':if(isFinite(i)&&isFinite(activeDeck().duration))activeDeck().currentTime=clamp(i,0,activeDeck().duration);break;
      case 'queueNext':case 'queueList':case 'remove':case 'move':{
        const [from,to,rev]=String(arg).split(',').map(Number);
        const visible=S.queue.slice(S.idx+1,S.idx+41);
        const valid=rev===queueRev&&qKey===S.idx+':'+visible.map(t=>t.id).join('|');
        qKey=null;count=0;
        if(!valid||![from,to].every(j=>Number.isInteger(j)&&j>S.idx&&j<=S.idx+visible.length))break;
        if(name==='queueNext'){playNextInQueue(S.queue[from]);break}
        if(name==='queueList'){if(!isLive(S.queue[from]))playlistPicker(S.queue[from],innerWidth/2,innerHeight/2);break}
        if(name==='remove'){S.queue.splice(from,1);S.prewarmId=null;renderSidePanel();persist()}
        else reorderUpcoming(from,to);
        break
      }
      case 'jump':
        if(!Number.isInteger(i)||i<=S.idx||i>=S.queue.length)return;
        S.idx=i;playCurrent();
        S.prewarmId=null;renderSidePanel();persist();count=0;break;
      case 'eq':{
        const gains=arg.split(',').map(Number);
        if(gains.length===5&&gains.every(g=>Math.abs(g)<=12)){
          p.customEQGains=gains;
          const match=Object.entries(EQ_PRESETS).find(([,vals])=>vals.every((v,idx)=>Math.abs(v-gains[idx])<0.05));
          p.soundProfile=match?match[0]:'Personalizado';
          applyEQ();persist()
        }break
      }
      case 'fade':if([-1,0,3,6,9].includes(i)){p.crossfadeSeconds=i;persist()}break;
      case 'timer':
        if(![0,15,30,45,60].includes(i))return;
        clearTimeout(deadline);minutes=i;
        if(i)deadline=setTimeout(()=>{minutes=0;if(S.playing)togglePlay()},i*60000);
        break;
      case 'share':navigator.clipboard?.writeText(S.cur.title+' • '+S.cur.artist+' — Lume Music').then(()=>toast('Copiado','check')).catch(()=>toast('Cópia indisponível','close'));break;
      case 'mini':compact('mini');return;
      case 'floating':compact('float');return;
      case 'display':display();return;
      case 'travel':activeDeck().preload='auto';break;
    }
    refresh()
  }
  window.syncStudioTheme=()=>{
    if(frame||(secondary&&!secondary.closed))refresh();
  };
  window.addEventListener('message',receive);
  window.addEventListener('pagehide',stop)
})();
