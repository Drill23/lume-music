const test = require('node:test');
const assert = require('node:assert/strict');
const cloud = require('../web/library-cloud.js');
const key = 'b'.repeat(43), tr = id => ({id, title:'Teste '+id, artist:'A', url:'secret', access:'secret', artworkURL:'file://secret'});
function account() {
  return {access:{token:'secret'},playedFingerprints:['secret'],tracksById:{a:tr('a'),b:tr('b'),device_1:tr('device_1')},
    favoriteIds:['a','device_1'],recentIds:['b'],followedArtists:['Artista'],savedAlbums:[],playCounts:{a:3,device_1:3},listenedAt:10,
    playlists:[{id:'pl1',name:'Minha',createdAt:1,updatedAt:2,trackIds:['a','device_1']}],deletedPlaylists:[],marks:[]};
}
test('strict public links only, no query strings or other hosts',()=>{
  assert.equal(cloud.keyOf(cloud.url(key)),key);
  assert.equal(cloud.keyOf('lumemusic://playlist/'+key),key);
  for(const x of ['https://evil/p/#'+key,'lumemusic://playlist/'+key+'?id=2',cloud.url(key)+'@bad','']) assert.equal(cloud.keyOf(x),null);
});
test('only whitelisted metadata, keep empty playlist and private songs local',()=>{
  const a=account(); a.playlists.push({id:'p2',name:'Vazia',trackIds:[]});
  const b=cloud.snapshot(a);
  assert.deepEqual(b.playlists.map(p=>p.trackIds),[['a'],[]]);
  assert.doesNotMatch(JSON.stringify(b),/secret|device_|file:|access/);
  assert.deepEqual(cloud.share(a,a.playlists[0]).tracks.map(t=>t.id),['a']);
  a.playlists[0].trackIds.push('missing');
  const partial=cloud.snapshot(a);
  assert.equal(partial.playlists[0].partial,true);
  assert.deepEqual(partial.playlists.map(p=>p.trackIds),[['a'],[]]);
  assert.deepEqual(cloud.share(a,a.playlists[0]).tracks.map(t=>t.id),['a']);
  b.playlists[1].name='Recebida'; b.playlists[1].updatedAt=12;
  cloud.merge(a,b); assert.ok(a.playlists[0].trackIds.includes('missing'));
  assert.equal(a.playlists[1].name,'Recebida');
  b.playlistTracks.push(tr('missing')); b.playlists[0].trackIds.push('missing');
  cloud.merge(a,b); assert.equal(a.tracksById.missing.title,'Teste missing');
  assert.deepEqual(cloud.share(a,a.playlists[0]).tracks.map(t=>t.id),['a','missing']);
});
test('receive rename and new song without dropping local files or replacing playback',()=>{
  const a=account(), b=cloud.snapshot(a);
  b.playlists[0]={...b.playlists[0],name:'Outra',trackIds:['b','a'],updatedAt:3};
  b.listenedAt=9;
  a.playback={currentTrack:tr('a')};
  cloud.merge(a,b);
  assert.equal(a.playlists[0].name,'Outra');
  assert.deepEqual(a.playlists[0].trackIds.filter(id=>id!=='device_1'),['b','a']);
  assert.ok(a.playlists[0].trackIds.includes('device_1'));
  assert.equal(a.playback.currentTrack.id,'a');
  const copy=JSON.stringify(a); cloud.merge(a,b); assert.equal(JSON.stringify(a),copy);
});
test('offline operations survive stale LAN, and deletion wins ties',()=>{
  const a=account(), b=cloud.snapshot(a);
  cloud.mark(a,'favorite','a',true,null,10);
  cloud.mark(a,'artist','Artista',true,null,10);
  cloud.mark(a,'track','a',true,'pl1',10);
  cloud.mark(a,'track','b',false,'pl1',10);
  cloud.merge(a,b);
  assert.deepEqual(a.playlists[0].trackIds,['device_1','b']);
  assert.deepEqual(a.favoriteIds,['device_1']);
  assert.deepEqual(a.followedArtists,[]);
  cloud.merge(a,{...b,deletedPlaylists:[{id:'pl1',at:10}]});
  assert.deepEqual(a.playlists,[]);
  cloud.merge(a,b);assert.deepEqual(a.playlists,[]);
});
test('a repeated import opens the same copy and does not replace a list with the same name',()=>{
  const a=account(), p={name:'Minha',tracks:[tr('b'),tr('a'),tr('a')]};
  const fresh=cloud.addCopy(a,p,false);
  assert.equal(a.playlists.length,2);assert.deepEqual(fresh.trackIds,['b','a']);
  assert.equal(fresh.id,cloud.addCopy(a,p,false).id);
  assert.equal(a.playlists.length,2);
});

