const {chromium}=require('playwright');const fs=require('fs'),path=require('path');
const T=fs.readFileSync('banner.html','utf8');
const V={pt:{EYEBROW:'Novo no seu celular',H1:'Seu player não tem<br><span class="g">toca-discos.</span><br>O Lume tem.',SUB:'Vinil, fita K7 e ondas que dançam com a música. Sem anúncios, sem pressa.',PLAT:'iPhone · Android · Windows · Fire Stick',BTN:'Baixe agora →'},
en:{EYEBROW:'New on your phone',H1:'Your music player<br>has no <span class="g">turntable.</span><br>Lume does.',SUB:'Vinyl, cassette tape and waves that dance to your music. No ads, no rush.',PLAT:'iPhone · Android · Windows · Fire Stick',BTN:'Download now →'}};
(async()=>{const b=await chromium.launch();
for(const k in V){let h=T;for(const a in V[k])h=h.replace('__'+a+'__',V[k][a]);
fs.writeFileSync(`_${k}.html`,h);const pg=await b.newPage({viewport:{width:1600,height:900}});
await pg.goto('file://'+path.resolve(`_${k}.html`));await pg.waitForTimeout(500);
await pg.screenshot({path:`../lume-banner-${k}.png`});}
await b.close();})();
