import test from 'node:test';
import assert from 'node:assert/strict';
import {once} from 'node:events';
import {createHash} from 'node:crypto';
import {parseObservationReaderConfig,OBSERVATION_READER_PATH,OBSERVATION_STAGING_URL} from '../src/timewax-observation-reader.mjs';
import {mappedObservationScope} from '../src/timewax-observation-store.mjs';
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
