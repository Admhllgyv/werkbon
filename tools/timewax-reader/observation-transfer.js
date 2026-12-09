// Manual partial-observation recording, separate from preview and monitor.
// No persistent key, provider navigation, cookies or production fallback.
const OBSERVATION_ORIGIN='https://timewax-test.admtechnics.be';
const MONTHS=[
  ['jan','januari','january'],['feb','februari','february'],['mrt','mar','maart','march'],
  ['apr','april'],['mei','may'],['jun','juni','june'],['jul','juli','july'],
  ['aug','augustus','august'],['sep','sept','september'],['okt','oct','oktober','october'],
  ['nov','november'],['dec','december']
];
const OBS_DAY=86400000;
function obsInvalid(){throw Error('Seçili Timewax görünümünü yeniden okuyun; kayıt gönderilmedi.');}
function obsCompare(a,b){return a<b?-1:a>b?1:0;}
function obsClean(s){return String(s||'').replace(/\s+/g,' ').trim().replace(/[\u2013\u2014]/g,'-');}
function obsDate(y,m,d){
  if(!Number.isInteger(y)||y<2000||y>2100||m<1||m>12||d<1||d>31)obsInvalid();
  const date=[String(y),String(m).padStart(2,'0'),String(d).padStart(2,'0')].join('-');
  const ms=Date.parse(date+'T00:00:00Z');
  if(!Number.isFinite(ms)||new Date(ms).toISOString().slice(0,10)!==date)obsInvalid();
  return {date,ms};
}
function parseObservationPeriod(period){
  if(typeof period!=='string'||period.length>160)obsInvalid();
  // Use only the independently located Agenda period label; never infer a
  // date range from visible rows. At least one explicit year is mandatory.
  const match=obsClean(period).match(/^(\d{1,2}) ([a-z]+)\.?(?: (\d{4}))? *- *(\d{1,2}) ([a-z]+)\.?(?: (\d{4}))?$/i);
  if(!match||(!match[3]&&!match[6]))obsInvalid();
  const a=Number(match[1]),z=Number(match[4]);
  const m=MONTHS.findIndex(x=>x.includes(match[2].toLowerCase()))+1;
  const n=MONTHS.findIndex(x=>x.includes(match[5].toLowerCase()))+1;
  if(!m||!n)obsInvalid();
  const crosses=m*100+a>n*100+z;
  const y=match[3]?Number(match[3]):Number(match[6])-(crosses?1:0);
  const w=match[6]?Number(match[6]):Number(match[3])+(crosses?1:0);
  const first=obsDate(y,m,a),last=obsDate(w,n,z);
  if(last.ms<first.ms||last.ms-first.ms>34*OBS_DAY)obsInvalid();
  return {start:first.date,end:last.date};
}
function obsSources(sources){
  if(!Array.isArray(sources)||sources.length!==2||
    sources.some(s=>typeof s!=='string'||s!==s.trim()||!/^ADM\s/i.test(s)||s.length>100||/[\x00-\x1f\x7f]/.test(s))||
    new Set(sources.map(s=>obsClean(s).toLowerCase())).size!==2)obsInvalid();
}
function obsScope(sources,selected,period,key){
  obsSources(sources);
  if(![0,1].includes(selected)||key!==JSON.stringify([obsClean('Agenda - '+sources[selected]),period]))obsInvalid();
  return parseObservationPeriod(period);
}
function obsStamp(value,now){
  if(typeof value!=='string'||value.length!==24)obsInvalid();
  const at=Date.parse(value),age=now-at;
  if(!Number.isFinite(at)||new Date(at).toISOString()!==value||!Number.isFinite(age)||age>600000||age< -60000)obsInvalid();
}
function obsRows(list,selected,coded,range,ownOnly){
  if(!Array.isArray(list)||list.length>200)obsInvalid();
  const seen=new Set(),rows=[];
  for(const row of list){
    if(!row||!Array.isArray(row.people)||row.people.length<1||row.people.length>2||
      row.people.some(i=>![0,1].includes(i))||new Set(row.people).size!==row.people.length)obsInvalid();
    if(!row.people.includes(selected)){if(ownOnly)obsInvalid();continue;}
    const date=row.date,title=row.title;
    if(typeof date!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(date)||
      obsDate(Number(date.slice(0,4)),Number(date.slice(5,7)),Number(date.slice(8,10))).date!==date||
      date<range.start||date>range.end||typeof title!=='string'||!title||title.length>160||
      title!==title.trim()||/[\x00-\x1f\x7f]/.test(title))obsInvalid();
    if(coded&&(typeof row.code!=='string'||!/^[A-Z][0-9]{6}$/.test(row.code)))obsInvalid();
    if(!coded&&Object.hasOwn(row,'code'))obsInvalid();
    const item=coded?{date,code:row.code,title}:{date,title};
    const key=JSON.stringify([date,coded?row.code:title]);
    if(seen.has(key))obsInvalid();
    seen.add(key);rows.push(item);
  }
  return rows.sort((a,b)=>obsCompare(a.date,b.date)||obsCompare(coded?a.code:a.title,coded?b.code:b.title));
}
function makeObservation(sources,selected,period,scopeKey,observedAt,view,now,ownOnly){
  const range=obsScope(sources,selected,period,scopeKey);
  obsStamp(observedAt,now);
  if(!view||view.complete!==false||view.ambiguous!==0)obsInvalid();
  const rows=obsRows(view.rows,selected,true,range,ownOnly),uncoded=obsRows(view.uncoded,selected,false,range,ownOnly);
  if(rows.length+uncoded.length<1||rows.length+uncoded.length>200)obsInvalid();
  // Use selected-source uncoded count, not the global two-source counter.
  return {source:sources[selected],observation:{version:1,complete:false,observedAt,
    start:range.start,end:range.end,ambiguous:0,skipped:uncoded.length,rows,uncoded}};
}
function buildObservation(state,sources,now=Date.now()){
  const selected=state?.sourceIndex,view=state?.views?.[selected];
  if(!state||state.running||state.pending||!view||view.sourceIndex!==selected||
    state.checkedAt!==state.readAt||view.observedAt!==state.readAt||view.period!==state.period||
    JSON.stringify(state.sources)!==JSON.stringify(sources))obsInvalid();
  return makeObservation(sources,selected,view.period,state.scopeKey,view.observedAt,view,now,true);
}
function confirmLiveObservation(expected,sources,selected,live,now=Date.now()){
  const scope=live?.scope;
  if(live?.ok!==true||scope?.safe!==true||scope.sourceIndex!==selected||!Number.isFinite(scope.epoch))obsInvalid();
  // Keep the original timestamp for a safe exact retry. Never send a changed
  // payload that the owner has not explicitly re-read and selected.
  const checked=makeObservation(sources,selected,scope.period,scope.key,expected.observation.observedAt,live,now,false);
  if(JSON.stringify(checked)!==JSON.stringify(expected))obsInvalid();
  return checked;
}
function validateObservationKey(key){
  if(typeof key!=='string'||!/^two_[a-f0-9]{64}$/.test(key))
    throw Error('Bu çalışana ait ayrı kayıt anahtarını girin; önizleme anahtarı kullanılamaz.');
}
async function sendObservation(payload,key,fetchImpl=fetch){
  validateObservationKey(key);
  const content=JSON.stringify(payload);
  const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(content))),b=>b.toString(16).padStart(2,'0')).join('');
  let response,receipt;
  try{
    response=await fetchImpl(OBSERVATION_ORIGIN+'/api/timewax-reader/observation',{
      method:'POST',headers:{Authorization:'Bearer '+key,'Content-Type':'application/json'},
      credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer',
      signal:AbortSignal.timeout(15000),body:content});
  }catch{throw Error('Kayıt sonucu alınamadı. Aynı gözlemi tekrar deneyebilirsiniz.');}
  if(!response.ok)throw Error('Kayıt doğrulanamadı (HTTP '+response.status+').');
  try{receipt=await response.json();}catch{throw Error('Kayıt sonucu doğrulanamadı.');}
  const o=payload.observation;
  if(receipt?.ok!==true||receipt.mode!=='staging-observation'||receipt.complete!==false||
    !((receipt.stored===true&&receipt.duplicate===false)||(receipt.stored===false&&receipt.duplicate===true))||
    receipt.observedAt!==o.observedAt||receipt.coded!==o.rows.length||receipt.uncoded!==o.uncoded.length||
    receipt.observationSha256!==hash||typeof receipt.sha256!=='string'||!/^[a-f0-9]{64}$/.test(receipt.sha256))
    throw Error('Kayıt sonucu doğrulanamadı; tekrar denemeden önce sunucuyu kontrol edin.');
  return receipt;
}
if(typeof module!=='undefined')module.exports={OBSERVATION_ORIGIN,parseObservationPeriod,buildObservation,confirmLiveObservation,validateObservationKey,sendObservation};
