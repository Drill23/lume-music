// Same-origin visit memory. No fingerprint, cross-site identifiers or reading the clipboard.
(() => {
  'use strict';
  if (window.top !== window) return;
  const key = 'lume.music.origin.v1', valid = /^[a-f0-9]{24}$/;
  const refs = new URLSearchParams(location.search).getAll('ref');
  let memory;
  try { memory = localStorage.getItem(key); } catch {}
  if (refs.length === 1 && valid.test(refs[0])) {
    memory = refs[0];
    try { localStorage.setItem(key,memory); } catch {}
    // Old partner links used to jump straight to the payment form.
    if (location.hash === '#vitalicio') {
      try { history.replaceState(null,'',location.pathname+location.search); } catch {}
    }
  }
  // If two campaigns were opened in separate tabs, the actual installer
  // click in this tab takes precedence over the other tab's earlier visit.
  document.addEventListener('click', event => {
    if (!valid.test(memory)) return;
    const a = event.target.closest?.('a[download]');
    if (!a) return;
    const url = new URL(a.href);
    if (url.origin === location.origin && /\.(apk|ipa|exe|zip)$/i.test(url.pathname)) {
      try { localStorage.setItem(key,memory); } catch {}
    }
  },true);
  window.lumeOrigin = {
    current: () => valid.test(memory) ? memory : undefined,
    mobileLink: (render) => {
      if (!valid.test(memory)) return;
      const slot = document.querySelector('#baixar .lead8');
      if (!slot) return;
      const labels = {
        'pt-BR':'Continuar no celular',en:'Continue on your phone',es:'Continuar en el móvil',fr:'Continuer sur le téléphone',
        de:'Auf dem Smartphone fortfahren',it:'Continua sul telefono',nl:'Ga verder op je telefoon',pl:'Kontynuuj na telefonie',
        ru:'Продолжить на телефоне',uk:'Продовжити на телефоні',tr:'Telefonda devam et',ar:'المتابعة على الهاتف',
        hi:'फ़ोन पर जारी रखें','zh-Hans':'在手机上继续','zh-Hant':'在手機上繼續',ja:'スマートフォンで続ける',ko:'휴대전화에서 계속',
        id:'Lanjutkan di ponsel',vi:'Tiếp tục trên điện thoại',th:'ดำเนินการต่อบนโทรศัพท์',sv:'Fortsätt på mobilen',
        el:'Συνέχεια στο κινητό',ro:'Continuă pe telefon',cs:'Pokračovat na telefonu'
      };
      const box = document.createElement('details'), label = document.createElement('summary');
      box.className = 'origin-qr';
      label.textContent = (labels[document.documentElement.lang] || labels.en) + ' · QR';
      box.append(label);
      box.addEventListener('toggle',()=>{
        if (!box.open || box.querySelector('svg') || !valid.test(memory)) return;
        const target = 'https://lume-music-enq.pages.dev/?ref='+memory+'#baixar';
        const area = document.createElement('a');
        area.href=target;
        area.setAttribute('aria-label',label.textContent);
        area.innerHTML=render(target);
        box.append(area);
      });
      slot.append(box);
    },
    finish: () => {
      document.querySelector('.origin-qr')?.remove();
      try { if (localStorage.getItem(key) === memory) localStorage.removeItem(key); } catch {}
      memory = undefined;
    }
  };
})();
