const assert=require('node:assert/strict');
const {createHash}=require('node:crypto');
const {PREVIEW_ORIGIN,buildPreview,sendPreview}=require('./transfer.js');
const now=Date.now(),date=new Date(now).toISOString(),key='twr_'+'b'.repeat(64);
const row={date:'2026-12-07',code:'E123456',title:'Synthetic site',people:[0,1]};
const view={sourceIndex:0,period:'7 dec. - 3 jan. 2027',observedAt:date,complete:false,rows:[row],uncoded:[{date:'2026-12-14',title:'Synthetic service',people:[0]}],skipped:1,ambiguous:0};
const state={sources:['ADM Synthetic A','ADM Synthetic B'],views:{0:view,1:{...view,sourceIndex:1,uncoded:[],skipped:0}}};
function receipt(payload){return {ok:true,mode:'preview-only',stored:false,complete:false,plans:payload.rows.length,personDays:payload.rows.length,bySource:payload.rows[0].people[0]===0?[1,0]:[0,1],sha256:createHash('sha256').update(JSON.stringify(payload.rows)).digest('hex'),receivedAt:date};}
(async()=>{
  const a=buildPreview(state,0,now),b=buildPreview(state,1,now);
  assert.deepEqual(a.rows,[{...row,people:[0]}]);assert.deepEqual(b.rows,[{...row,people:[1]}]);assert.equal(a.skipped,1);assert.equal(b.skipped,0);assert.equal(a.complete,false);assert.equal('uncoded' in a,false);
  assert.throws(()=>buildPreview(state,0,now+600001));
  assert.throws(()=>buildPreview({...state,views:{0:{...view,complete:true}}},0,now));
  assert.throws(()=>buildPreview({...state,views:{0:{...view,rows:[{...row,people:[1]}]}}},0,now));
  assert.throws(()=>buildPreview({...state,views:{0:{...view,ambiguous:1}}},0,now));
  assert.throws(()=>buildPreview({...state,views:{0:{...view,rows:[]}}},0,now));
  let calls=0;
  const mock=async(url,options)=>{calls++;assert.equal(url,PREVIEW_ORIGIN+'/api/timewax-reader/preview');assert.equal(options.credentials,'omit');assert.equal(options.redirect,'error');assert.equal(options.referrerPolicy,'no-referrer');assert.equal(options.headers.Authorization,'Bearer '+key);assert.equal(options.method,'POST');assert.deepEqual(JSON.parse(options.body),a);return Response.json(receipt(a));};
  assert.deepEqual(await sendPreview(a,key,mock),receipt(a));
  await assert.rejects(sendPreview(a,'wrong',mock));assert.equal(calls,1);
  for(const change of [{sha256:'c'.repeat(64)},{stored:true},{bySource:[0,1]},{complete:true},{personDays:2}])await assert.rejects(sendPreview(a,key,async()=>Response.json({...receipt(a),...change})));
  await assert.rejects(sendPreview(a,key,async()=>new Response('no',{status:403})));
  console.log('Transfer: exact staging host, source filtering, freshness, no credentials storage, no-write receipt/count/hash verification and denial tests passed (mock HTTP; not live).');
})().catch(e=>{console.error(e);process.exitCode=1;});
