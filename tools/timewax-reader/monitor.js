// Local-only, opt-in reader. No host permissions, external API or credentials.
importScripts('reader.js');
const KEY='timewaxMonitor',ALARM='timewaxLocalRead',REFRESH_MS=300000,WAIT_MS=120000;
const agenda=url=>/^https:\/\/apps\.timewax\.com\/calendar\/?(?:[?#].*)?$/.test(url||'');
const validSources=a=>Array.isArray(a)&&a.length===2&&new Set(a.map(s=>String(s).toLowerCase())).size===2&&a.every(s=>typeof s==='string'&&/^ADM\s/i.test(s)&&s.length<=100);
const get=async()=> (await chrome.storage.session.get(KEY))[KEY]||null;
const put=async state=>{await chrome.storage.session.set({[KEY]:state});return state;};
let tail=Promise.resolve();
function serial(fn){const next=tail.then(fn);tail=next.catch(()=>{});return next;}
async function stop(state,message){
  await chrome.alarms.clear(ALARM);
  return state?put({...state,running:false,pending:null,message}):null;
}
async function sample(state,manualRefresh=false){
  const now=Date.now(),checkedAt=new Date(now).toISOString();
  const waiting=message=>put({...state,checkedAt,message:message+' Eski sonuc korundu.'});
  const waitPending=message=>now-state.pending.at>WAIT_MS?stop(state,'Yenileme dogrulanamadi; Agenda ekranini kontrol edip yeniden baslatin. Eski sonuc korundu.'):waiting(message);
  let tab;
  try{tab=await chrome.tabs.get(state.tabId);}catch{return stop(state,'Timewax sekmesi kapandi. Yeniden baslatin.');}
  if(!agenda(tab.url))return stop(state,'Timewax oturumu veya sekmesi degisti. Yeniden baslatin.');
  if(tab.discarded||tab.frozen||tab.status==='loading')return state.pending?waitPending('Yenileme bekleniyor.'):waiting('Timewax sekmesi uyuyor veya yukleniyor.');
  const background=!tab.active;
  let r,scope=null;
  try{
    const [run]=await chrome.scripting.executeScript({target:{tabId:state.tabId},func:readVisiblePlans,args:[state.sources,false,true]});
    r=run?.result;
    const v=r?.scope;
    if(v&&typeof v.key==='string'&&Number.isFinite(v.epoch)&&[0,1].includes(v.sourceIndex)&&typeof v.period==='string'&&v.period.length<=160)scope=v;
  }catch{return stop(state,'Sayfa okuma izni sona erdi. Agenda ekraninda yeniden baslatin.');}
  if(state.pending){
    if(scope&&scope.key!==state.pending.key)return stop(state,'Yenileme sonrasi calisan veya tarih gorunumu degisti. Eski sonuc korundu.');
    if(!scope||scope.epoch===state.pending.epoch)return waitPending('Yeni belge ve ayni gorunum bekleniyor.');
  }else if(state.running&&state.scopeKey&&scope&&scope.key!==state.scopeKey){
    return stop(state,'Secili calisan veya tarih degisti. Yeni gorunumu onaylayip yeniden baslatin.');
  }
  if(!r?.ok||!Array.isArray(r.rows)||!Array.isArray(r.uncoded)||(!r.rows.length&&!r.uncoded.length)||r.ambiguous!==0||r.complete!==false){
    const message=r?.ok?`${r.plans||0} plan / ${r.ambiguous||0} belirsiz. Iptal cikarimi yapilmadi.`:(r?.message||'Okuma tamamlanamadi.');
    return state.pending?waitPending(message):waiting(message);
  }
  // Each observation belongs to an exact selected resource and period.
  // Keep the other source's last observation; do not merge completeness or
  // treat missing rows as cancellations. Bound the cache to two observations.
  if(!scope||!scope.safe)return state.pending?waitPending('Guvenli Agenda gorunumu bekleniyor.'):waiting('Tarih/kaynak gorunumu veya ekran durumu dogrulanamadi.');
  const result=Object.fromEntries(Object.entries(r).filter(([key])=>key!=='scope'));
  const selected=scope.sourceIndex,ownRows=r.rows.filter(row=>row.people.includes(selected)),ownUncoded=r.uncoded.filter(row=>row.people.includes(selected));
  if(!ownRows.length&&!ownUncoded.length)return state.pending?waitPending('Secili calisanin gorunen plani yok.'):waiting('Secili calisanin gorunen plani yok; iptal cikarimi yapilmadi.');
  const same=JSON.stringify(state.result?.rows)===JSON.stringify(r.rows)&&JSON.stringify(state.result?.uncoded)===JSON.stringify(r.uncoded);
  const observation={sourceIndex:selected,period:scope.period,observedAt:checkedAt,complete:false,rows:ownRows,uncoded:ownUncoded,skipped:r.skipped,ambiguous:r.ambiguous};
  let next={...state,checkedAt,readAt:checkedAt,reads:state.reads+1,sourceIndex:selected,period:scope.period,scopeKey:scope.key,
    backgroundReads:(state.backgroundReads||0)+(background?1:0),result,views:{...state.views,[selected]:observation},
    message:state.result?(same?'Gorunen planlar ayni.':'Gorunen planlar degisti; tam liste dogrulanmadi.'):'Ilk gorunen liste okundu.'};
  if(state.pending){
    next={...next,pending:null,refreshes:(state.refreshes||0)+1,refreshAt:checkedAt,scopeKey:scope.key,
      message:'Sayfa yenilendi; ayni calisan ve tarih gorunumunde okundu.'};
    return put(next);
  }
  if(scope&&!next.scopeKey)next.scopeKey=scope.key;
  const due=next.autoRefresh&&background&&now-(next.lastAttempt||now)>=REFRESH_MS;
  if(!manualRefresh&&!due)return put(next);
  if(!next.running||!scope?.safe||scope.key!==next.scopeKey)return put({...next,message:'Yenileme kosullari saglanmadi; plan korundu.'});
  // Persist the intended reload before asking Chrome. A later alarm must see
  // a different document epoch AND the same scope before counting success.
  next={...next,pending:{key:scope.key,epoch:scope.epoch,at:now},lastAttempt:now,attempts:(next.attempts||0)+1,
    message:'Normal sayfa yenilemesi baslatildi; yeni okuma bekleniyor.'};
  await put(next);
  try{await chrome.tabs.reload(state.tabId);}catch{return stop(next,'Tarayici yenilemesi basarisiz; eski sonuc korundu.');}
  return next;
}
async function run(msg){
  const old=await get();
  if(msg.action==='stop')return stop(old,'Otomatik okuma durduruldu.');
  if(!['start','read','refresh'].includes(msg.action))throw new Error('Gecersiz islem.');
  if(msg.action==='refresh'&&!old?.running)throw new Error('Once otomatik okumayi baslatin.');
  if(old?.running&&['read','refresh'].includes(msg.action))msg={...msg,tabId:old.tabId,sources:old.sources};
  if(!Number.isInteger(msg.tabId)||!validSources(msg.sources))throw new Error('Iki farkli ADM kaynak adini girin.');
  const same=old?.tabId===msg.tabId&&JSON.stringify(old.sources)===JSON.stringify(msg.sources);
  if(old?.running&&!same)throw new Error('Once mevcut otomatik okumayi durdurun.');
  const sameSources=JSON.stringify(old?.sources)===JSON.stringify(msg.sources);
  let state=same?{...old}:{tabId:msg.tabId,sources:msg.sources,reads:0,backgroundReads:0,result:null,readAt:null,running:false,attempts:0,refreshes:0,views:sameSources?old.views||{}:{}};
  if(!state.running)state={...state,scopeKey:null,pending:null,autoRefresh:false};
  if(msg.action==='start'&&!state.running){
    state={...state,running:true,autoRefresh:msg.autoRefresh===true,scopeKey:null,pending:null,lastAttempt:Date.now()};
  }
  await put(state);
  const next=await sample(state,msg.action==='refresh');
  if(next?.running&&msg.action==='start')await chrome.alarms.create(ALARM,{periodInMinutes:1});
  return next;
}
chrome.runtime.onMessage.addListener((msg,sender,reply)=>{
  if(sender.id!==chrome.runtime.id||sender.url!==chrome.runtime.getURL('popup.html'))return false;
  serial(()=>run(msg)).then(state=>reply({ok:true,state}),e=>reply({ok:false,message:e.message||'Okuma basarisiz.'}));
  return true;
});
chrome.alarms.onAlarm.addListener(alarm=>{
  if(alarm.name!==ALARM)return;
  return serial(async()=>{
    const state=await get();
    if(!state?.running){await chrome.alarms.clear(ALARM);return;}
    await sample(state);
  }).catch(()=>{});
});
chrome.tabs.onUpdated.addListener((id,change)=>{
  if(change.status!=='complete')return;
  return serial(async()=>{
    const state=await get();
    if(state?.running&&state.pending&&state.tabId===id)await sample(state);
  }).catch(()=>{});
});
