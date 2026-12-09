import test from 'node:test';
import assert from 'node:assert/strict';
import {once} from 'node:events';
import {createHash} from 'node:crypto';
import {parseObservationReaderConfig,OBSERVATION_READER_PATH,OBSERVATION_STAGING_URL} from '../src/timewax-observation-reader.mjs';
import {mappedObservationScope,saveMappedObservation} from '../src/timewax-observation-store.mjs';
import {tokenHash} from '../src/auth.mjs';
import {pilotSourceHash} from '../src/timewax-pilot.mjs';
import {createApp} from '../src/app.mjs';
import {hasTestDb,testDatabase} from './helpers.mjs';
const hash=v=>createHash('sha256').update(v).digest('hex');
const origin='chrome-extension://'+'a'.repeat(32);
const keyA='two_'+'a'.repeat(64),keyB='two_'+'b'.repeat(64),previewKey='twr_'+'c'.repeat(64);
const sourceA='ADM Synthetic A',sourceB='ADM Synthetic B';
function setup(config,idA,idB){
  Object.assign(config,{publicUrl:OBSERVATION_STAGING_URL,dbUrl:'',timewaxEnabled:true,timewaxPilotEnabled:true,
    timewaxPilotWorkers:[idA,idB],timewaxReaderPreview:{enabled:true,origin,tokenHash:hash(previewKey),
      mappings:[{userId:idA,source:sourceA},{userId:idB,source:sourceB}]}});
  const env={ADM_TIMEWAX_OBSERVATION_READER_ENABLED:'1',ADM_TIMEWAX_OBSERVATION_READER_ORIGIN:origin,
    ADM_TIMEWAX_OBSERVATION_TEST_DB_NAME:config.dbName,ADM_TIMEWAX_OBSERVATION_READER_MAPPINGS:JSON.stringify([
      {source:sourceA,userId:idA,tokenHash:hash(keyA)},{source:sourceB,userId:idB,tokenHash:hash(keyB)}])};
  config.timewaxObservationReader=parseObservationReaderConfig(env,config);
  return env;
}
test('observation recording is off by default, staging-only and independently scoped',()=>{
  const c={dbName:'u123_timewax_test'},env=setup(c,'a'.repeat(32),'b'.repeat(32));
  assert.equal(parseObservationReaderConfig({},c).enabled,false);
  assert.equal(parseObservationReaderConfig(env,c).enabled,true);
  for(const changed of [{publicUrl:'https://example.test'},{dbName:'production'},{dbUrl:'mysql://example.test/db'},{timewaxPilotEnabled:false}])
    assert.throws(()=>parseObservationReaderConfig(env,{...c,...changed}));
  const rules=JSON.parse(env.ADM_TIMEWAX_OBSERVATION_READER_MAPPINGS);
  for(const patch of [{source:'ADM Different'},{tokenHash:hash(previewKey)},{tokenHash:hash(keyB)},{userId:'c'.repeat(32)}]){
    const raw=JSON.stringify([{...rules[0],...patch},rules[1]]);
    assert.throws(()=>parseObservationReaderConfig({...env,ADM_TIMEWAX_OBSERVATION_READER_MAPPINGS:raw},c));
  }
  assert.notEqual(mappedObservationScope({source:sourceA,userId:rules[0].userId}).sourceHash,pilotSourceHash(rules[0].userId));
  assert.notEqual(mappedObservationScope({source:sourceA,userId:rules[0].userId}).sourceHash,
    mappedObservationScope({source:'ADM Renamed',userId:rules[0].userId}).sourceHash);
});
test('staging endpoint accepts only a separate key and its exact active source, without changing reviewed grants',{skip:!hasTestDb},async t=>{
  const {db,config}=await testDatabase(t,{}, {observationStaging:true});
  const a=await db.createAdmin('owner','Synthetic owner','Synthetic-password-123!');
  const b='b'.repeat(32);
  await db.execute("INSERT INTO users(id,username,name,password_hash,role,created_at) VALUES(?,?,?,?,'employee',?)",
    [b,'synthetic-employee','Synthetic employee','synthetic-unused',new Date().toISOString()]);
  setup(config,a,b);
  for(const id of [a,b])await db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?)',[id,pilotSourceHash(id),new Date().toISOString()]);
  const server=createApp({db,config}).listen(0,'127.0.0.1');await once(server,'listening');
  t.after(()=>new Promise(resolve=>{server.closeAllConnections();server.close(resolve);}));
  const url='http://127.0.0.1:'+server.address().port+OBSERVATION_READER_PATH;
  const now=new Date().toISOString();
  const obs={version:1,complete:false,observedAt:now,start:'2026-01-05',end:'2026-01-11',
    ambiguous:0,skipped:0,rows:[{date:'2026-01-05',code:'E000001',title:'Synthetic site'}],
    uncoded:[{date:'2026-01-06',title:'Synthetic service'}]};
  const payload={source:sourceA,observation:obs};
  async function send(key=keyA,data=payload,extra={}){
    const res=await fetch(url,{method:'POST',headers:{Origin:origin,Authorization:'Bearer '+key,'Content-Type':'application/json',...extra},body:JSON.stringify(data)});
    return {status:res.status,data:await res.json(),headers:res.headers};
  }
  const opts=await fetch(url,{method:'OPTIONS',headers:{Origin:origin,'Access-Control-Request-Method':'POST','Access-Control-Request-Headers':'authorization,content-type'}});
  assert.equal(opts.status,204);assert.equal(opts.headers.get('access-control-allow-origin'),origin);
  assert.equal((await send(previewKey)).status,401);
  assert.equal((await send(keyB)).status,422);
  assert.equal((await send(keyA,payload,{Origin:'https://example.test'})).status,403);
  assert.equal((await send(keyA,payload,{Cookie:'session=synthetic'})).status,401);
  assert.equal((await send(keyA,{...payload,userId:b})).status,422);
  assert.equal((await send(keyA,{...payload,observation:{...obs,complete:true}})).status,422);
  assert.equal((await send(keyA,{...payload,observation:{...obs,rows:[{...obs.rows[0],hours:8}]}})).status,422);
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM timewax_observations')).n),0);
  const first=await send();assert.equal(first.status,200,JSON.stringify(first.data));
  assert.equal(first.data.stored,true);assert.equal(first.data.complete,false);
  assert.equal(first.data.observationSha256,hash(JSON.stringify({source:sourceA,observation:obs})));
  assert.equal(first.data.coded,1);assert.equal(first.data.uncoded,1);
  assert.equal(first.headers.get('access-control-allow-origin'),origin);
  const repeated=await send();assert.equal(repeated.data.duplicate,true);assert.equal(repeated.data.observationSha256,first.data.observationSha256);
  assert.equal((await send(keyA,{...payload,observation:{...obs,rows:[{...obs.rows[0],title:'Different'}]}})).status,409);
  assert.equal((await send(keyB,{source:sourceB,observation:obs})).status,200);
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM timewax_observations')).n),2);
  assert.equal((await db.one('SELECT source_hash FROM timewax_access WHERE user_id=?',[a])).source_hash,pilotSourceHash(a));
  await db.execute('DELETE FROM timewax_access WHERE user_id=?',[a]);
  assert.equal((await send()).status,403);
  const original=config.timewaxObservationReader;
  config.timewaxObservationReader={enabled:false};
  assert.equal((await send()).status,404);
  config.timewaxObservationReader=original;
  const actual=config.dbName;
  config.dbName='u999_timewax_test';original.testDbName=config.dbName;
  assert.equal((await send(keyB,{source:sourceB,observation:obs})).status,403);
  config.dbName=actual;original.testDbName=actual;
  for(const table of ['timewax_pilot_snapshots','entries','apk_work','projects','receipts'])
    assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM '+table)).n),0,table);
});

