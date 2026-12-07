import test from 'node:test';
import assert from 'node:assert/strict';
import {parseTimewaxMappings,timewaxRange,planningEvent,readTimewaxPlanning,TIMEWAX_SCOPE} from '../src/timewax.mjs';
const a={userId:'a'.repeat(32),calendarId:'work@group.calendar.google.com',titlePrefix:'[ADM-TIMEWAX-A] '};
test('explicit resource marker and immutable account mapping',()=>{
  assert.deepEqual(parseTimewaxMappings(JSON.stringify([a])),[a]);
  for(const bad of [{...a,calendarId:'primary'},{...a,titlePrefix:'anything'},{...a,userId:'worker name'},[a,a],[a,{...a,userId:'b'.repeat(32)}]])assert.throws(()=>parseTimewaxMappings(JSON.stringify(Array.isArray(bad)?bad:[bad])));
});
test('Amsterdam date boundaries, all-day spans, private/cancelled events',()=>{
  const range=timewaxRange('2026-12-01','2026-12-31');
  const event={summary:a.titlePrefix+'Site',start:{dateTime:'2026-12-07T22:00:00Z'},end:{dateTime:'2026-12-07T23:00:00Z'}};
  assert.deepEqual(planningEvent(event,a,range),{title:'Site',startDate:'2026-12-07',endDate:'2026-12-07',endAtDate:'2026-12-08',startTime:'23:00',endTime:'00:00',allDay:false});
  assert.deepEqual(planningEvent({...event,start:{date:'2026-12-07'},end:{date:'2026-12-09'}},a,range),{title:'Site',startDate:'2026-12-07',endDate:'2026-12-08',endAtDate:'2026-12-08',startTime:null,endTime:null,allDay:true});
  for(const changed of [{summary:'Other meeting'},{status:'cancelled'},{visibility:'private'},{start:{date:'2026-02-31'}},{summary:'[ADM-TIMEWAX-B] Other'}])assert.equal(planningEvent({...event,...changed},a,range),null);
  assert.throws(()=>timewaxRange('2026-02-31','2026-03-01'));
  assert.throws(()=>timewaxRange('2026-01-01','2026-03-01'));
});
test('provider refuses broad OAuth scopes and incomplete page sets',async()=>{
  const c={timewaxEnabled:true,timewaxGoogleClientId:'test',timewaxGoogleClientSecret:'test',timewaxGoogleRefreshToken:'test',timewaxMappings:[a]};
  let count=0;
  await assert.rejects(readTimewaxPlanning(c,a.userId,'2026-12-01','2026-12-31',async()=>{
    count++;return Response.json({access_token:'test',token_type:'Bearer',scope:'https://www.googleapis.com/auth/calendar'});
  }),e=>e.status===503);
  assert.equal(count,1);
  await assert.rejects(readTimewaxPlanning(c,a.userId,'2026-12-01','2026-12-31',async(url)=>{
    if(String(url).includes('oauth2.googleapis.com'))return Response.json({access_token:'test',token_type:'Bearer',scope:TIMEWAX_SCOPE});
    return Response.json({items:[],nextPageToken:'loop'});
  }),e=>e.status===503);
});