test('shared profile has independent clocks, ignores unrelated device options and preserves remote timestamps',()=>{
  const a=account();a.userName='Ana';
  a.preferences={crossfadeSeconds:0,soundProfile:'Natural',customEQGains:[0,0,0,0,0],theme:'secret'};
  const first=cloud.snapshot(a);
  assert.deepEqual(first.prefs.name,{value:'Ana',at:1});
  assert.equal(first.prefs.fade.at,0);
  assert.equal(JSON.stringify(first.prefs).includes('secret'),false);
  a.preferences.crossfadeSeconds=6;
  assert.ok(cloud.capturePrefs(a,150));
  assert.equal(cloud.snapshot(a).prefs.fade.at,150);
  const sound={value:'Personalizado',gains:[-1,2,0,-2,0],at:200};
  cloud.merge(a,{...first,prefs:{...first.prefs,sound}});
  assert.equal(a.preferences.crossfadeSeconds,6);
  assert.deepEqual(a.preferences.customEQGains,sound.gains);
  assert.equal(cloud.snapshot(a).prefs.sound.at,200);
  assert.equal(cloud.capturePrefs(a,650),false);
  assert.equal(JSON.stringify(cloud.share(a,a.playlists[0])).includes('Ana'),false);
});
test('history reset survives old snapshots and compact progress never starts playback',()=>{
  const a=account(), old=cloud.snapshot(a);
  cloud.merge(a,{historyClearedAt:100});
  cloud.merge(a,old);
  assert.deepEqual(a.recentIds,[]);
  assert.deepEqual(a.playCounts,{});
  assert.equal(a.historyClearedAt,100);
  const b=account();
  assert.equal(cloud.tick(b,{id:'a',at:300,seconds:45},true),false);
  assert.equal(cloud.tick(b,{id:'a',at:300,seconds:45},false),true);
  assert.equal(cloud.tick(b,{id:'a',at:290,seconds:25},false),false);
  assert.equal(b.linkResume.currentTime,45);
  assert.equal(b.linkResume.isPlaying,false);
  const one=cloud.identity(cloud.snapshot(b));
  b.linkResume.currentTime=83;b.listenedAt=410;
  assert.equal(one,cloud.identity(cloud.snapshot(b)));
});

test('a later edit to the track list does not undo an independent rename',()=>{
  const a=account(), b=cloud.snapshot(a);
  const p=a.playlists[0];
  cloud.rename(a,p.id,'Meu novo nome',100);
  b.playlists[0].trackIds.push('b'); b.playlists[0].updatedAt=130;
  cloud.merge(a,b);
  assert.equal(a.playlists[0].name,'Meu novo nome');
  assert.deepEqual(a.playlists[0].trackIds.filter(id=>id!=='device_1'),['a','b']);
  assert.equal(cloud.snapshot(a).marks.find(m=>m.kind==='rename').name,'Meu novo nome');
});

