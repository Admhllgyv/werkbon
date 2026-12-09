import test from 'node:test';
import assert from 'node:assert/strict';
import {normalizeObservation,classifyObservation,projectObservations} from '../src/timewax-observation.mjs';

const scope={userId:'a'.repeat(32),sourceHash:'b'.repeat(64)};
const other={...scope,userId:'c'.repeat(32)};
const remapped={...scope,sourceHash:'d'.repeat(64)};
const now=Date.parse('2026-01-05T12:05:00.000Z');
const first='2026-01-05',last='2026-01-11';
const base={version:1,complete:false,observedAt:'2026-01-05T12:00:00.000Z',start:first,end:last,
  ambiguous:0,skipped:1,rows:[{date:first,code:'E000001',title:'Synthetic A'},{date:'2026-01-06',code:'E000002',title:'Synthetic B'}],
  uncoded:[{date:'2026-01-07',title:'Synthetic service'}]};
const record=(overrides={},who=scope,at=now)=>normalizeObservation(who,{...base,...overrides},at);

test('canonical observation is stable and does not mutate input',()=>{
  const input={...base,rows:[...base.rows].reverse()};
  assert.deepEqual(normalizeObservation(scope,input,now),record());
  assert.equal(input.rows[0].code,'E000002');
  assert.equal(record().observation.complete,false);
});
test('fresh boundary accepted; old or future samples rejected',()=>{
  record({observedAt:new Date(now-600000).toISOString()});
  record({observedAt:new Date(now+60000).toISOString()});
  assert.throws(()=>record({observedAt:new Date(now-600001).toISOString()}));
  assert.throws(()=>record({observedAt:new Date(now+60001).toISOString()}));
});
test('invalid range and real calendar dates rejected',()=>{
  for(const patch of [{start:'2026-02-30'},{end:'2026-02-09'},{end:'2026-01-04'},
    {rows:[{...base.rows[0],date:'2026-01-12'}]}])assert.throws(()=>record(patch));
});
test('unknown fields and actual-work data cannot be persisted in contract',()=>{
  for(const patch of [{complete:true},{ambiguous:1},{hours:8},{rows:[{...base.rows[0],hours:8}]},
    {rows:[{...base.rows[0],people:[0]}]},{uncoded:[{...base.uncoded[0],code:'E000003'}]}])
    assert.throws(()=>record(patch));
});
test('empty samples, malformed code, labels and duplicates rejected',()=>{
  for(const patch of [{rows:[],uncoded:[]},{rows:[{...base.rows[0],code:'NO CODE'}]},
    {rows:[{...base.rows[0],title:' spaced '}]},{rows:[{...base.rows[0],title:'line\nbreak'}]},
    {rows:[base.rows[0],base.rows[0]]},{uncoded:[base.uncoded[0],base.uncoded[0]]},
    {rows:[base.rows[0],{...base.rows[0],title:'Conflicting title'}]}])
    assert.throws(()=>record(patch));
});
test('uncoded-only sample accepted without an invented project code',()=>{
  const p=projectObservations(scope,[record({rows:[]})],first,last,now);
  assert.equal(p.events.length,1);
  assert.equal(p.events[0].code,null);
  assert.equal(p.events[0].title,'Synthetic service');
  assert.equal(p.complete,false);
});
test('duplicate, newer, older and conflicting same-time decisions',()=>{
  const a=record(),b=record({observedAt:'2026-01-05T12:01:00.000Z'});
  assert.equal(classifyObservation(scope,null,a,now),'insert');
  assert.equal(classifyObservation(scope,a,record(),now),'duplicate');
  assert.equal(classifyObservation(scope,a,b,now),'insert');
  assert.equal(classifyObservation(scope,b,a,now),'older');
  assert.throws(()=>classifyObservation(scope,a,record({rows:[base.rows[0]]}),now));
});
test('different account or remapped source cannot be mixed',()=>{
  for(const who of [other,remapped]){
    const bad=record({},who);
    assert.throws(()=>classifyObservation(scope,null,bad,now));
    assert.throws(()=>projectObservations(scope,[record(),bad],first,last,now));
  }
});
test('missing plans retained and explicitly marked not seen',()=>{
  const a=record(),b=record({observedAt:'2026-01-05T12:01:00.000Z',rows:[base.rows[0]],uncoded:[]});
  const p=projectObservations(scope,[b,a],first,last,now);
  assert.equal(p.events.length,3);
  assert.deepEqual(p.events.map(r=>r.notSeenInLatest),[false,true,true]);
  assert.equal(p.fetchedAt,b.observation.observedAt);
  assert.equal(p.complete,false);
});
test('newer title replaces display only; original history immutable',()=>{
  const a=record(),b=record({observedAt:'2026-01-05T12:01:00.000Z',rows:[{...base.rows[0],title:'Updated'}]});
  const p=projectObservations(scope,[a,b],first,last,now);
  assert.equal(p.events[0].title,'Updated');
  assert.equal(a.observation.rows[0].title,'Synthetic A');
});
test('unrelated observed period does not mark older days missing',()=>{
  const b=record({observedAt:'2026-01-05T12:01:00.000Z',start:'2026-01-12',end:'2026-01-18',
    rows:[{...base.rows[0],date:'2026-01-12'}],uncoded:[]});
  const p=projectObservations(scope,[record(),b],first,last,now);
  assert.equal(p.events[0].notSeenInLatest,false);
  assert.equal(p.fetchedAt,base.observedAt);
});
test('unknown coverage not represented as a confirmed empty day',()=>{
  const p=projectObservations(scope,[record()],first,'2026-01-12',now);
  assert.equal(p.days[0].status,'partial');
  assert.equal(p.days[7].status,'unknown');
  assert.equal(p.days[7].lastObservedAt,null);
  const empty=projectObservations(scope,[],first,last,now);
  assert.equal(empty.fetchedAt,null);
  assert.equal(empty.complete,false);
  assert.equal(empty.days.every(d=>d.status==='unknown'),true);
});
test('stale status uses last observation and last sighting separately',()=>{
  const a=record(),b=record({observedAt:'2026-01-05T12:14:00.000Z',rows:[base.rows[0]],uncoded:[]},scope,now+600000);
  const p=projectObservations(scope,[a,b],first,last,now+660001);
  assert.equal(p.days[0].status,'partial');
  assert.equal(p.events[0].stale,false);
  assert.equal(p.events[1].stale,true);
  assert.equal(p.events[1].notSeenInLatest,true);
  assert.equal(projectObservations(scope,[a],first,last,now+600001).days[0].status,'stale');
});
test('exact repeated history deduped and conflicting same-time history rejected',()=>{
  const a=record();
  assert.deepEqual(projectObservations(scope,[a,a],first,last,now),projectObservations(scope,[a],first,last,now));
  assert.throws(()=>projectObservations(scope,[a,record({rows:[base.rows[0]]})],first,last,now));
});
test('projected events have no planned or actual hours and no employee identity',()=>{
  const p=projectObservations(scope,[record()],first,last,now);
  assert.deepEqual(Object.keys(p.events[0]).sort(),['code','date','lastSeenAt','notSeenInLatest','stale','title']);
});
