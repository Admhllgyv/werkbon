// Read-only Timewax export via an explicitly verified Google work-calendar mapping.
// No booking persistence or mutation of the ADM work ledger.
import {createHash} from 'node:crypto';
import {fail} from './api-support.mjs';
import {nowIso} from './auth.mjs';
import {timewaxPilotActive,pilotSourceHash} from './timewax-pilot.mjs';
import {observationMappedIds} from './timewax-observation-reader.mjs';
export const TIMEWAX_SCOPE='https://www.googleapis.com/auth/calendar.events.readonly';
const ID=/^[a-f0-9]{32}$/;
const DAY=86400000;
export function parseTimewaxMappings(raw){
  if(!raw)return [];
  let rows;
  const bad=()=>{throw new Error('Timewax kaynak eşleştirmesi geçersiz.');};
  try{rows=JSON.parse(raw);}catch{bad();}
  if(!Array.isArray(rows)||rows.length>100)bad();
  const ids=new Set(),pairs=new Set();
  for(const r of rows){
    if(!r||typeof r!=='object'||Array.isArray(r)||Object.keys(r).length!==3||
      !ID.test(r.userId||'')||typeof r.calendarId!=='string'||r.calendarId.length>254||
      !/^[^\s/\\?#\x00-\x1f]+@[A-Za-z0-9.-]+$/.test(r.calendarId)||
      typeof r.titlePrefix!=='string'||!/^\[[A-Z0-9._ -]{4,80}\] $/.test(r.titlePrefix)||
      ids.has(r.userId)||pairs.has(JSON.stringify([r.calendarId,r.titlePrefix])))bad();
    ids.add(r.userId);pairs.add(JSON.stringify([r.calendarId,r.titlePrefix]));
  }
  return rows;
}
export function timewaxConfigured(c){
  if(c.timewaxPilotEnabled===true)return timewaxPilotActive(c);
  return c.timewaxEnabled===true&&!!c.timewaxGoogleClientId&&!!c.timewaxGoogleClientSecret&&
    !!c.timewaxGoogleRefreshToken&&Array.isArray(c.timewaxMappings)&&c.timewaxMappings.length>0;
}
const mapping=(c,id)=>!timewaxConfigured(c)?null:c.timewaxPilotEnabled===true?
  (c.timewaxPilotWorkers.includes(id)?{userId:id,pilot:true}:null):c.timewaxMappings.find(r=>r.userId===id);
const sourceHash=r=>r.pilot?pilotSourceHash(r.userId):createHash('sha256').update(JSON.stringify([r.userId,r.calendarId,r.titlePrefix])).digest('hex');
const pendingSource='0'.repeat(64);
export async function timewaxAvailable(db,c,user){
  const rule=user&&mapping(c,user.id);
  return !!user&&Number(user.active)===1&&!!rule&&!!await db.one('SELECT 1 FROM timewax_access WHERE user_id=? AND source_hash=?',[user.id,sourceHash(rule)]);
}
export async function timewaxAccounts(db,c,adminId){
  const rows=await db.query("SELECT u.id,u.name,u.role,u.active,t.source_hash FROM users u LEFT JOIN timewax_access t ON t.user_id=u.id WHERE u.role='employee' OR u.id=? ORDER BY u.name,u.id LIMIT 101",[adminId]);
  if(rows.length>100)fail(422,'Timewax çalışan listesi çok büyük.');
  const observed=new Set(observationMappedIds(c));
  return {configured:timewaxConfigured(c),mode:timewaxConfigured(c)?(c.timewaxPilotEnabled===true?'browser-pilot':'google-calendar'):'unconfigured',accounts:rows.map(r=>{
    const rule=mapping(c,r.id);
    return {id:r.id,name:r.name,role:r.role,active:Number(r.active)===1,configured:!!rule,
      enabled:!!r.source_hash,sourceChanged:!!r.source_hash&&(!rule||r.source_hash!==sourceHash(rule)),
      observationAvailable:Number(r.active)===1&&!!rule&&r.source_hash===sourceHash(rule)&&observed.has(r.id)};
  })};
}
export async function updateTimewaxAccess(db,store,c,admin,changes){
  const current=await timewaxAccounts(db,c,admin.id),byId=new Map(current.accounts.map(a=>[a.id,a])),seen=new Set();
  for(const change of changes){
    if(!ID.test(change.userId)||seen.has(change.userId))fail(422,'Timewax çalışan seçimi geçersiz.');
    seen.add(change.userId);
    const a=byId.get(change.userId);
    if(!a)fail(404,'Timewax hesabı bulunamadı.');
    if(a.enabled!==change.expectedEnabled)fail(409,'Timewax erişimi değişmiş. Listeyi yenileyin.');
    if(change.enabled&&!a.active)fail(422,'Yalnızca etkin çalışanlara Timewax izni verilebilir.');
    if(change.enabled===a.enabled&&!a.sourceChanged)continue;
    if(change.enabled){
      const rule=mapping(c,a.id);
      await db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?) ON DUPLICATE KEY UPDATE source_hash=VALUES(source_hash),updated_at=VALUES(updated_at)',[a.id,rule?sourceHash(rule):pendingSource,nowIso()]);
    }
    else await db.execute('DELETE FROM timewax_access WHERE user_id=?',[a.id]);
    await store.audit(db,admin.id,'timewax_access_updated',a.id,{enabled:change.enabled});
  }
  return timewaxAccounts(db,c,admin.id);
}
function epochDay(v){
  if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(v)||v<'2000-01-01'||v>'2100-12-31')return null;
  const n=Date.parse(v+'T00:00:00Z');
  return Number.isFinite(n)&&new Date(n).toISOString().slice(0,10)===v?n:null;
}
export function timewaxRange(start,end){
  const a=epochDay(start),b=epochDay(end);
  if(a===null||b===null||b<a||b-a>34*DAY)fail(422,'Timewax için en fazla 35 günlük geçerli dönem seçin.');
  return {start,end,timeMin:new Date(a-DAY).toISOString(),timeMax:new Date(b+2*DAY).toISOString()};
}
const fmt=new Intl.DateTimeFormat('en-GB',{timeZone:'Europe/Amsterdam',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'});
function local(n){const p=Object.fromEntries(fmt.formatToParts(n).map(x=>[x.type,x.value]));return {date:p.year+'-'+p.month+'-'+p.day,time:p.hour+':'+p.minute};}
function instant(v){
  if(typeof v!=='string'||!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?(?:Z|[+-]\d\d:\d\d)$/.test(v))return null;
  const n=Date.parse(v);return Number.isFinite(n)?n:null;
}
export function planningEvent(e,rule,range){
  if(!e||e.status==='cancelled'||['private','confidential'].includes(e.visibility)||typeof e.summary!=='string'||!e.summary.startsWith(rule.titlePrefix))return null;
  const title=e.summary.slice(rule.titlePrefix.length).replace(/[\x00-\x1f\x7f]+/g,' ').trim().slice(0,200);
  if(!title)return null;
  let startDate,endDate,startTime=null,endTime=null,endAtDate,allDay=false;
  if(e.start?.date&&e.end?.date&&!e.start.dateTime&&!e.end.dateTime){
    const a=epochDay(e.start.date),b=epochDay(e.end.date);
    if(a===null||b===null||b<=a)return null;
    allDay=true;startDate=e.start.date;endDate=new Date(b-DAY).toISOString().slice(0,10);endAtDate=endDate;
  }else{
    const a=instant(e.start?.dateTime),b=instant(e.end?.dateTime);
    if(a===null||b===null||b<=a)return null;
    const first=local(a),last=local(b);
    startDate=first.date;startTime=first.time;endDate=local(b-1).date;endAtDate=last.date;endTime=last.time;
  }
  if(endDate<range.start||startDate>range.end)return null;
  return {title,startDate,endDate,endAtDate,startTime,endTime,allDay};
}
function providerError(){fail(503,'Timewax plan bağlantısı doğrulanamadı. Yönetici bağlantıyı kontrol etmeli.');}
async function providerJson(fetchImpl,url,options,limit){
  try{
    const res=await fetchImpl(url,{...options,signal:AbortSignal.timeout(10000),redirect:'error'});
    if(!res.ok||!res.body||Number(res.headers.get('content-length')||0)>limit)providerError();
    const reader=res.body.getReader(),chunks=[];let total=0;
    try{while(true){const {done,value}=await reader.read();if(done)break;total+=value.byteLength;
      if(total>limit){await reader.cancel();providerError();}chunks.push(Buffer.from(value));}
      return JSON.parse(Buffer.concat(chunks).toString('utf8'));
    }finally{reader.releaseLock();}
  }catch{providerError();}
}
export async function readTimewaxPlanning(c,userId,start,end,fetchImpl=globalThis.fetch){
  const range=timewaxRange(start,end),rule=mapping(c,userId);
  if(!rule||rule.pilot)fail(403,'Bu hesap için Google plan kaynağı açık değil.');
  const auth=await providerJson(fetchImpl,'https://oauth2.googleapis.com/token',{method:'POST',
    headers:{'content-type':'application/x-www-form-urlencoded'},body:new URLSearchParams({
    client_id:c.timewaxGoogleClientId,client_secret:c.timewaxGoogleClientSecret,refresh_token:c.timewaxGoogleRefreshToken,grant_type:'refresh_token'})},65536);
  if(auth.scope!==undefined&&auth.scope!==TIMEWAX_SCOPE)providerError();
  if(typeof auth.access_token!=='string'||!auth.access_token||auth.access_token.length>8192||String(auth.token_type).toLowerCase()!=='bearer')providerError();
  const result=[],seen=new Set();let pageToken='';
  for(let page=0;page<8;page++){
    const url=new URL('https://www.googleapis.com/calendar/v3/calendars/'+encodeURIComponent(rule.calendarId)+'/events');
    for(const [key,value] of Object.entries({timeMin:range.timeMin,timeMax:range.timeMax,timeZone:'Europe/Amsterdam',singleEvents:'true',showDeleted:'false',orderBy:'startTime',maxResults:'100',fields:'nextPageToken,items(id,summary,start,end,status,visibility)'}))url.searchParams.set(key,value);
    if(pageToken)url.searchParams.set('pageToken',pageToken);
    const data=await providerJson(fetchImpl,url,{method:'GET',headers:{authorization:'Bearer '+auth.access_token,accept:'application/json'}},512*1024);
    if(!Array.isArray(data.items)||data.items.length>100)providerError();
    for(const e of data.items){
      const record=planningEvent(e,rule,range);if(!record)continue;
      if(typeof e.id!=='string'||e.id.length<1||e.id.length>1024)providerError();
      if(seen.has(e.id))continue;
      seen.add(e.id);result.push(record);if(result.length>500)providerError();
    }
    if(!data.nextPageToken)return {source:'Timewax',start,end,events:result.sort((a,b)=>a.startDate.localeCompare(b.startDate)||String(a.startTime||'').localeCompare(String(b.startTime||''))||a.title.localeCompare(b.title)),fetchedAt:new Date().toISOString()};
    if(typeof data.nextPageToken!=='string'||data.nextPageToken.length>2048||data.nextPageToken===pageToken)providerError();
    pageToken=data.nextPageToken;
  }
  providerError();
}