test('session-only staging planning read is scoped, partial, non-destructive and revocable',{skip:!hasTestDb},async t=>{
  const {db,config}=await testDatabase(t,{}, {observationStaging:true});
  const a=await db.createAdmin('owner','Synthetic owner','Synthetic-password-123!');
  const b='b'.repeat(32);
  await db.execute("INSERT INTO users(id,username,name,password_hash,role,created_at) VALUES(?,?,?,?,'employee',?)",
    [b,'synthetic-employee','Synthetic employee','synthetic-unused',new Date().toISOString()]);
  setup(config,a,b);
  const admin='synthetic-admin-session',employee='synthetic-employee-session';
  for(const [id,session] of [[a,admin],[b,employee]]){
    await db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?)',[id,pilotSourceHash(id),new Date().toISOString()]);
    await db.execute('INSERT INTO sessions(hash,user_id,expires_at) VALUES(?,?,?)',[tokenHash(session),id,new Date(Date.now()+3600000).toISOString()]);
  }
  const server=createApp({db,config}).listen(0,'127.0.0.1');await once(server,'listening');
  t.after(()=>new Promise(resolve=>{server.closeAllConnections();server.close(resolve);}));
  const base='http://127.0.0.1:'+server.address().port,range='start=2026-01-05&end=2026-01-11';
  const self='/api/timewax-observation?'+range,manager=id=>'/api/admin/timewax-observation?'+range+'&workerId='+id;
  async function get(path,token,headers={}){
    const res=await fetch(base+path,{headers:{...(token?{Authorization:'Bearer '+token}:{}),...headers}});
    return {status:res.status,data:await res.json(),headers:res.headers};
  }
  for(const token of [null,keyA,previewKey])assert.equal((await get(self,token)).status,401);
  assert.equal((await get(manager(a),employee)).status,403);
  assert.equal((await get(manager(b),null,{Cookie:'adm_session='+admin})).status,403);
  assert.equal((await get(self+'&workerId='+a,employee)).status,422);
  assert.equal((await get(self+'&source=ADM',employee)).status,422);
  assert.equal((await get('/api/timewax-observation?start=2026-02-31&end=2026-03-01',employee)).status,422);
  assert.equal((await get('/api/timewax-observation?start=2026-01-01&end=2026-03-01',employee)).status,422);
  const discovery=await get('/api/me',employee);
  assert.equal(discovery.status,200);assert.equal(discovery.data.settings.timewaxObservationAvailable,true);
  const accounts=(await get('/api/admin/timewax-access',admin)).data.accounts;
  assert.equal(accounts.filter(x=>[a,b].includes(x.id)).length,2);
  assert.ok(accounts.filter(x=>[a,b].includes(x.id)).every(x=>x.observationAvailable===true));
  const unknown=await get(self,employee);
  assert.equal(unknown.status,200);assert.equal(unknown.data.complete,false);
  assert.equal(unknown.data.fetchedAt,null);assert.deepEqual(unknown.data.events,[]);
  assert.ok(unknown.data.days.every(d=>d.status==='unknown'&&d.lastObservedAt===null));
  const now=Date.now(),old=now-20*60000;
  const sample=(at,title)=>({version:1,complete:false,observedAt:new Date(at).toISOString(),start:'2026-01-05',end:'2026-01-10',
    ambiguous:0,skipped:1,rows:[{date:'2026-01-05',code:'E000001',title}],
    uncoded:[{date:'2026-01-06',title:'Synthetic service'}]});
  const mappingA={userId:a,source:sourceA},mappingB={userId:b,source:sourceB};
  await saveMappedObservation(db,mappingA,config.dbName,sample(old,'Owner old'),old);
  await saveMappedObservation(db,mappingA,config.dbName,{...sample(now,'Owner current'),uncoded:[],skipped:0},now);
  await saveMappedObservation(db,mappingB,config.dbName,sample(now,'Employee current'),now);
  const before=await db.query('SELECT * FROM timewax_observations ORDER BY user_id,source_hash,observed_at');
  const own=await get(self,null,{Cookie:'adm_session='+employee});
  assert.equal(own.status,200);assert.equal(own.data.mode,'browser-observation');assert.equal(own.data.complete,false);
  assert.deepEqual(own.data.events.map(e=>e.title),['Employee current','Synthetic service']);
  assert.equal(own.data.events[1].code,null);assert.equal(own.data.days[6].status,'unknown');
  assert.match(own.headers.get('cache-control'),/no-store/);
  const adminOwn=await get(manager(a),admin);
  assert.equal(adminOwn.status,200);
  assert.deepEqual(adminOwn.data.events.map(e=>e.title),['Owner current','Synthetic service']);
  assert.equal(adminOwn.data.events[0].stale,false);
  assert.equal(adminOwn.data.events[1].stale,true);
  assert.equal(adminOwn.data.events[1].notSeenInLatest,true);
  assert.equal(adminOwn.data.days[0].status,'partial');
  assert.deepEqual((await get(manager(b),admin)).data,own.data);
  const serialized=JSON.stringify(own.data);
  for(const hidden of [a,b,sourceA,sourceB,hash(keyB),keyB,'Owner current','sourceHash','userId','hours'])
    assert.ok(!serialized.includes(hidden),'Unexpected scope or other account data');
  assert.deepEqual(await db.query('SELECT * FROM timewax_observations ORDER BY user_id,source_hash,observed_at'),before);
  // Config remap isolates prior observations even though the reviewed-pilot
  // grant hash remains unchanged; no old-source rows returned.
  config.timewaxReaderPreview.mappings[1].source='ADM Synthetic Remapped';
  config.timewaxObservationReader.mappings[1].source='ADM Synthetic Remapped';
  const remapped=await get(self,employee);
  assert.equal(remapped.status,200);assert.deepEqual(remapped.data.events,[]);
  assert.ok(remapped.data.days.every(d=>d.status==='unknown'));
  config.timewaxReaderPreview.mappings[1].source=sourceB;
  config.timewaxObservationReader.mappings[1].source=sourceB;
  await db.execute('DELETE FROM timewax_access WHERE user_id=?',[b]);
  assert.equal((await get(self,employee)).status,403);assert.equal((await get(manager(b),admin)).status,403);
  assert.equal((await get('/api/me',employee)).data.settings.timewaxObservationAvailable,false);
  assert.equal((await get('/api/admin/timewax-access',admin)).data.accounts.find(x=>x.id===b).observationAvailable,false);
  await db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?)',[b,pilotSourceHash(b),new Date().toISOString()]);
  await db.execute('UPDATE users SET active=0 WHERE id=?',[b]);
  assert.equal((await get(self,employee)).status,401);assert.equal((await get(manager(b),admin)).status,403);
  await db.execute('UPDATE users SET active=1 WHERE id=?',[b]);
  await db.execute('UPDATE sessions SET expires_at=? WHERE hash=?',['2000-01-01T00:00:00.000Z',tokenHash(employee)]);
  assert.equal((await get(self,employee)).status,401);
  const actual=config.dbName,settings=config.timewaxObservationReader;
  config.dbName='u999_timewax_test';settings.testDbName=config.dbName;
  assert.equal((await get(manager(a),admin)).status,403);
  config.dbName=actual;settings.testDbName=actual;config.timewaxObservationReader={enabled:false};
  assert.equal((await get(manager(a),admin)).status,404);
  assert.equal((await get('/api/me',admin)).data.settings.timewaxObservationAvailable,false);
  assert.deepEqual(await db.query('SELECT * FROM timewax_observations ORDER BY user_id,source_hash,observed_at'),before);
  for(const table of ['timewax_pilot_snapshots','entries','apk_work','projects','receipts'])
    assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM '+table)).n),0,table);
});
