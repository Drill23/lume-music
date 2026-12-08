import asyncio,sys
from playwright.async_api import async_playwright
T=open('banner.html').read()
V={'pt':dict(EYEBROW='Novo no seu celular',H1='Seu player não tem <span class="g">toca-discos.</span><br>O Lume tem.',SUB='Vinil, fita K7 e ondas que dançam com a música. Sem anúncios, sem pressa.',PLAT='iPhone · Android · Windows · Fire Stick',BTN='Baixe agora →'),
'en':dict(EYEBROW='New on your phone',H1='Your music player has no <span class="g">turntable.</span><br>Lume does.',SUB='Vinyl, cassette tape and waves that dance to your music. No ads, no rush.',PLAT='iPhone · Android · Windows · Fire Stick',BTN='Download now →')}
async def main():
    async with async_playwright() as p:
        b=await p.chromium.launch();
        for k,v in V.items():
            h=T
            for a,c in v.items(): h=h.replace('__%s__'%a,c)
            open('_%s.html'%k,'w').write(h)
            pg=await b.new_page(viewport={'width':1600,'height':900},device_scale_factor=1)
            await pg.goto('file://'+__import__('os').path.abspath('_%s.html'%k)); await pg.wait_for_timeout(500)
            await pg.screenshot(path='../lume-banner-%s.png'%k)
        await b.close()
asyncio.run(main())
