const {chromium}=require('playwright');const fs=require('fs'),path=require('path');
const T=fs.readFileSync('banner.html','utf8');
const V={pt:{EYEBROW:'Novo no seu celular',H1:'Seu player,<br>agora em <span class="g">Liquid Glass.</span>',SUB:'Visual moderno, fluido e transparente em cada toque. Sem anúncios.',PLAT:'iPhone · Android · Windows · Fire Stick',BTN:'Baixe agora →'},
en:{EYEBROW:'New on your phone',H1:'Your player,<br>now in <span class="g">Liquid Glass.</span>',SUB:'A modern, fluid, translucent look in every tap. No ads.',PLAT:'iPhone · Android · Windows · Fire Stick',BTN:'Download now →'}};
(async()=>{const b=await chromium.launch();
for(const k in V){let h=T;for(const a in V[k])h=h.replace('__'+a+'__',V[k][a]);
fs.writeFileSync(`_${k}.html`,h);const pg=await b.newPage({viewport:{width:1600,height:900}});
await pg.goto('file://'+path.resolve(`_${k}.html`));await pg.waitForTimeout(500);
await pg.screenshot({path:`../lume-banner-${k}.png`});}
await b.close();})();
