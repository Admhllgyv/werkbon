// Internal persistence adapter. The staging reader uses a separate mapped
// entrypoint; legacy reviewed-pilot grants are not overwritten.
import {createHash} from 'node:crypto';
import {pilotSourceHash} from './timewax-pilot.mjs';
import {normalizeObservation,classifyObservation,projectObservations} from './timewax-observation.mjs';

export const MAX_OBSERVATION_HISTORY=500;
export const MAX_OBSERVATIONS_PER_SCOPE=5000;
const MAX_PAYLOAD_BYTES=160000;
const ID=/^[a-f0-9]{32}$/, HASH=/^[a-f0-9]{64}$/;
function invalid(){throw Error('Timewax gözlem kaydı geçersiz.');}
function isoTime(value){
  if(typeof value!=='string'||value.length!==24)invalid();
  const t=Date.parse(value);
  if(!Number.isFinite(t)||new Date(t).toISOString()!==value)invalid();
  return t;
}
const digest=record=>createHash('sha256').update(JSON.stringify(record)).digest('hex');
const bytes=text=>Buffer.byteLength(text,'utf8');
function scopeArgs(scope){
  if(!scope||typeof scope.userId!=='string'||!ID.test(scope.userId)||
      typeof scope.sourceHash!=='string'||!HASH.test(scope.sourceHash)||
      Object.keys(scope).sort().join(',')!=='sourceHash,userId')invalid();
  return [scope.userId,scope.sourceHash];
}
export function encodeObservationRow(scope,input,now=Date.now()){
  const record=normalizeObservation(scope,input,now);
  const payload=JSON.stringify(record.observation);
  if(bytes(payload)>MAX_PAYLOAD_BYTES)invalid();
  return {user_id:record.scope.userId,source_hash:record.scope.sourceHash,
    observed_at:record.observation.observedAt,start_date:record.observation.start,end_date:record.observation.end,
    payload_json:payload,content_sha256:digest(record),received_at:new Date(now).toISOString()};
}
// Validate old rows relative to receipt time, not today's clock. This keeps
// expired observations verifiable during reads, backups and restoration.
export function decodeObservationRow(row){
  if(!row||typeof row.payload_json!=='string'||bytes(row.payload_json)>MAX_PAYLOAD_BYTES||
      typeof row.content_sha256!=='string'||!HASH.test(row.content_sha256))invalid();
  const scope={userId:row.user_id,sourceHash:row.source_hash};
  scopeArgs(scope);
  let input;
  try{input=JSON.parse(row.payload_json);}catch{invalid();}
  const record=normalizeObservation(scope,input,isoTime(row.received_at));
  if(record.observation.observedAt!==row.observed_at||record.observation.start!==row.start_date||
      record.observation.end!==row.end_date||JSON.stringify(record.observation)!==row.payload_json||
      digest(record)!==row.content_sha256)invalid();
  return record;
}
function denial(message,status=403){throw Object.assign(Error(message),{status});}
export function mappedObservationScope(mapping){
  if(!mapping||Object.keys(mapping).sort().join(',')!=='source,userId'||typeof mapping.userId!=='string'||!ID.test(mapping.userId)||
    typeof mapping.source!=='string'||mapping.source!==mapping.source.trim()||!/^ADM\s/i.test(mapping.source)||
    mapping.source.length>100||/[\x00-\x1f\x7f]/.test(mapping.source))invalid();
  return {userId:mapping.userId,sourceHash:createHash('sha256').update(JSON.stringify(['timewax-browser-observation-v1',mapping.userId,mapping.source])).digest('hex')};
}
async function lockAndAuthorize(c,scope,authorization={}){
  if(!await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE"))
    throw Error('Timewax kayıt kilidi yok.');
  const [id,hash]=scopeArgs(scope);
  if(authorization.testDbName){
    const actual=await c.one('SELECT DATABASE() AS name');
    if(!/^u[0-9]+_timewax_test$/.test(authorization.testDbName)||actual?.name!==authorization.testDbName)
      denial('Timewax gözlem erişimi yalnız ayrı test veritabanında kullanılabilir.');
  }
  const user=await c.one('SELECT active,role FROM users WHERE id=? FOR UPDATE',[id]);
  const grant=await c.one('SELECT source_hash FROM timewax_access WHERE user_id=? FOR UPDATE',[id]);
  if(!user||Number(user.active)!==1||!['admin','employee'].includes(user.role)||grant?.source_hash!==(authorization.grantHash||hash))
    denial('Timewax gözlem erişimi doğrulanamadı.');
  if(authorization.viewer&&authorization.viewer.id!==id&&
    !(authorization.viewer.role==='admin'&&user.role==='employee'))
    denial('Bu hesabın Timewax planını görüntüleme izni yok.');
}
export async function saveObservation(db,scope,input,now=Date.now()){
  return saveWithGrant(db,scope,input,now,{});
}
export async function saveMappedObservation(db,mapping,testDbName,input,now=Date.now()){
  const scope=mappedObservationScope(mapping);
  if(typeof testDbName!=='string'||!/^u[0-9]+_timewax_test$/.test(testDbName))denial('Test veritabanı doğrulanamadı.');
  return saveWithGrant(db,scope,input,now,{grantHash:pilotSourceHash(scope.userId),testDbName});
}
async function saveWithGrant(db,scope,input,now,authorization){
  const row=encodeObservationRow(scope,input,now),next=decodeObservationRow(row);
  return db.transaction(async c=>{
    await lockAndAuthorize(c,scope,authorization);
    const args=scopeArgs(scope);
    const exact=await c.one('SELECT * FROM timewax_observations WHERE user_id=? AND source_hash=? AND observed_at=? FOR UPDATE',
      [...args,row.observed_at]);
    if(exact){
      const old=decodeObservationRow(exact);
      if(old.observation.observedAt!==next.observation.observedAt)invalid();
      if(exact.content_sha256!==row.content_sha256)denial('Aynı zamanda farklı Timewax gözlemi var.',409);
      if(classifyObservation(scope,old,next,now)!=='duplicate')invalid();
      return {stored:false,duplicate:true,observedAt:row.observed_at,sha256:row.content_sha256};
    }
    const latest=await c.one('SELECT * FROM timewax_observations WHERE user_id=? AND source_hash=? ORDER BY observed_at DESC LIMIT 1 FOR UPDATE',args);
    if(classifyObservation(scope,latest?decodeObservationRow(latest):null,next,now)!=='insert')
      denial('Daha yeni Timewax gözlemi var; eski kayıt eklenmedi.',409);
    const count=await c.one('SELECT COUNT(*) AS n FROM timewax_observations WHERE user_id=? AND source_hash=?',args);
    if(!Number.isSafeInteger(Number(count?.n))||Number(count.n)<0||Number(count.n)>=MAX_OBSERVATIONS_PER_SCOPE)
      denial('Timewax gözlem geçmişi sınırda; kayıtlar korunuyor.',409);
    await c.execute('INSERT INTO timewax_observations(user_id,source_hash,observed_at,start_date,end_date,payload_json,content_sha256,received_at) VALUES(?,?,?,?,?,?,?,?)',
      [row.user_id,row.source_hash,row.observed_at,row.start_date,row.end_date,row.payload_json,row.content_sha256,row.received_at]);
    return {stored:true,duplicate:false,observedAt:row.observed_at,sha256:row.content_sha256};
  });
}
async function projectStoredObservations(c,scope,start,end,now){
  // A bounded pilot refuses oversized history, not silent truncation.
  const rows=await c.query('SELECT * FROM timewax_observations WHERE user_id=? AND source_hash=? AND start_date<=? AND end_date>=? ORDER BY observed_at LIMIT 501',
    [...scopeArgs(scope),end,start]);
  if(rows.length>MAX_OBSERVATION_HISTORY)
    throw Error('Timewax gözlem geçmişi sınırda; eksik plan gösterilmedi.');
  return projectObservations(scope,rows.map(decodeObservationRow),start,end,now);
}
export async function readObservations(db,scope,start,end,now=Date.now()){
  projectObservations(scope,[],start,end,now);
  return db.transaction(async c=>{
    await lockAndAuthorize(c,scope);
    return projectStoredObservations(c,scope,start,end,now);
  });
}
// Caller supplies its existing domain transaction and freshly authenticated
// viewer. No nested transaction, no external I/O, no writes. Recheck actual
// staging DB, active target, legacy pilot grant, and target role inside it.
export async function readMappedObservations(c,mapping,testDbName,viewer,start,end,now=Date.now()){
  const scope=mappedObservationScope(mapping);
  if(typeof testDbName!=='string'||!/^u[0-9]+_timewax_test$/.test(testDbName))
    denial('Test veritabanı doğrulanamadı.');
  if(!viewer||typeof viewer.id!=='string'||!ID.test(viewer.id)||!['admin','employee'].includes(viewer.role))
    denial('Timewax görüntüleme oturumu doğrulanamadı.');
  try{projectObservations(scope,[],start,end,now);}
  catch{denial('Timewax için en fazla 35 günlük geçerli dönem seçin.',422);}
  await lockAndAuthorize(c,scope,{grantHash:pilotSourceHash(scope.userId),testDbName,viewer});
  return projectStoredObservations(c,scope,start,end,now);
}
