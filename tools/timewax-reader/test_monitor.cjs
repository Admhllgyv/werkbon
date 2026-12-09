const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const path=require('node:path');
let stored={},alarm=null,messageListener,alarmListener,updatedListener,reads=0,reloads=0,clock=1000000,tab={id:1,active:true,url:'https://apps.timewax.com/calendar/',status:'complete'};
const sources=['ADM Synthetic A','ADM Synthetic B'];
const scope={key:'same-period-and-resource',sourceIndex:0,period:'7 dec. - 3 jan. 2027',epoch:100,safe:true};
const good={ok:true,complete:false,plans:1,personDays:2,ambiguous:0,skipped:0,uncoded:[],rows:[{date:'2026-12-07',code:'E123456',title:'Synthetic site',people:[0,1]}]};
let output=good,view=scope,failInjection=false,failReload=false;
const chrome={
  storage:{session:{get:async k=>structuredClone({[k]:stored[k]}),set:async o=>Object.assign(stored,structuredClone(o))}},
  tabs:{get:async id=>{if(id!==tab?.id)throw Error('Closed');return tab;},reload:async id=>{assert.equal(id,1);if(failReload)throw Error('Reload denied');reloads++;},onUpdated:{addListener:fn=>updatedListener=fn}},
  scripting:{executeScript:async o=>{assert.equal(o.target.tabId,1);assert.deepEqual(o.args[0],sources);assert.equal(o.args[1],false);reads++;if(failInjection)throw Error('No grant');return [{result:{...output,scope:o.args[2]?view:null}}];}},
  alarms:{create:async(name,options)=>{alarm={name,...options};},clear:async()=>{alarm=null;return true;},onAlarm:{addListener:fn=>alarmListener=fn}},
  runtime:{id:'synthetic',getURL:p=>'chrome-extension://synthetic/'+p,onMessage:{addListener:fn=>messageListener=fn}}
};
class FakeDate extends Date{static now(){return clock;}}
const ctx=vm.createContext({chrome,importScripts:()=>{},readVisiblePlans:()=>{},console,Date:FakeDate});
vm.runInContext(fs.readFileSync(path.join(__dirname,'monitor.js'),'utf8'),ctx);
const sender={id:'synthetic',url:chrome.runtime.getURL('popup.html')};
const send=(action,extra={})=>new Promise(resolve=>messageListener({action,tabId:1,sources,...extra},sender,resolve));
const state=()=>stored.timewaxMonitor;
const tick=async(ms=60000)=>{clock+=ms;await alarmListener({name:'timewaxLocalRead'});};
const rows=()=>state().result.rows;
(async()=>{
  assert.equal(messageListener({action:'start'}, {id:'other'},()=>{throw Error('Unexpected reply');}),false);
  assert.equal((await send('start')).ok,true);assert.equal(state().reads,1);assert.equal(alarm.periodInMinutes,1);
  tab.active=false;await tick();assert.equal(state().reads,2);assert.equal(state().backgroundReads,1);assert.equal(reloads,0);
  await tick(300000);assert.equal(reloads,0); // default off
  assert.equal((await send('read',{tabId:99,sources:['Wrong','Tab']})).ok,true);
  const saved=state().reads;
  for(const field of ['discarded','frozen','status']){
    tab[field]=field==='status'?'loading':true;await tick();assert.equal(state().reads,saved);assert.deepEqual(rows(),good.rows);delete tab[field];
  }
  tab.status='complete';output={...good,rows:[],plans:0,personDays:0};await tick();assert.deepEqual(rows(),good.rows);
  output={...good,ambiguous:1};await tick();assert.deepEqual(rows(),good.rows);
  output=good;assert.equal((await send('refresh')).ok,true);assert.equal(reloads,1);assert.ok(state().pending);assert.equal(state().refreshes,0);
  await tick();assert.equal(state().refreshes,0);assert.equal(reloads,1); // old document is not a successful refresh
  view={...scope,epoch:101};await updatedListener(1,{status:'complete'});assert.equal(state().refreshes,1);assert.equal(state().pending,null);
  assert.equal((await send('stop')).ok,true);assert.equal(alarm,null);
  view={...scope,epoch:101};tab.active=true;assert.equal((await send('start',{autoRefresh:true})).ok,true);
  await tick(300000);assert.equal(reloads,1); // auto refresh never interrupts active tab
  tab.active=false;view={...view,safe:false};await tick();assert.equal(reloads,1);
  view={...view,safe:true};await tick();assert.equal(reloads,2);assert.ok(state().pending);
  // New document with wrong scope must stop and preserve prior read.
  view={...view,epoch:102,key:'wrong-period'};output={...good,rows:[{...good.rows[0],code:'E123457'}]};
  await updatedListener(1,{status:'complete'});assert.equal(state().running,false);assert.equal(state().refreshes,1);assert.deepEqual(rows(),good.rows);
  output=good;view={...scope,epoch:103};assert.equal((await send('start',{autoRefresh:true})).ok,true);await tick(300000);assert.equal(reloads,3);
  view=null;await tick(121000);assert.equal(state().running,false);assert.deepEqual(rows(),good.rows);
  view={...scope,epoch:104};assert.equal((await send('start')).ok,true);failReload=true;await send('refresh');assert.equal(state().running,false);assert.deepEqual(rows(),good.rows);failReload=false;
  assert.equal((await send('start')).ok,true);tab.url='https://apps.timewax.com/login/';await tick();assert.equal(state().running,false);assert.equal(alarm,null);
  tab.url='https://apps.timewax.com/calendar/';assert.equal((await send('start')).ok,true);failInjection=true;await tick();assert.equal(state().running,false);
  // Two selected views are retained independently even when refresh is off.
  failInjection=false;view={...scope,epoch:105};output={...good,uncoded:[{date:'2026-12-14',title:'Synthetic service',people:[0]}],skipped:1};
  assert.equal((await send('start')).ok,true);assert.equal(state().views[0].uncoded.length,1);
  view={...scope,sourceIndex:1,key:'second-resource',epoch:105};output=good;
  await tick();assert.equal(state().running,false);assert.equal(state().views[0].uncoded.length,1);
  assert.equal((await send('start')).ok,true);assert.equal(state().sourceIndex,1);assert.equal(state().views[1].uncoded.length,0);assert.equal(state().views[0].uncoded.length,1);
  const prior=structuredClone(state().views);view=null;await tick();assert.deepEqual(state().views,prior);
  view={...scope,sourceIndex:1,key:'second-resource',epoch:105};output={...good,rows:[],plans:0,personDays:0,uncoded:[{date:'2026-12-15',title:'Synthetic service',people:[1]}],skipped:1};
  await tick();assert.equal(state().views[1].uncoded.length,1);assert.equal(state().views[1].rows.length,0);assert.equal(state().views[0].uncoded.length,1);
  console.log('Monitor: independent source observations, uncoded-only observations and scope guards passed.');
  console.log('Monitor: foreground/background, opt-in reload, new document and exact scope, editing/sleep guards, empty/ambiguous preservation, timeout, provider navigation and permission failure passed.');
})().catch(e=>{console.error(e);process.exitCode=1;});
