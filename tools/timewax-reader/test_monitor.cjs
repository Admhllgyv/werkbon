const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const path=require('node:path');
let stored={},alarm=null,messageListener,alarmListener,reads=0,tab={id:1,active:true,url:'https://apps.timewax.com/calendar/'};
const sources=['ADM Synthetic A','ADM Synthetic B'];
const good={ok:true,complete:false,plans:1,personDays:2,ambiguous:0,skipped:0,rows:[{date:'2026-12-07',code:'E123456',title:'Synthetic site',people:[0,1]}]};
let output=good,failInjection=false;
const chrome={
  storage:{session:{get:async k=>structuredClone({[k]:stored[k]}),set:async o=>Object.assign(stored,structuredClone(o))}},
  tabs:{get:async id=>{if(id!==tab?.id)throw Error('Closed');return tab;}},
  scripting:{executeScript:async o=>{assert.equal(o.target.tabId,1);assert.deepEqual(o.args[0],sources);assert.equal(o.args[1],false);reads++;if(failInjection)throw Error('No grant');return [{result:output}];}},
  alarms:{create:async(name,options)=>{alarm={name,...options};},clear:async()=>{alarm=null;return true;},onAlarm:{addListener:fn=>alarmListener=fn}},
  runtime:{id:'synthetic',getURL:p=>'chrome-extension://synthetic/'+p,onMessage:{addListener:fn=>messageListener=fn}}
};
const ctx=vm.createContext({chrome,importScripts:()=>{},readVisiblePlans:()=>{},console});
vm.runInContext(fs.readFileSync(path.join(__dirname,'monitor.js'),'utf8'),ctx);
const sender={id:'synthetic',url:chrome.runtime.getURL('popup.html')};
const send=(action,extra={})=>new Promise(resolve=>messageListener({action,tabId:1,sources,...extra},sender,resolve));
const state=()=>stored.timewaxMonitor;
const tick=()=>alarmListener({name:'timewaxLocalRead'});
(async()=>{
  assert.equal(messageListener({action:'start'}, {id:'other'},()=>{throw Error('Unexpected reply');}),false);
  assert.equal((await send('start')).ok,true);assert.equal(state().reads,1);assert.equal(alarm.periodInMinutes,1);
  await tick();assert.equal(state().reads,2);assert.equal(reads,2);
  tab.active=false;await tick();assert.equal(reads,3);assert.equal(state().reads,3);assert.equal(state().backgroundReads,1);assert.deepEqual(state().result,good);
  assert.equal((await send('read',{tabId:99,sources:['Wrong','Tab']})).ok,true);assert.equal(state().reads,4);assert.equal(state().backgroundReads,2);
  for(const field of ['discarded','frozen','status']){
    tab[field]=field==='status'?'loading':true;await tick();assert.equal(reads,4);assert.equal(state().reads,4);assert.deepEqual(state().result,good);delete tab[field];
  }
  tab.active=true;output={...good,rows:[],plans:0,personDays:0};await tick();assert.deepEqual(state().result,good);assert.equal(state().reads,4);
  output={...good,ambiguous:1};await tick();assert.deepEqual(state().result,good);
  output={ok:false,message:'Hidden'};await tick();assert.deepEqual(state().result,good);
  output={...good,rows:[{...good.rows[0],code:'E123457'}]};await tick();assert.equal(state().reads,5);assert.match(state().message,/değişti/);
  assert.equal((await send('start',{sources:['ADM Synthetic A','ADM Other']})).ok,false);
  assert.equal((await send('stop')).ok,true);assert.equal(alarm,null);const count=reads;await tick();assert.equal(reads,count);
  output=good;assert.equal((await send('start')).ok,true);tab.url='https://apps.timewax.com/login/';await tick();assert.equal(state().running,false);assert.equal(alarm,null);assert.deepEqual(state().result,good);
  tab.url='https://apps.timewax.com/calendar/';assert.equal((await send('start')).ok,true);failInjection=true;await tick();assert.equal(state().running,false);assert.equal(alarm,null);
  console.log('Monitor: start, alarm, background read, original target, discarded/frozen/loading, empty/ambiguous preservation, change, scope, stop, navigation and permission-loss checks passed.');
})().catch(e=>{console.error(e);process.exitCode=1;});
