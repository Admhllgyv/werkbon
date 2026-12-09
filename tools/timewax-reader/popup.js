const KEY='timewaxMonitor';
const first=document.getElementById('first'),second=document.getElementById('second');
const read=document.getElementById('read'),start=document.getElementById('start'),stop=document.getElementById('stop');
const autoRefresh=document.getElementById('autoRefresh'),refresh=document.getElementById('refresh');
const status=document.getElementById('status'),summary=document.getElementById('summary'),result=document.getElementById('result');
const views=document.getElementById('views'),transfer=document.getElementById('transfer'),transferSource=document.getElementById('transferSource');
const transferKey=document.getElementById('transferKey'),transferStatus=document.getElementById('transferStatus');
let current=null,busy=false,transferring=false;
function buttons(){
  first.disabled=second.disabled=!!current?.running||busy;
  autoRefresh.disabled=!!current?.running||busy;
  refresh.hidden=!current?.running;refresh.disabled=busy||!!current?.pending;
  read.disabled=busy;start.disabled=busy||!!current?.running;
  stop.hidden=!current?.running;stop.disabled=busy;
  transfer.disabled=busy||transferring||!current?.views?.[transferSource.value]?.rows?.length;
}
function render(state){
  current=state;if(state?.running)autoRefresh.checked=state.autoRefresh===true;buttons();
  status.textContent=state?(state.running?'Otomatik okuma açık · ':'')+(state.message||'Okuma bekleniyor.'):'Hazır.';
  const r=state?.result;
  summary.hidden=result.hidden=!r;
  if(!r){summary.textContent=result.textContent='';views.hidden=true;return;}
  summary.textContent=`${r.plans} plan / ${r.personDays} kişi-gün · ${r.ambiguous} belirsiz, ${r.skipped} kodsuz · Başarılı okuma: ${state.reads} · Arka sekme: ${state.backgroundReads||0} · Yenileme: ${state.refreshes||0}/${state.attempts||0} · Son: ${new Date(state.readAt).toLocaleTimeString('tr-TR')}`;
  result.textContent=[...r.rows,...(r.uncoded||[])].sort((a,b)=>a.date.localeCompare(b.date)).map(row=>`${row.date} | ${row.code||'Kodsuz plan'} | ${row.title}\n${row.people.map(i=>state.sources[i]).join(', ')}`).join('\n\n');
  views.hidden=false;
  views.textContent=[0,1].map(i=>{
    const v=state.views?.[i];return v?`${state.sources[i]}: ${v.rows.length} kodlu, ${v.uncoded.length} kodsuz · ${v.period} · ${new Date(v.observedAt).toLocaleTimeString('tr-TR')}`:`${state.sources[i]}: ayrı görünüm henüz okunmadı`;
  }).join('\n');
  views.style.whiteSpace='pre-line';
  transferSource.options[0].textContent=state.sources[0];transferSource.options[1].textContent=state.sources[1];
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
transferSource.addEventListener('change',buttons);
transfer.addEventListener('click',async()=>{
  if(transferring||busy)return;
  // Only an explicit user click can grant the exact test-host permission and
  // transmit a selected, fresh observation. The secret never enters storage.
  let payload,key;
  try{payload=buildPreview(current,Number(transferSource.value));key=transferKey.value.trim();validatePreviewKey(key);}
  catch(e){transferStatus.textContent=e.message;return;}
  transferring=true;buttons();transferStatus.textContent='Test bağlantısı kontrol ediliyor…';
  try{
    const granted=await chrome.permissions.request({origins:[PREVIEW_ORIGIN+'/*']});
    if(!granted)throw Error('Test sunucusu izni verilmedi.');
    const receipt=await sendPreview(payload,key);
    transferStatus.textContent=`Doğrulandı: ${receipt.plans} plan / ${receipt.personDays} kişi-gün. Sunucuda kayıt oluşturulmadı.`;
  }catch(e){transferStatus.textContent=e.message||'Test aktarımı başarısız.';}
  finally{transferKey.value='';key='';transferring=false;buttons();}
});
chrome.storage.onChanged.addListener((changes,area)=>{if(area==='session'&&changes[KEY])render(changes[KEY].newValue||null);});
Promise.all([chrome.storage.local.get('sources'),chrome.storage.session.get(KEY)]).then(([{sources},stored])=>{
  const state=stored[KEY];const names=state?.running?state.sources:sources;
  if(Array.isArray(names)){first.value=names[0]||'';second.value=names[1]||'';}
  render(state||null);
}).catch(()=>{status.textContent='Yerel durum okunamadı.';});
