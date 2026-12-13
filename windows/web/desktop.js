// Recolher a navegação preserva o conteúdo e o foco.
(()=>{
 const doc=document.documentElement,button=document.getElementById('foldRail'),sidebar=document.querySelector('.sidebar');
 const storageKey='lume.glass.rail';let compact=false;
 try{compact=localStorage.getItem(storageKey)==='1'}catch{}
 const layout=()=>{
   doc.classList.toggle('compact',compact);
   button.setAttribute('aria-expanded',String(!compact));
   requestAnimationFrame(moveNavIndicator)
 };
 const toggle=()=>{compact=!compact;layout();try{localStorage.setItem(storageKey,compact?'1':'0')}catch{}};
 button.onclick=toggle;
 document.addEventListener('keydown',e=>{
   if(e.ctrlKey&&e.altKey&&e.key.toLowerCase()==='b'&&button.offsetWidth){e.preventDefault();toggle()}
 });
 const controls=[...sidebar.querySelectorAll('.nav-item')];
 for(const x of controls){
   x.title=x.textContent.trim();x.setAttribute('aria-label',x.title);
   x.addEventListener('keydown',e=>{
    let k=controls.indexOf(x);
    if(e.key==='ArrowDown')k++;else if(e.key==='ArrowUp')k--;else if(e.key==='Home')k=0;else if(e.key==='End')k=controls.length-1;else return;
    e.stopPropagation();e.preventDefault();controls[(k+controls.length)%controls.length].focus()
   })
 }
 layout();
 const motion=matchMedia('(prefers-reduced-motion:reduce)'),opacity=matchMedia('(prefers-reduced-transparency:reduce)'),contrast=matchMedia('(forced-colors:active)');
 let userSolid=false;
 const adapt=()=>doc.classList.toggle('solid',userSolid||opacity.matches||contrast.matches);
 opacity.addListener(adapt);contrast.addListener(adapt);adapt();
 async function readSystem(){
  try{const r=await fetch('/api/ui-effects',{cache:'no-store'});if(r.ok){userSolid=(await r.json()).solid===true;adapt()}}catch{}
 }
 window.addEventListener('focus',readSystem);readSystem();
 for(const node of document.querySelectorAll('.player,.sidebar')){
   let queued=false;
   node.addEventListener('pointermove',e=>{
    if(queued||userSolid||motion.matches||document.body.classList.contains('lite'))return;
    queued=true;requestAnimationFrame(()=>{queued=false;const r=node.getBoundingClientRect();node.style.setProperty('--beam',Math.round(100*(e.clientX-r.left)/r.width)+'%')})
   },{passive:true})
 }
})();
