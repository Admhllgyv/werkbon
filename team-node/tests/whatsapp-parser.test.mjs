import test from 'node:test';
import assert from 'node:assert/strict';
import {intentOf,parseTime,leaveDates,breakFrom,workDay,explicitProject,fullShift} from '../src/whatsapp-parser.mjs';
test('Turkish, Dutch and Romanian employee statements',()=>{
  assert.equal(intentOf('Bugun saat 7 de ise basladim'),'start');
  assert.equal(parseTime('Bugun saat 7 de ise basladim'),'07:00');
  assert.equal(intentOf('Astăzi am început la 7'),'start');
  assert.equal(parseTime('Astăzi am început la 7'),'07:00');
  assert.equal(intentOf('Vandaag om 7 begonnen'),'start');
  assert.equal(parseTime('Vandaag om 7 begonnen'),'07:00');
  assert.equal(intentOf('15:45 bitirdim'),'end');
  assert.equal(breakFrom('bitirdim 15:45 mola 45'),45);
});
test('leave date ranges require valid calendar days',()=>{
  const expected={startDate:'2027-07-15',endDate:'2027-08-01'};
  for(const sentence of ['ben temmuz 15 ağustos 1 arası yokum tatile gidicem','15 juli tot 1 augustus verlof','concediu 15 iulie până la 1 august','izin 2027-07-15 2027-08-01'])
    assert.deepEqual(leaveDates(sentence,'2026-12-05'),expected,sentence);
  assert.equal(leaveDates('2027-02-31 2027-03-05','2026-12-05'),null);
  assert.equal(leaveDates('2027-07-15 2027-08-32','2026-12-05'),null);
  assert.equal(leaveDates('2027-07-15 arası','2026-12-05'),null);
});
test('ambiguous, negated or malformed statements never imply a write',()=>{
  assert.equal(intentOf('Bugün işe başlamadım'),null);
  assert.equal(intentOf('İzin alabilir miyim?'),null);
  assert.equal(parseTime('25:00'),null);
  assert.equal(parseTime('7 pm'),null);
  assert.equal(parseTime('07:00 15:45'),null);
  assert.equal(workDay('dün 7 de başladım','2026-12-05'),'2026-12-04');
  assert.equal(workDay('2026-12-01 7 de başladım','2026-12-05'),null);
});


test('common clock wording and explicit work ranges remain conservative',()=>{
  assert.equal(parseTime("Bugün 7'de başladım"),'07:00');
  assert.equal(parseTime('Saat 7.30 başladım'),'07:30');
  assert.equal(workDay('Saat 7.30 başladım','2026-12-05'),'2026-12-05');
  assert.equal(parseTime('am terminat la 15:45'),'15:45');
  assert.equal(parseTime('7 pm'),null);
  assert.equal(explicitProject('Dün 07:00 başladım proje TEST'),'TEST');
  assert.equal(explicitProject('Dün 07:00 başladım'),null);
  assert.deepEqual(fullShift('Dün 07:00-15:45 çalıştım mola 45'),{start:'07:00',end:'15:45'});
  assert.deepEqual(fullShift('Ieri am lucrat 07:00-15:45'),{start:'07:00',end:'15:45'});
  assert.equal(fullShift('07:00-15:45 çalışmadım'),null);
  assert.equal(fullShift('07:00-15:45 çalıştım mı?'),null);
  assert.equal(fullShift('23:00-07:00 çalıştım'),null);
});


test('full clock ranges are not calendar dates, but explicit dates remain guarded',()=>{
  const today='2026-12-05';
  for(const sentence of ['Dün 07:00-15:45 çalıştım mola 45','Dün 07:00 – 15:45 çalıştım','Ieri am lucrat 07:00-15:45'])
    assert.equal(workDay(sentence,today),'2026-12-04',sentence);
  assert.equal(workDay('Bugün 07:00-15:45 çalıştım',today),today);
  assert.equal(workDay('03-12 07:00-15:45 çalıştım',today),null);
  assert.equal(workDay('2026-12-03 07:00-15:45 çalıştım',today),null);
  assert.equal(workDay('Yarın 07:00-15:45 çalıştım',today),null);
});

import {workLocation} from '../src/whatsapp-parser.mjs';
test('explicit multilingual city and company labels preserve worker text and never guess a split',()=>{
  assert.deepEqual(workLocation('Dün 07:00 çalıştım; şehir: Groningen; firma: FVDL'),{statement:'Dün 07:00 çalıştım',city:'Groningen',company:'FVDL'});
  assert.deepEqual(workLocation('Oraș: Gent; companie: Test'),{statement:'',city:'Gent',company:'Test'});
  assert.deepEqual(workLocation('Groningen FVDL'),{statement:'Groningen FVDL'});
  assert.equal(workLocation('şehir: Gent; city: Brugge').invalid,true);
  assert.equal(workLocation('firma: ').invalid,true);
});
