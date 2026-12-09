// An isolated, disabled-by-default transfer acceptance endpoint.
// A visible browser observation is NOT a complete or manager-reviewed plan.
// No database writes, external provider requests, cookie sessions or plan changes.
import {createHash,timingSafeEqual} from 'node:crypto';
import {body,fail,validDate} from './api-support.mjs';
import {timewaxPilotActive,pilotSourceHash} from './timewax-pilot.mjs';
export const READER_PREVIEW_PATH='/api/timewax-reader/preview';
const HASH=/^[a-f0-9]{64}$/,ID=/^[a-f0-9]{32}$/,ORIGIN=/^chrome-extension:\/\/[a-p]{32}$/;
const DAY=86400000;
function validMappings(rows){
  return Array.isArray(rows)&&rows.length===2&&rows.every(r=>r&&typeof r==='object'&&
    Object.keys(r).sort().join(',')==='source,userId'&&typeof r.source==='string'&&
    r.source===r.source.trim()&&/^ADM\s/i.test(r.source)&&r.source.length<=100&&
    !/[\x00-\x1f\x7f]/.test(r.source)&&typeof r.userId==='string'&&ID.test(r.userId))&&
    new Set(rows.map(r=>r.source.toLowerCase())).size===2&&new Set(rows.map(r=>r.userId)).size===2;
}
export function parseReaderPreviewConfig(env){
  const enabled=env.ADM_TIMEWAX_READER_PREVIEW_ENABLED||'0';
  if(!['0','1'].includes(enabled))throw Error('Timewax aktarim testi ayari 0 veya 1 olmali.');
  let mappings=[];
  try{if(env.ADM_TIMEWAX_READER_PREVIEW_MAPPINGS)mappings=JSON.parse(env.ADM_TIMEWAX_READER_PREVIEW_MAPPINGS);}
  catch{throw Error('Timewax aktarim testi eslesmesi gecersiz.');}
  const settings={enabled:enabled==='1',origin:env.ADM_TIMEWAX_READER_PREVIEW_ORIGIN||'',
    tokenHash:env.ADM_TIMEWAX_READER_PREVIEW_TOKEN_SHA256||'',mappings};
  if((settings.enabled||settings.origin)&&!ORIGIN.test(settings.origin)||
     (settings.enabled||settings.tokenHash)&&!HASH.test(settings.tokenHash)||
     (settings.enabled||env.ADM_TIMEWAX_READER_PREVIEW_MAPPINGS)&&!validMappings(mappings))
    throw Error('Timewax aktarim testi ayarlari eksik veya gecersiz.');
  if(settings.enabled&&!String(env.ADM_PUBLIC_URL||'').startsWith('https://'))
    throw Error('Timewax aktarim testi yalniz HTTPS ortaminda acilabilir.');
  return settings;
}
function enabledSettings(config){
  const s=config.timewaxReaderPreview;
  if(s?.enabled!==true||!timewaxPilotActive(config)||!ORIGIN.test(s.origin||'')||
    !HASH.test(s.tokenHash||'')||!validMappings(s.mappings))
    fail(404,'Timewax aktarim testi kapali.');
  if(!s.mappings.every(m=>config.timewaxPilotWorkers.includes(m.userId)))
    fail(403,'Timewax aktarim kapsami dogrulanamadi.');
  return s;
}
export function previewOrigin(req,res,config){
  const s=enabledSettings(config);
  if(req.headers.origin!==s.origin)fail(403,'Aktarim testi kaynagi izinli degil.');
  res.set('Access-Control-Allow-Origin',s.origin);
  res.vary('Origin');
  return s;
}
export function authorizePreview(req,res,config){
  const s=previewOrigin(req,res,config);
  // A separate high-entropy preview-only token, never an APK login token.
  // Cookies are not accepted even if the request has a valid preview token.
  const header=req.headers.authorization;
  if(req.headers.cookie||typeof header!=='string'||!/^Bearer twr_[a-f0-9]{64}$/.test(header))
    fail(401,'Aktarim testi anahtari gerekli.');
  const digest=createHash('sha256').update(header.slice(7)).digest();
  if(!timingSafeEqual(digest,Buffer.from(s.tokenHash,'hex')))fail(401,'Aktarim testi anahtari gecersiz.');
  return s;
}
const previewSchema={
  version:{type:'integer',min:1,max:1},complete:{type:'boolean'},
  observedAt:{type:'string',min:24,max:24},
  sources:{type:'array',max:2,items:{type:'string',min:1,max:100}},
  ambiguous:{type:'integer',min:0,max:0},skipped:{type:'integer',min:0,max:1000},
  rows:{type:'array',max:200,items:{type:'object',schema:{
    date:{type:'string',min:10,max:10},code:{type:'string',min:7,max:7},
    title:{type:'string',min:1,max:160},people:{type:'array',max:2,items:{type:'integer',min:0,max:1}}
  }}}
};
export async function inspectReaderPreview(db,settings,input,now=new Date()){
  const p=body(input,previewSchema);
  if(p.complete!==false||p.rows.length===0||p.sources.length!==2||
    !p.sources.every((source,i)=>source===settings.mappings[i].source))
    fail(422,'Yalniz eslesmesi belirli, bos olmayan gorunen plan ornegi kabul edilir.');
  const at=Date.parse(p.observedAt);
  if(!Number.isFinite(at)||new Date(at).toISOString()!==p.observedAt||now.getTime()-at>10*60000||at-now.getTime()>60000)
    fail(422,'Aktarim ornegi eski veya tarih gecersiz.');
  const seen=new Set(),counts=[0,0],dates=[];
  const normalized=p.rows.map(row=>{
    validDate(row.date);dates.push(Date.parse(row.date+'T00:00:00Z'));
    const key=row.date+'|'+row.code;
    if(!/^[A-Z][0-9]{6}$/.test(row.code)||!row.title.trim()||row.title!==row.title.trim()||
      /[\x00-\x1f\x7f]/.test(row.title)||seen.has(key)||row.people.length===0||
      new Set(row.people).size!==row.people.length)fail(422,'Aktarim satiri gecersiz veya tekrarlı.');
    seen.add(key);
    const people=[...row.people].sort((a,b)=>a-b);
    for(const i of people)counts[i]++;
    return {date:row.date,code:row.code,title:row.title,people};
  }).sort((a,b)=>a.date.localeCompare(b.date)||a.code.localeCompare(b.code));
  if(Math.max(...dates)-Math.min(...dates)>34*DAY)fail(422,'Aktarim ornegi en fazla 35 gun olabilir.');
  // The token grants no user or work access. Both exact configured accounts
  // must still have their manager-approved browser-pilot grants.
  for(const m of settings.mappings){
    const row=await db.one("SELECT u.active,u.role,t.source_hash FROM users u LEFT JOIN timewax_access t ON t.user_id=u.id WHERE u.id=?",[m.userId]);
    if(!row||Number(row.active)!==1||!['admin','employee'].includes(row.role)||row.source_hash!==pilotSourceHash(m.userId))
      fail(403,'Aktarim icin Timewax calisan izni dogrulanamadi.');
  }
  // Digest only the canonical observation. No returned employee IDs, provider
  // labels, project names, credentials or other person's data.
  const sha256=createHash('sha256').update(JSON.stringify(normalized)).digest('hex');
  return {ok:true,mode:'preview-only',stored:false,complete:false,plans:normalized.length,
    personDays:counts[0]+counts[1],bySource:counts,sha256,receivedAt:now.toISOString()};
}
