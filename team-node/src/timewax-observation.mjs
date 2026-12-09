// Pure planning-observation contract. No database or network I/O.
// Authenticated scope is supplied by the future server adapter, never trusted
// from the request. A visible observation is not a reviewed weekly snapshot.
const DAY=86400000;
export const MAX_OBSERVATION_AGE_MS=10*60000;
export const OBSERVATION_STALE_MS=15*60000;
const FUTURE_SKEW=60000;
const ID=/^[a-f0-9]{32}$/;
const HASH=/^[a-f0-9]{64}$/;
const CODE=/^[A-Z][0-9]{6}$/;
function invalid(){throw new Error('Timewax gözlemi geçersiz.');}
function fields(value,names){
  if(!value||typeof value!=='object'||Array.isArray(value)||
     Object.keys(value).sort().join(',')!==names)invalid();
}
function clock(now){
  if(!Number.isFinite(now))invalid();
  return now;
}
function epoch(date){
  if(typeof date!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(date)||
      date<'2000-01-01'||date>'2100-12-31')invalid();
  const n=Date.parse(date+'T00:00:00Z');
  if(!Number.isFinite(n)||new Date(n).toISOString().slice(0,10)!==date)invalid();
  return n;
}
function range(start,end){
  const first=epoch(start),last=epoch(end);
  if(last<first||last-first>34*DAY)invalid();
  return {first,last};
}
function stamp(value){
  if(typeof value!=='string'||value.length!==24)invalid();
  const t=Date.parse(value);
  if(!Number.isFinite(t)||new Date(t).toISOString()!==value)invalid();
  return t;
}
function scopeOf(scope){
  fields(scope,'sourceHash,userId');
  if(typeof scope.userId!=='string'||!ID.test(scope.userId)||
      typeof scope.sourceHash!=='string'||!HASH.test(scope.sourceHash))invalid();
  return {userId:scope.userId,sourceHash:scope.sourceHash};
}
function titleOf(title){
  if(typeof title!=='string'||!title||title.length>160||
      title!==title.trim()||/[\x00-\x1f\x7f]/.test(title))invalid();
  return title;
}
function compare(a,b){return a<b?-1:a>b?1:0;}
function planKey(row){
  return JSON.stringify(row.code===null?['uncoded',row.date,row.title]:['coded',row.date,row.code]);
}
function payloadOf(input){
  fields(input,'ambiguous,complete,end,observedAt,rows,skipped,start,uncoded,version');
  if(input.version!==1||input.complete!==false||input.ambiguous!==0||
      !Number.isSafeInteger(input.skipped)||input.skipped<0||input.skipped>1000||
      !Array.isArray(input.rows)||!Array.isArray(input.uncoded)||
      input.rows.length+input.uncoded.length<1||input.rows.length+input.uncoded.length>200)invalid();
  const {first,last}=range(input.start,input.end);
  stamp(input.observedAt);
  const seen=new Set();
  function normalize(items,coded){
    return items.map(row=>{
      fields(row,coded?'code,date,title':'date,title');
      const d=epoch(row.date);
      if(d<first||d>last)invalid();
      if(coded&&(typeof row.code!=='string'||!CODE.test(row.code)))invalid();
      const title=titleOf(row.title);
      const key=planKey({date:row.date,code:coded?row.code:null,title});
      if(seen.has(key))invalid();
      seen.add(key);
      return coded?{date:row.date,code:row.code,title}:{date:row.date,title};
    }).sort((a,b)=>compare(a.date,b.date)||compare(coded?a.code:a.title,coded?b.code:b.title));
  }
  return {version:1,complete:false,observedAt:input.observedAt,start:input.start,end:input.end,
    ambiguous:0,skipped:input.skipped,rows:normalize(input.rows,true),uncoded:normalize(input.uncoded,false)};
}
function recordOf(scope,record,now){
  fields(record,'observation,scope');
  const expected=scopeOf(scope),actual=scopeOf(record.scope);
  if(expected.userId!==actual.userId||expected.sourceHash!==actual.sourceHash)
    throw new Error('Timewax gözlem kapsamı uyuşmuyor.');
  const observation=payloadOf(record.observation);
  if(stamp(observation.observedAt)-clock(now)>FUTURE_SKEW)invalid();
  return {scope:expected,observation};
}
// Normalize fresh input before any persistence. An empty or failed read is
// deliberately not accepted as a cancellation or an empty authoritative plan.
export function normalizeObservation(scope,input,now=Date.now()){
  const record=recordOf(scope,{scope,observation:input},now);
  if(now-stamp(record.observation.observedAt)>MAX_OBSERVATION_AGE_MS)
    throw new Error('Timewax gözlemi eski.');
  return record;
}
// Compare canonical records of the same authenticated scope. The DB adapter
// must make this check and the insert atomic; this pure function is not a lock.
// A future DB adapter can recognize a historical exact retry by canonical hash.
export function classifyObservation(scope,latest,incoming,now=Date.now()){
  const next=recordOf(scope,incoming,now);
  if(latest===null)return 'insert';
  const old=recordOf(scope,latest,now);
  const cmp=compare(next.observation.observedAt,old.observation.observedAt);
  if(cmp<0)return 'older';
  if(cmp>0)return 'insert';
  if(JSON.stringify(old)===JSON.stringify(next))return 'duplicate';
  throw new Error('Aynı zamanda farklı Timewax gözlemi var.');
}
// Project retained observations without deleting missing rows. Only pass
// records of the current authorized source; cross-account/source input fails
// closed. History selection, pagination, authorization and retention belong
// to the future database/API layer.
export function projectObservations(scope,records,start,end,now=Date.now()){
  const expected=scopeOf(scope),{first,last}=range(start,end);
  clock(now);
  if(!Array.isArray(records))invalid();
  const seenAt=new Map(),latestByDay=new Map(),plans=new Map();
  for(const record of records){
    const normalized=recordOf(expected,record,now),p=normalized.observation;
    const canonical=JSON.stringify(normalized);
    if(seenAt.has(p.observedAt)){
      if(seenAt.get(p.observedAt)!==canonical)throw new Error('Çelişkili Timewax gözlem geçmişi.');
      continue;
    }
    seenAt.set(p.observedAt,canonical);
    for(let d=Math.max(first,epoch(p.start));d<=Math.min(last,epoch(p.end));d+=DAY){
      const date=new Date(d).toISOString().slice(0,10);
      if(!latestByDay.has(date)||p.observedAt>latestByDay.get(date))latestByDay.set(date,p.observedAt);
    }
    for(const row of [...p.rows,...p.uncoded.map(r=>({...r,code:null}))]){
      if(row.date<start||row.date>end)continue;
      const key=planKey(row),old=plans.get(key);
      if(!old||p.observedAt>old.lastSeenAt)
        plans.set(key,{date:row.date,code:row.code,title:row.title,lastSeenAt:p.observedAt});
    }
  }
  const stale=at=>now-stamp(at)>OBSERVATION_STALE_MS;
  const events=[...plans.values()].map(row=>({...row,
    notSeenInLatest:latestByDay.get(row.date)>row.lastSeenAt,stale:stale(row.lastSeenAt)
  })).sort((a,b)=>compare(a.date,b.date)||compare(a.code||'',b.code||'')||compare(a.title,b.title));
  const days=[];
  for(let d=first;d<=last;d+=DAY){
    const date=new Date(d).toISOString().slice(0,10),lastObservedAt=latestByDay.get(date)||null;
    days.push({date,lastObservedAt,status:lastObservedAt?(stale(lastObservedAt)?'stale':'partial'):'unknown'});
  }
  const fetchedAt=[...latestByDay.values()].sort().at(-1)||null;
  return {source:'Timewax',mode:'browser-observation',complete:false,start,end,fetchedAt,days,events};
}
