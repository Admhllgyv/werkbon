// No-write transfer acceptance. The staging hostname is a proposed dedicated
// ADM test host, not provisioned by this extension. No production fallback.
const PREVIEW_ORIGIN='https://timewax-test.admtechnics.be';
function validatePreviewKey(key){
  if(typeof key!=='string'||!/^twr_[a-f0-9]{64}$/.test(key))throw Error('Ayrı aktarım test anahtarını girin.');
}
function buildPreview(state,selected,now=Date.now()){
  const v=state?.views?.[selected],age=now-Date.parse(v?.observedAt);
  if(![0,1].includes(selected)||!v||v.sourceIndex!==selected||v.complete!==false||v.ambiguous!==0||!Number.isFinite(age)||age>600000||age< -60000)
    throw Error('Seçili çalışan görünümünü yeniden okuyun.');
  const sources=state.sources;
  if(!Array.isArray(sources)||sources.length!==2||sources.some(s=>typeof s!=='string'||!/^ADM\s/i.test(s))||sources[0].toLowerCase()===sources[1].toLowerCase())throw Error('Kaynak eşleşmesi geçersiz.');
  if(!Array.isArray(v.rows)||!v.rows.length||v.rows.length>200)throw Error('Test için kodlu plan örneği bulunamadı.');
  const rows=v.rows.map(r=>{
    if(!Array.isArray(r.people)||!r.people.includes(selected))throw Error('Plan kaynağı uyuşmuyor.');
    // Never use a co-booked person's row as a replacement for their own
    // selected Agenda observation. The preview receiver gets only this source.
    return {date:r.date,code:r.code,title:r.title,people:[selected]};
  }).sort((a,b)=>a.date.localeCompare(b.date)||a.code.localeCompare(b.code));
  return {version:1,complete:false,observedAt:v.observedAt,sources:[...sources],ambiguous:0,skipped:v.skipped,rows};
}
async function sendPreview(payload,key,fetchImpl=fetch){
  validatePreviewKey(key);
  const data=await fetchImpl(PREVIEW_ORIGIN+'/api/timewax-reader/preview',{
    method:'POST',headers:{Authorization:'Bearer '+key,'Content-Type':'application/json'},
    credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer',signal:AbortSignal.timeout(15000),body:JSON.stringify(payload)
  });
  if(!data.ok)throw Error('Test sunucusu aktarımı kabul etmedi (HTTP '+data.status+').');
  const receipt=await data.json();
  const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify(payload.rows)))),b=>b.toString(16).padStart(2,'0')).join('');
  const counts=[0,0];for(const row of payload.rows)for(const i of row.people)counts[i]++;
  if(receipt?.ok!==true||receipt.mode!=='preview-only'||receipt.complete!==false||receipt.stored!==false||receipt.plans!==payload.rows.length||receipt.personDays!==counts[0]+counts[1]||JSON.stringify(receipt.bySource)!==JSON.stringify(counts)||receipt.sha256!==digest||!Number.isFinite(Date.parse(receipt.receivedAt)))
    throw Error('Sunucudan gelen doğrulama özeti uyuşmuyor.');
  return receipt;
}
if(typeof module!=='undefined')module.exports={PREVIEW_ORIGIN,buildPreview,sendPreview,validatePreviewKey};
