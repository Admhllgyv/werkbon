// Internal persistence adapter only. No HTTP endpoint or browser credential
// accepts this contract yet. The future caller must derive scope from an
// authorized, exact source mapping; never accept it from a client body.
import {createHash} from 'node:crypto';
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
async function lockAndAuthorize(c,scope){
  if(!await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE"))
    throw Error('Timewax kayıt kilidi yok.');
  const [id,hash]=scopeArgs(scope);
  const user=await c.one('SELECT active,role FROM users WHERE id=? FOR UPDATE',[id]);
  const grant=await c.one('SELECT source_hash FROM timewax_access WHERE user_id=? FOR UPDATE',[id]);
  if(!user||Number(user.active)!==1||!['admin','employee'].includes(user.role)||grant?.source_hash!==hash)
    throw Error('Timewax gözlem erişimi doğrulanamadı.');
}
export async function saveObservation(db,scope,input,now=Date.now()){
  const row=encodeObservationRow(scope,input,now),next=decodeObservationRow(row);
  return db.transaction(async c=>{
    await lockAndAuthorize(c,scope);
    const args=scopeArgs(scope);
    const exact=await c.one('SELECT * FROM timewax_observations WHERE user_id=? AND source_hash=? AND observed_at=? FOR UPDATE',
      [...args,row.observed_at]);
    if(exact){
      const old=decodeObservationRow(exact);
      if(classifyObservation(scope,old,next,now)!=='duplicate')invalid();
      return {stored:false,duplicate:true,observedAt:row.observed_at,sha256:row.content_sha256};
    }
    const latest=await c.one('SELECT * FROM timewax_observations WHERE user_id=? AND source_hash=? ORDER BY observed_at DESC LIMIT 1 FOR UPDATE',args);
    if(classifyObservation(scope,latest?decodeObservationRow(latest):null,next,now)!=='insert')
      throw Error('Daha yeni Timewax gözlemi var; eski kayıt eklenmedi.');
    const count=await c.one('SELECT COUNT(*) AS n FROM timewax_observations WHERE user_id=? AND source_hash=?',args);
    if(!Number.isSafeInteger(Number(count?.n))||Number(count.n)<0||Number(count.n)>=MAX_OBSERVATIONS_PER_SCOPE)
      throw Error('Timewax gözlem geçmişi sınırda; kayıtlar korunuyor.');
    await c.execute('INSERT INTO timewax_observations(user_id,source_hash,observed_at,start_date,end_date,payload_json,content_sha256,received_at) VALUES(?,?,?,?,?,?,?,?)',
      [row.user_id,row.source_hash,row.observed_at,row.start_date,row.end_date,row.payload_json,row.content_sha256,row.received_at]);
    return {stored:true,duplicate:false,observedAt:row.observed_at,sha256:row.content_sha256};
  });
}
export async function readObservations(db,scope,start,end,now=Date.now()){
  // Validate request range before issuing SQL. Unknown is never a confirmed
  // empty plan. A bounded pilot refuses oversized history, not silent truncation.
  projectObservations(scope,[],start,end,now);
  return db.transaction(async c=>{
    await lockAndAuthorize(c,scope);
    const rows=await c.query('SELECT * FROM timewax_observations WHERE user_id=? AND source_hash=? AND start_date<=? AND end_date>=? ORDER BY observed_at LIMIT 501',
      [...scopeArgs(scope),end,start]);
    if(rows.length>MAX_OBSERVATION_HISTORY)
      throw Error('Timewax gözlem geçmişi sınırda; eksik plan gösterilmedi.');
    return projectObservations(scope,rows.map(decodeObservationRow),start,end,now);
  });
}
