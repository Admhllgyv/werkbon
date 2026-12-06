import test from 'node:test';
import assert from 'node:assert/strict';
import {periodBounds,encodeSnapshot,readPeriodSnapshot,signatureHash} from '../src/period-signatures.mjs';
const a={workDate:'2026-01-05',start:'07:00',end:'15:45',breakMinutes:45},b={...a,workDate:'2026-01-06'};
const base={workerId:'worker',workerName:'Test Worker',projectId:'project',projectCode:'CODE',projectName:'Site',projectCity:'City',startDate:'2026-01-05',endDate:'2026-01-07',workRows:[a,b]};
test('period range is inclusive, bounded and never future at signing',()=>{
  assert.deepEqual(periodBounds('2026-01-01','2026-01-31'),{startDate:'2026-01-01',endDate:'2026-01-31'});
  for(const [start,end] of [['2026-01-01','2026-02-01'],['2026-01-02','2026-01-01'],['2026-02-30','2026-03-01']])assert.throws(()=>periodBounds(start,end),{status:422});
  assert.throws(()=>periodBounds('2026-01-05','2026-01-07','2026-01-06'),{status:422});
});
test('canonical signed snapshot preserves duplicates and rejects outside or invalid hours',()=>{
  const json=encodeSnapshot(base);
  assert.equal(encodeSnapshot({...base,workRows:[b,a]}),json);
  assert.notEqual(encodeSnapshot({...base,workRows:[a,b,b]}),json);
  for(const workRows of [[],[{...a,workDate:'2026-01-04'}],[{...a,end:'06:00'}],[{...a,breakMinutes:525}]])
    assert.throws(()=>encodeSnapshot({...base,workRows}),{status:422});
  const row={snapshot_json:json,snapshot_sha256:signatureHash(json),user_id:'worker',project_id:'project',start_date:base.startDate,end_date:base.endDate,revision:1};
  assert.deepEqual(readPeriodSnapshot(row),base);
  assert.throws(()=>readPeriodSnapshot({...row,project_id:'other'}),{status:422});
  assert.throws(()=>readPeriodSnapshot({...row,snapshot_json:json.replace('15:45','16:00')}),{status:422});
});
