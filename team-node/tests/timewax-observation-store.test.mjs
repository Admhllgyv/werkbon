import test from 'node:test';
import assert from 'node:assert/strict';
import {encodeObservationRow,decodeObservationRow,saveObservation,readObservations} from '../src/timewax-observation-store.mjs';
import {hasTestDb,testDatabase} from './helpers.mjs';
import {nowIso} from '../src/auth.mjs';
import {SCHEMA_VERSION} from '../src/schema.mjs';

const scope={userId:'a'.repeat(32),sourceHash:'b'.repeat(64)};
const now=Date.parse('2026-01-05T12:05:00.000Z');
const start='2026-01-05',end='2026-01-11';
const base={version:1,complete:false,start,end,observedAt:'2026-01-05T12:00:00.000Z',ambiguous:0,skipped:0,
  rows:[{date:start,code:'E000001',title:'Synthetic A'},{date:'2026-01-06',code:'E000002',title:'Synthetic B'}],
  uncoded:[{date:'2026-01-07',title:'Synthetic service'}]};
const newer={...base,observedAt:'2026-01-05T12:01:00.000Z',rows:[base.rows[0]],uncoded:[]};

test('stored observation canonical hash, scope and receipt-time validation',()=>{
  const row=encodeObservationRow(scope,base,now);
  assert.deepEqual(encodeObservationRow(scope,{...base,rows:[...base.rows].reverse()},now),row);
  assert.deepEqual(decodeObservationRow(row).observation,base);
  for(const patch of [{source_hash:'c'.repeat(64)},{user_id:'d'.repeat(32)},{content_sha256:'e'.repeat(64)},
    {start_date:'2026-01-04'},{end_date:'2026-01-12'},{observed_at:newer.observedAt},
    {received_at:'2026-01-05T12:11:00.000Z'},{payload_json:row.payload_json+' '}])
    assert.throws(()=>decodeObservationRow({...row,...patch}));
  assert.throws(()=>encodeObservationRow(scope,base,now+600000),/eski/);
});

async function fixture(t){
  const {db}=await testDatabase(t);
  const id=await db.createAdmin('observation-owner','Synthetic owner','Synthetic-observation-password-26');
  const own={...scope,userId:id};
  await db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?)',[id,own.sourceHash,nowIso()]);
  return {db,own};
}
const integ=(name,fn)=>test(name,{skip:!hasTestDb},fn);
integ('v30 additive migration leaves existing data and creates v31 table',async t=>{
  const {db,own}=await fixture(t);
  await db.execute('DROP TABLE timewax_observations');
  await db.execute('DELETE FROM schema_versions WHERE version>=31');
  await db.execute("INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(30,'2026-01-05T12:00:00.000Z')");
  await db.init();
  assert.equal(Number((await db.one('SELECT MAX(version) AS n FROM schema_versions')).n),SCHEMA_VERSION);
  assert.ok(await db.one('SELECT id FROM users WHERE id=?',[own.userId]));
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM timewax_observations')).n),0);
});
integ('parallel exact requests create one row, retained history stays read-only',async t=>{
  const {db,own}=await fixture(t);
  const results=await Promise.all([saveObservation(db,own,base,now),saveObservation(db,own,base,now)]);
  assert.equal(results.filter(r=>r.stored).length,1);
  assert.equal(results.filter(r=>r.duplicate).length,1);
  await saveObservation(db,own,newer,now);
  assert.equal((await saveObservation(db,own,base,now)).duplicate,true);
  await assert.rejects(saveObservation(db,own,{...base,observedAt:'2026-01-05T12:00:30.000Z'},now),/eski kayıt/);
  await assert.rejects(saveObservation(db,own,{...newer,rows:[base.rows[1]]},now),/farklı Timewax/);
  const p=await readObservations(db,own,start,end,now);
  assert.equal(p.events.length,3);assert.equal(p.complete,false);
  assert.deepEqual(p.events.map(r=>r.notSeenInLatest),[false,true,true]);
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM timewax_observations')).n),2);
  for(const table of ['timewax_pilot_snapshots','entries','apk_work','projects','receipts'])
    assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM '+table)).n),0,table);
});
integ('remap, revocation and inactive account deny old scope before reads or writes',async t=>{
  const {db,own}=await fixture(t);
  await saveObservation(db,own,base,now);
  const remapped={...own,sourceHash:'d'.repeat(64)};
  await assert.rejects(saveObservation(db,remapped,newer,now),/erişimi/);
  await db.execute('UPDATE timewax_access SET source_hash=? WHERE user_id=?',[remapped.sourceHash,own.userId]);
  await assert.rejects(readObservations(db,own,start,end,now),/erişimi/);
  const fresh=await readObservations(db,remapped,start,end,now);
  assert.equal(fresh.events.length,0);assert.ok(fresh.days.every(d=>d.status==='unknown'));
  await saveObservation(db,remapped,newer,now);
  await db.execute('UPDATE users SET active=0 WHERE id=?',[own.userId]);
  await assert.rejects(readObservations(db,remapped,start,end,now),/erişimi/);
  await assert.rejects(saveObservation(db,remapped,newer,now),/erişimi/);
  await db.execute('UPDATE users SET active=1 WHERE id=?',[own.userId]);
  await db.execute('DELETE FROM timewax_access WHERE user_id=?',[own.userId]);
  await assert.rejects(readObservations(db,remapped,start,end,now),/erişimi/);
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM timewax_observations')).n),2);
});
