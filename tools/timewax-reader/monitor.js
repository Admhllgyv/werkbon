// Local-only, opt-in reader. No host permissions, network requests or credentials.
importScripts('reader.js');
const KEY='timewaxMonitor',ALARM='timewaxLocalRead';
const agenda=url=>/^https:\/\/apps\.timewax\.com\/calendar\/?(?:[?#].*)?$/.test(url||'');
const validSources=a=>Array.isArray(a)&&a.length===2&&new Set(a.map(s=>String(s).toLowerCase())).size===2&&a.every(s=>typeof s==='string'&&/^ADM\s/i.test(s)&&s.length<=100);
const get=async()=> (await chrome.storage.session.get(KEY))[KEY]||null;
const put=async state=>{await chrome.storage.session.set({[KEY]:state});return state;};
let tail=Promise.resolve();
function serial(fn){const next=tail.then(fn);tail=next.catch(()=>{});return next;}
async function stop(state,message){
  await chrome.alarms.clear(ALARM);
  return state?put({...state,running:false,message}):null;
}
async function sample(state){
  const checkedAt=new Date().toISOString();
  let tab;
  try{tab=await chrome.tabs.get(state.tabId);}catch{return stop(state,'Timewax sekmesi kapandı. Yeniden başlatın.');}
  if(!agenda(tab.url))return stop(state,'Timewax oturumu veya sekmesi değişti. Yeniden başlatın.');
  // Do not activate, wake or reload a discarded/frozen tab.
  if(tab.discarded||tab.frozen||tab.status==='loading')return put({...state,checkedAt,message:'Timewax sekmesi uyuyor veya yükleniyor. Eski sonuç korundu.'});
  const background=!tab.active;
  let r;
  try{
    const [run]=await chrome.scripting.executeScript({target:{tabId:state.tabId},func:readVisiblePlans,args:[state.sources,false]});
    r=run?.result;
  }catch{return stop(state,'Sayfa okuma izni sona erdi. Agenda ekranında yeniden başlatın.');}
  if(!r?.ok)return put({...state,checkedAt,message:(r?.message||'Okuma tamamlanamadı.')+' Eski sonuç korundu.'});
  if(!Array.isArray(r.rows)||!r.rows.length||r.ambiguous!==0)
    return put({...state,checkedAt,message:`${r.plans||0} plan / ${r.ambiguous||0} belirsiz. Önceki sonuç korundu; iptal çıkarımı yapılmadı.`});
  const same=JSON.stringify(state.result?.rows)===JSON.stringify(r.rows);
  return put({...state,checkedAt,readAt:checkedAt,reads:state.reads+1,backgroundReads:(state.backgroundReads||0)+(background?1:0),result:r,
    message:state.result?(same?'Görünen planlar aynı.':'Görünen planlar değişti; tam liste doğrulanmadı.'):'İlk görünür liste okundu.'});
}
async function run(msg){
  const old=await get();
  if(msg.action==='stop')return stop(old,'Otomatik okuma durduruldu.');
  if(msg.action!=='start'&&msg.action!=='read')throw new Error('Geçersiz işlem.');
  // While running, the explicit original target remains the target even if the popup is opened elsewhere.
  if(msg.action==='read'&&old?.running){msg={...msg,tabId:old.tabId,sources:old.sources};}
  if(!Number.isInteger(msg.tabId)||!validSources(msg.sources))throw new Error('İki farklı ADM kaynak adını girin.');
  const same=old?.tabId===msg.tabId&&JSON.stringify(old.sources)===JSON.stringify(msg.sources);
  if(old?.running&&!same)throw new Error('Önce mevcut otomatik okumayı durdurun.');
  const state=same?{...old}:{tabId:msg.tabId,sources:msg.sources,reads:0,backgroundReads:0,result:null,readAt:null,running:false};
  state.running=state.running||msg.action==='start';
  await put(state);
  const next=await sample(state);
  if(next?.running&&msg.action==='start')await chrome.alarms.create(ALARM,{periodInMinutes:1});
  return next;
}
chrome.runtime.onMessage.addListener((msg,sender,reply)=>{
  if(sender.id!==chrome.runtime.id||sender.url!==chrome.runtime.getURL('popup.html'))return false;
  serial(()=>run(msg)).then(state=>reply({ok:true,state}),e=>reply({ok:false,message:e.message||'Okuma başarısız.'}));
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
