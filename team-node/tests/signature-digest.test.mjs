import test from 'node:test';
import assert from 'node:assert/strict';
import {workDigest} from '../src/people.mjs';

const row={work_date:'2026-12-01',start:'07:00',end:'15:45',break_minutes:45,id:'a',kind:'site'};
test('signature survives unchanged website to APK import',()=>{
  assert.equal(workDigest([row]),workDigest([{...row,id:undefined,source_id:'team:a',kind:'apk'}]));
});
test('signature invalidates on actual changes to signed hours and multiplicity',()=>{
  for(const changed of [{...row,work_date:'2026-12-02'},{...row,start:'07:15'},{...row,end:'16:00'},{...row,break_minutes:30}]){
    assert.notEqual(workDigest([row]),workDigest([changed]));
  }
  assert.notEqual(workDigest([row]),workDigest([row,row]));
  assert.equal(workDigest([row,{...row,work_date:'2026-12-02'}]),workDigest([{...row,work_date:'2026-12-02'},row]));
});
