import test from 'node:test';
import assert from 'node:assert/strict';
import {todayISO,localTime,mondayOf,addDays,minutes,workMinutes,duration,parseAmount,sortedProjects,telephoneHref} from '../format.mjs';

test('workday follows Belgium and Netherlands local date, including year boundary',()=>{
  assert.equal(todayISO(new Date('2026-12-31T23:30:00Z')),'2027-01-01');
  assert.equal(localTime(new Date('2026-12-31T23:30:00Z')),'00:30');
  assert.equal(todayISO(new Date('2026-07-02T22:30:00Z')),'2026-07-03');
});
test('week grouping and day navigation survive DST and ISO year boundaries',()=>{
  assert.equal(mondayOf('2027-01-01'),'2026-12-28');
  assert.equal(addDays('2026-03-29',1),'2026-03-30');
  assert.equal(addDays('2026-10-25',-1),'2026-10-24');
});
test('open shifts never invent a finish and net hours deduct the break once',()=>{
  assert.equal(workMinutes({start:'07:30',end:null,breakMinutes:30}),0);
  assert.equal(workMinutes({start:'07:30',end:'17:00',breakMinutes:30}),540);
  assert.equal(duration(540),'9 sa');
  assert.equal(duration(575),'9 sa 35 dk');
  assert.equal(minutes('24:00'),null);
  assert.equal(minutes('07:60'),null);
});
test('receipt amount requires an explicit positive decimal, accepts local comma',()=>{
  assert.equal(parseAmount('42,80'),42.8);
  assert.equal(parseAmount('1234.56'),1234.56);
  for(const s of ['','0','-12,00','12abc','2,30,40','1.234,56','Infinity'])assert.equal(parseAmount(s),null);
});
test('city sorting is primary, retains separate project identities',()=>{
  const projects=[{id:'be',city:'Hasselt',name:'A',code:'E2'},{id:'nl',city:'Groningen',name:'B',code:'E1'},{id:'second',city:'Groningen',name:'C',code:'E3'}];
  assert.deepEqual(sortedProjects(projects).map(p=>p.id),['nl','second','be']);
  assert.equal(projects[0].id,'be');
});
test('call links accept numbers only and never inject another protocol',()=>{
  assert.equal(telephoneHref('+32 (470) 123-456'),'tel:+32470123456');
  assert.equal(telephoneHref('javascript:alert(1)'),null);
  assert.equal(telephoneHref(''),null);
  assert.equal(telephoneHref('+12345678901234567'),null);
});