test('all clients see the same account order, preserving device-only entries and custom track order',()=>{
  const a=account();
  a.playlists.push({id:'lume_link_downloads',name:'Local',trackIds:['device_1']});
  a.followedArtists.push('B');
  a.savedAlbums.push({id:'um',title:'Um',tracks:[]},{id:'dois',title:'Dois',tracks:[]});
  a.favoriteIds.push('b');
  const b=cloud.snapshot(a);
  b.playlists.unshift({id:'nova',name:'Nova',createdAt:80,trackIds:['b','a']});
  b.favorites.reverse();b.followedArtists.reverse();b.savedAlbums.reverse();
  cloud.merge(a,b);
  assert.deepEqual(a.playlists.map(p=>p.id),['nova','lume_link_downloads','pl1']);
  assert.deepEqual(a.playlists[0].trackIds,['b','a']);
  assert.deepEqual(a.favoriteIds,['b','device_1','a']);
  assert.deepEqual(a.followedArtists,['B','Artista']);
  assert.deepEqual(a.savedAlbums.map(x=>x.id),['dois','um']);
  const copy=JSON.stringify(a);cloud.merge(a,b);assert.equal(JSON.stringify(a),copy);
});

test('clearing history keeps a paused queue local without sending its old playback',()=>{
  const a=account();
  a.playback={currentTrack:tr('a'),currentTime:52,isPlaying:false,queue:[tr('a')]};
  cloud.merge(a,{historyClearedAt:100});
  assert.equal(cloud.snapshot(a).playback,undefined);
  assert.equal(a.playback.queue[0].id,'a');
  a.listenedAt=150;
  assert.equal(cloud.snapshot(a).playback.currentTime,52);
});

test('edits after a clock 10s ahead beat previous values and replaying the old document',()=>{
  const a=account(),p=a.playlists[0],now=Date.now(),ahead=now+10000;
  p.createdAt=p.updatedAt=a.listenedAt=a.historyClearedAt=ahead;
  a.marks=[{kind:'favorite',id:'a'},{kind:'track',id:'a',list:p.id},{kind:'rename',id:p.id,name:p.name}]
    .map(m=>({...m,at:ahead,removed:false}));
  const stale=cloud.snapshot(a);
  assert.equal(stale.playlists[0].updatedAt,ahead);
  cloud.mark(a,'favorite','a',true,null,now);
  cloud.editTrack(a,p,'a',true,now);
  assert.equal(p.updatedAt,ahead+1);
  cloud.rename(a,p.id,'Depois',now);
  assert.equal(p.updatedAt,ahead+2);
  cloud.clearHistory(a,now);
  cloud.merge(a,stale);
  assert.equal(a.historyClearedAt,ahead+1);
  assert.ok(a.marks.every(m=>m.at>ahead));
  assert.equal(a.playlists[0].name,'Depois');
  assert.deepEqual(a.playlists[0].trackIds,['device_1']);
  assert.deepEqual(a.favoriteIds,['device_1']);
  cloud.deletePlaylist(a,p.id,now);
  cloud.merge(a,stale);
  assert.deepEqual(a.playlists,[]);
  assert.equal(a.deletedPlaylists[0].at,ahead+3);
  assert.equal(cloud.nextTime(now,Number.MAX_SAFE_INTEGER),now+300000);
});
test('actions before a full sync advance the list and keep a positive mark, including a cold receiver',()=>{
  for(const cold of [false,true]){
    const a=account(),b=cloud.snapshot(a);
    if(cold)a.playlists=[];
    const event={at:45,playlistId:'pl1',playlistName:'Stub',track:tr('b')};
    assert.equal(cloud.receiveAddition(a,event),true);
    assert.equal(a.playlists[0].updatedAt,45);
    assert.equal(cloud.receiveAddition(a,event),false);
    assert.deepEqual(cloud.snapshot(a).marks,[{kind:'track',id:'b',list:'pl1',at:45,removed:false,name:undefined}]);
    cloud.merge(a,b);
    const p=a.playlists[0];
    assert.equal(p.name,'Minha');
    assert.deepEqual(p.trackIds.filter(id=>!id.startsWith('device_')),['a','b']);
    cloud.editTrack(a,p,'b',true,50);
    assert.equal(cloud.receiveAddition(a,event),false);
    assert.ok(!p.trackIds.includes('b'));
  }
});
