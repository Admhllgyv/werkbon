const first=document.getElementById('first'),second=document.getElementById('second');
const button=document.getElementById('read'),status=document.getElementById('status'),result=document.getElementById('result');
chrome.storage.local.get('sources').then(({sources})=>{
  if(Array.isArray(sources)){first.value=sources[0]||'';second.value=sources[1]||'';}
});
button.addEventListener('click',async()=>{
  button.disabled=true;result.hidden=true;result.textContent='';status.textContent='Okunuyor…';
  try{
    const sources=[first.value.trim(),second.value.trim()];
    if(sources.some(s=>!/^ADM\s/i.test(s))||sources[0]===sources[1])throw new Error('İki farklı ADM kaynak adını girin.');
    const [tab]=await chrome.tabs.query({active:true,currentWindow:true});
    if(!tab?.id||!/^https:\/\/apps\.timewax\.com\/calendar\/?(?:[?#].*)?$/.test(tab.url||''))throw new Error('Önce Timewax Agenda sekmesini açın.');
    await chrome.storage.local.set({sources});
    const [run]=await chrome.scripting.executeScript({target:{tabId:tab.id},func:readVisiblePlans,args:[sources]});
    const r=run?.result;if(!r?.ok)throw new Error(r?.message||'Okuma tamamlanamadı.');
    status.textContent=`${r.plans} plan / ${r.personDays} kişi-gün · ${r.ambiguous} belirsiz, ${r.skipped} proje kodu olmayan satır`;
    result.textContent=r.rows.map(row=>`${row.date} | ${row.code} | ${row.title}\n${row.people.map(i=>sources[i]).join(', ')}`).join('\n\n')||'Görünen eşleşme yok. Bu, plan olmadığı anlamına gelmez.';
    result.hidden=false;
  }catch(e){status.textContent=e.message||'Okuma başarısız.';}finally{button.disabled=false;}
});
