// Manual staging-only observation ingestion. No provider requests, cookie
// sessions, work-ledger writes or preview-token write privileges.
import {createHash,timingSafeEqual} from 'node:crypto';
import {fail} from './api-support.mjs';
import {timewaxPilotActive} from './timewax-pilot.mjs';
import {normalizeObservation} from './timewax-observation.mjs';
import {mappedObservationScope,saveMappedObservation,readMappedObservations} from './timewax-observation-store.mjs';

export const OBSERVATION_READER_PATH='/api/timewax-reader/observation';
export const OBSERVATION_STAGING_URL='https://timewax-test.admtechnics.be';
const ID=/^[a-f0-9]{32}$/, HASH=/^[a-f0-9]{64}$/, ORIGIN=/^chrome-extension:\/\/[a-p]{32}$/;
const DB=/^u[0-9]+_timewax_test$/;
function validRules(rows){
  return Array.isArray(rows)&&rows.length>=1&&rows.length<=2&&rows.every(m=>m&&
    typeof m==='object'&&Object.keys(m).sort().join(',')==='source,tokenHash,userId'&&
    typeof m.userId==='string'&&ID.test(m.userId)&&typeof m.tokenHash==='string'&&HASH.test(m.tokenHash)&&
    typeof m.source==='string'&&m.source===m.source.trim()&&/^ADM\s/i.test(m.source)&&
    m.source.length<=100&&!/[\x00-\x1f\x7f]/.test(m.source))&&
    new Set(rows.map(m=>m.source.toLowerCase())).size===rows.length&&
    new Set(rows.map(m=>m.userId)).size===rows.length&&new Set(rows.map(m=>m.tokenHash)).size===rows.length;
}
function validSettings(s,c){
  return !!s&&s.enabled===true&&c.publicUrl===OBSERVATION_STAGING_URL&&
    !c.dbUrl&&DB.test(s.testDbName||'')&&c.dbName===s.testDbName&&
    ORIGIN.test(s.origin||'')&&timewaxPilotActive(c)&&validRules(s.mappings)&&
    s.mappings.every(m=>c.timewaxPilotWorkers.includes(m.userId)&&
      m.tokenHash!==c.timewaxReaderPreview?.tokenHash&&
      c.timewaxReaderPreview?.mappings?.some(p=>p.userId===m.userId&&p.source===m.source));
}
export function parseObservationReaderConfig(env,config){
  const flag=env.ADM_TIMEWAX_OBSERVATION_READER_ENABLED||'0';
  if(!['0','1'].includes(flag))throw Error('Timewax gözlem kaydı ayarı 0 veya 1 olmalı.');
  if(flag==='0')return {enabled:false};
  let mappings;
  try{mappings=JSON.parse(env.ADM_TIMEWAX_OBSERVATION_READER_MAPPINGS||'[]');}
  catch{throw Error('Timewax gözlem kayıt eşleştirmesi geçersiz.');}
  const settings={enabled:true,origin:env.ADM_TIMEWAX_OBSERVATION_READER_ORIGIN||'',
    testDbName:env.ADM_TIMEWAX_OBSERVATION_TEST_DB_NAME||'',mappings};
  if(!validSettings(settings,config))throw Error('Timewax gözlem kaydı yalnız ayrı HTTPS test ortamında, ayrı anahtar ve doğrulanmış kaynakla açılabilir.');
  return settings;
}
// Discovery does not grant access. Every read rechecks the actual staging DB,
// exact source, session and active pilot grant inside the domain transaction.
export function observationMappedIds(config){
  const settings=config.timewaxObservationReader;
  return validSettings(settings,config)?settings.mappings.map(m=>m.userId):[];
}
export function observationOrigin(req,res,config){
  const s=config.timewaxObservationReader;
  if(!validSettings(s,config))fail(404,'Timewax gözlem kaydı kapalı.');
  if(req.headers.origin!==s.origin)fail(403,'Gözlem kaynağı izinli değil.');
  res.set('Access-Control-Allow-Origin',s.origin);
  res.vary('Origin');
  return s;
}
export function authorizeObservationReader(req,res,config){
  const s=observationOrigin(req,res,config),header=req.headers.authorization;
  if(req.headers.cookie||typeof header!=='string'||!/^Bearer two_[a-f0-9]{64}$/.test(header))
    fail(401,'Ayrı gözlem kayıt anahtarı gerekli.');
  const digest=createHash('sha256').update(header.slice(7)).digest();
  let selected=null;
  for(const m of s.mappings)if(timingSafeEqual(digest,Buffer.from(m.tokenHash,'hex')))selected=m;
  if(!selected)fail(401,'Gözlem kayıt anahtarı geçersiz.');
  // The account and scope originate from server configuration, not the body.
  return {mapping:{userId:selected.userId,source:selected.source},testDbName:s.testDbName};
}
export async function ingestReaderObservation(db,authorization,input,now=Date.now()){
  const {mapping,testDbName}=authorization;
  if(!input||typeof input!=='object'||Array.isArray(input)||
    Object.keys(input).sort().join(',')!=='observation,source'||input.source!==mapping.source)
    fail(422,'Gözlem seçili kaynakla birebir eşleşmeli.');
  // The server can validate a declared date range and row shapes, but cannot
  // independently prove completeness of the browser DOM. Always partial.
  let normalized;
  try{normalized=normalizeObservation(mappedObservationScope(mapping),input.observation,now).observation;}
  catch{fail(422,'Gözlem dönemi, satırları veya güncelliği geçersiz.');}
  const result=await saveMappedObservation(db,mapping,testDbName,normalized,now);
  // Separate client-checkable digest. The internal scoped row hash remains
  // independent, with no account identifier exposed by this receipt.
  const observationSha256=createHash('sha256').update(JSON.stringify({source:mapping.source,observation:normalized})).digest('hex');
  return {ok:true,mode:'staging-observation',complete:false,...result,observationSha256,coded:normalized.rows.length,uncoded:normalized.uncoded.length};
}

// Session-authenticated read access is independent of the recording token.
// Do not expose source labels, account hashes or key configuration in replies.
export async function readReaderObservation(c,config,viewer,id,start,end,now=Date.now()){
  const s=config.timewaxObservationReader;
  if(!validSettings(s,config))fail(404,'Timewax gözlem gösterimi kapalı.');
  if(typeof id!=='string'||!ID.test(id))fail(422,'Timewax hesabı geçersiz.');
  const selected=s.mappings.find(m=>m.userId===id);
  if(!selected)fail(403,'Bu hesap için Timewax gözlem erişimi açık değil.');
  return readMappedObservations(c,{userId:selected.userId,source:selected.source},s.testDbName,viewer,start,end,now);
}
