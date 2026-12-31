(() => {
  'use strict';
  if (window.top !== window) return;
  // The browser may reuse this tab and navigate only to a new fragment.
  window.addEventListener('hashchange', () => {
    if (/^#[a-f0-9]{64}$/.test(location.hash)) location.reload();
  });
  const challenge = location.hash.slice(1);
  const ios = new URLSearchParams(location.search).get('ios') === '1';
  try { history.replaceState(null,'',location.pathname); } catch {}
  const $ = id => document.getElementById(id);
  const back = $('back'), retry = $('retry'), title = $('title'), info = $('info');
  if (!/^[a-f0-9]{64}$/.test(challenge)) {
    title.textContent='Abra o Lume Music';
    info.textContent='Retome a compra pelo aplicativo.';
    return;
  }
  async function check(direct = false) {
    retry.hidden = true;
    $('direct').hidden = true;
    title.textContent='Preparando seu Pix…';
    info.textContent='Aguarde um instante.';
    let saved;
    try { if (!direct) saved = localStorage.getItem('lume.music.origin.v1'); }
    catch {
      title.textContent='O navegador bloqueou os dados do site';
      info.textContent='Permita os dados do site e tente novamente ou continue sem a visita salva.';
      retry.hidden = $('direct').hidden = false;
      return;
    }
    const ref = /^[a-f0-9]{24}$/.test(saved) ? saved : null;
    const controller = new AbortController(), timer = setTimeout(()=>controller.abort(),9000);
    try {
      const result = await fetch('https://lume-music-painel.adriano-s-almeida.chatgpt.site/api/purchase/origin',{
        method:'POST',mode:'cors',credentials:'omit',cache:'no-store',redirect:'error',
        signal:controller.signal, headers:{'Content-Type':'application/json'},body:JSON.stringify({challenge,ref})
      });
      if (!result.ok || (await result.json()).ok !== true) throw Error('missing receipt');
    } catch {
      title.textContent='Não foi possível continuar';
      info.textContent='Confira a conexão e tente novamente. Este passo não gera cobrança.';
      retry.hidden=false;
      return;
    } finally { clearTimeout(timer); }
    title.textContent='Continue no Lume Music';
    info.textContent=ios
      ? 'Volte ao Lume Music pelo seletor de apps para concluir o Pix. Se você usa o LiveContainer, volte a ele. Não feche o app.'
      : 'Se o aplicativo não abrir sozinho, volte a ele para concluir o Pix.';
    back.href='lumemusic://checkout-ready#'+challenge;
    back.hidden=false;
    // Avoid a broken automatic URL-scheme prompt for LiveContainer guests.
    if (!ios && !document.hidden) location.replace(back.href);
  }
  retry.onclick=()=>check();
  $('direct').onclick=()=>check(true);
  check();
})();
