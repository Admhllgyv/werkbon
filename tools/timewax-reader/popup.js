const KEY='timewaxMonitor';
const first=document.getElementById('first'),second=document.getElementById('second');
const read=document.getElementById('read'),start=document.getElementById('start'),stop=document.getElementById('stop');
const autoRefresh=document.getElementById('autoRefresh'),refresh=document.getElementById('refresh');
const status=document.getElementById('status'),summary=document.getElementById('summary'),result=document.getElementById('result');
let current=null,busy=false;
function buttons(){
  first.disabled=second.disabled=!!current?.running||busy;
  autoRefresh.disabled=!!current?.running||busy;
  refresh.hidden=!current?.running;refresh.disabled=busy||!!current?.pending;
  read.disabled=busy;start.disabled=busy||!!current?.running;
  stop.hidden=!current?.running;stop.disabled=busy;
}
function render(state){
  current=state;if(state?.running)autoRefresh.checked=state.autoRefresh===true;buttons();
  status.textContent=state?(state.running?'Otomatik okuma açık · ':'')+(state.message||'Okuma bekleniyor.'):'Hazır.';
  const r=state?.result;
  summary.hidden=result.hidden=!r;
  if(!r){summary.textContent=result.textContent='';return;}
  summary.textContent=`${r.plans} plan / ${r.personDays} kişi-gün · ${r.ambiguous} belirsiz, ${r.skipped} kodsuz · Başarılı okuma: ${state.reads} · Arka sekme: ${state.backgroundReads||0} · Yenileme: ${state.refreshes||0}/${state.attempts||0} · Son: ${new Date(state.readAt).toLocaleTimeString('tr-TR')}`;
  result.textContent=r.rows.map(row=>`${row.date} | ${row.code} | ${row.title}\n${row.people.map(i=>state.sources[i]).join(', ')}`).join('\n\n');
}
async function command(action){
  if(busy)return;
  busy=true;buttons();status.textContent='Kontrol ediliyor…';
  try{
    const payload={action,autoRefresh:autoRefresh.checked};
    if(action!=='stop'&&!(['read','refresh'].includes(action)&&current?.running)){
      const sources=[first.value.trim(),second.value.trim()];
      if(sources.some(s=>!/^ADM\s/i.test(s))||sources[0].toLowerCase()===sources[1].toLowerCase())throw new Error('İki farklı ADM kaynak adını girin.');
      const [tab]=await chrome.tabs.query({active:true,currentWindow:true});
      if(!tab?.id||!/^https:\/\/apps\.timewax\.com\/calendar\/?(?:[?#].*)?$/.test(tab.url||''))throw new Error('Önce Timewax Agenda sekmesini açın.');
      await chrome.storage.local.set({sources});
      Object.assign(payload,{tabId:tab.id,sources});
    }
    const reply=await chrome.runtime.sendMessage(payload);
    if(!reply?.ok)throw new Error(reply?.message||'Okuma başarısız.');
    render(reply.state);
  }catch(e){status.textContent=e.message||'Okuma başarısız.';}finally{busy=false;buttons();}
}
read.addEventListener('click',()=>command('read'));
start.addEventListener('click',()=>command('start'));
stop.addEventListener('click',()=>command('stop'));
refresh.addEventListener('click',()=>command('refresh'));
chrome.storage.onChanged.addListener((changes,area)=>{if(area==='session'&&changes[KEY])render(changes[KEY].newValue||null);});
Promise.all([chrome.storage.local.get('sources'),chrome.storage.session.get(KEY)]).then(([{sources},stored])=>{
  const state=stored[KEY];const names=state?.running?state.sources:sources;
  if(Array.isArray(names)){first.value=names[0]||'';second.value=names[1]||'';}
  render(state||null);
}).catch(()=>{status.textContent='Yerel durum okunamadı.';});
