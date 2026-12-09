const test=require('node:test');
const assert=require('node:assert/strict');
const {createHash}=require('node:crypto');
const {OBSERVATION_ORIGIN,parseObservationPeriod,buildObservation,confirmLiveObservation,validateObservationKey,sendObservation}=require('./observation-transfer.js');
const sources=['ADM Synthetic A','ADM Synthetic B'];
const period='7 dec. - 3 jan. 2027',key=JSON.stringify(['Agenda - '+sources[0],period]);
const at='2026-12-09T12:00:00.000Z',now=Date.parse(at)+1000;
const row={date:'2026-12-07',code:'E123456',title:'Synthetic site',people:[0,1]};
const uncoded={date:'2026-12-14',title:'Synthetic service',people:[0]};
const view={sourceIndex:0,period,observedAt:at,complete:false,ambiguous:0,skipped:9,rows:[row],uncoded:[uncoded]};
const state={running:false,pending:null,tabId:1,sourceIndex:0,period,scopeKey:key,readAt:at,checkedAt:at,sources,views:{0:view}};
const live={ok:true,scope:{sourceIndex:0,period,key,safe:true,epoch:123},complete:false,ambiguous:0,
  rows:[{...row,people:[1],code:'E999999'},row],uncoded:[uncoded,{...uncoded,people:[1],title:'Unrelated'}]};
const payload=()=>buildObservation(state,sources,now);
test('strict header dates include Dutch months, cross-year and leap-day boundaries',()=>{
  assert.deepEqual(parseObservationPeriod(period),{start:'2026-12-07',end:'2027-01-03'});
  assert.deepEqual(parseObservationPeriod('7 dec. 2026 – 3 jan.'),{start:'2026-12-07',end:'2027-01-03'});
  assert.deepEqual(parseObservationPeriod('1 mrt. - 31 maart 2026'),{start:'2026-03-01',end:'2026-03-31'});
  assert.deepEqual(parseObservationPeriod('29 feb. - 1 mrt. 2028'),{start:'2028-02-29',end:'2028-03-01'});
  for(const invalid of ['7 dec. - 3 jan.','29 feb. - 1 mrt. 2027','1 foo - 2 jan. 2027','1 jan. - 5 feb. 2027','7 dec. 2027 - 3 jan. 2027','2026-12-07','1 jan. 2026 - 1 jan. 2027'])
    assert.throws(()=>parseObservationPeriod(invalid),invalid);
});
test('canonical observation is selected-source only, retains uncoded rows and carries no hours or other identity',()=>{
  const p=payload();
  assert.deepEqual(p,{source:sources[0],observation:{version:1,complete:false,observedAt:at,start:'2026-12-07',end:'2027-01-03',ambiguous:0,skipped:1,
    rows:[{date:row.date,code:row.code,title:row.title}],uncoded:[{date:uncoded.date,title:uncoded.title}]}});
  assert.deepEqual(confirmLiveObservation(p,sources,0,live,now),p);
});
test('fresh live view must be identical to the reviewed local observation',()=>{
  const p=payload();
  for(const patch of [{scope:{...live.scope,sourceIndex:1}},{scope:{...live.scope,key:'other'}},
    {scope:{...live.scope,period:'8 dec. - 3 jan. 2027'}},{scope:{...live.scope,safe:false}},{scope:null},
    {rows:[{...row,title:'Changed'}]},{rows:[]},{ambiguous:1},{complete:true},{ok:false}])
    assert.throws(()=>confirmLiveObservation(p,sources,0,{...live,...patch},now));
  assert.throws(()=>confirmLiveObservation(p,sources,0,live,Date.parse(at)+600001));
});
test('reject stale, active monitoring, failed read, wrong source, missing period or corrupt local rows',()=>{
  for(const patch of [{running:true},{pending:{}},{checkedAt:'different'},{sourceIndex:1},{scopeKey:null},
    {views:{0:{...view,rows:[{...row,people:[1]}]}}},{views:{0:{...view,rows:[{...row,date:'2027-01-04'}]}}},
    {views:{0:{...view,rows:[row,row]}}},{views:{0:{...view,uncoded:[{...uncoded,code:'E123456'}]}}}])
    assert.throws(()=>buildObservation({...state,...patch},sources,now));
  assert.throws(()=>buildObservation(state,[sources[0],'ADM Other'],now));
  assert.throws(()=>buildObservation(state,sources,Date.parse(at)+600001));
  assert.throws(()=>buildObservation(state,sources,Date.parse(at)-60001));
  assert.throws(()=>buildObservation({...state,sources:['ADM A - B','ADM A – B']},['ADM A - B','ADM A – B'],now));
});
test('uncoded-only selected observation is valid',()=>{
  const p=buildObservation({...state,views:{0:{...view,rows:[]}}},sources,now);
  assert.equal(p.observation.rows.length,0);assert.equal(p.observation.uncoded.length,1);
});
test('explicit separate token, exact staging URL and independently verified receipt',async()=>{
  const p=payload(),token='two_'+'a'.repeat(64),hash=createHash('sha256').update(JSON.stringify(p)).digest('hex');
  const receipt={ok:true,mode:'staging-observation',complete:false,stored:true,duplicate:false,observedAt:at,sha256:'c'.repeat(64),
    observationSha256:hash,coded:1,uncoded:1};
  let calls=0;
  const fetcher=async(url,options)=>{
    calls++;assert.equal(url,OBSERVATION_ORIGIN+'/api/timewax-reader/observation');
    assert.equal(options.headers.Authorization,'Bearer '+token);assert.equal(options.method,'POST');
    assert.equal(options.credentials,'omit');assert.equal(options.redirect,'error');assert.equal(options.cache,'no-store');
    assert.equal(options.referrerPolicy,'no-referrer');assert.deepEqual(JSON.parse(options.body),p);
    return Response.json(receipt);
  };
  assert.deepEqual(await sendObservation(p,token,fetcher),receipt);
  await assert.rejects(sendObservation(p,'twr_'+'a'.repeat(64),fetcher));assert.equal(calls,1);
  assert.throws(()=>validateObservationKey('wrong'));
  for(const patch of [{stored:false},{duplicate:true},{complete:true},{mode:'preview-only'},{observedAt:'wrong'},
    {coded:2},{uncoded:0},{sha256:'bad'},{observationSha256:'d'.repeat(64)}])
    await assert.rejects(sendObservation(p,token,async()=>Response.json({...receipt,...patch})));
  assert.equal((await sendObservation(p,token,async()=>Response.json({...receipt,stored:false,duplicate:true}))).duplicate,true);
  await assert.rejects(sendObservation(p,token,async()=>new Response('no',{status:403})));
  await assert.rejects(sendObservation(p,token,async()=>{throw Error('network');}));
});
