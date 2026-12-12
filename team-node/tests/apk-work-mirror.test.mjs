import test from 'node:test';
import assert from 'node:assert/strict';
import {once} from 'node:events';
import {createApp} from '../src/app.mjs';
import {deliverWorkflowNotifications} from '../src/workflow-notifications.mjs';
import {hasTestDb,testDatabase} from './helpers.mjs';

test('APK mirror changes or removes an exact received source without an account link; unrelated workers and submissions stay intact',
  {skip:!hasTestDb},async t=>{
  const phone='+32470000001';
  const {db,config}=await testDatabase(t,{outboundEnabled:true,whatsappWorkflowEnabled:true,
    whatsappToken:'synthetic-test-token',whatsappPhoneId:'123456789',whatsappGraphVersion:'v23.0',
    whatsappAppSecret:'synthetic-app-secret',whatsappVerifyToken:'synthetic-verify-token',
    whatsappPilotPhone:phone,whatsappPilotPhones:phone,publicUrl:'https://team.example.test',
    whatsappWorkflowTemplates:{tr:{name:'synthetic_work_status',language:'tr'}}});
  const sent=[];
  const deliver=()=>deliverWorkflowNotifications(db,{instant:new Date(new Date().toISOString().slice(0,10)+'T12:00:00Z'),
    fetchImpl:async(_url,options)=>{
      sent.push(JSON.parse(options.body));
      return {ok:true,json:async()=>({messages:[{id:'synthetic-mirror-'+sent.length}]})};
    }});
  async function expectNotice(label){
    const count=sent.length;
    const result=await deliver();
    assert.equal(result.accepted,1);
    assert.equal(sent.length,count+1);
    assert.equal(sent.at(-1).to,phone.slice(1));
    assert.equal(sent.at(-1).template.components[0].parameters[1].text,label);
  }
  const password='Synthetic-password-123!';
  await db.createAdmin('mirror-owner','Synthetic owner',password);
  const server=createApp({db,config}).listen(0,'127.0.0.1');
  await once(server,'listening');
  t.after(()=>new Promise(resolve=>{server.closeAllConnections();server.close(resolve);}));
  const base='http://127.0.0.1:'+server.address().port;
  async function req(method,path,body,token){
    const response=await fetch(base+path,{method,headers:{...(body===undefined?{}:{'Content-Type':'application/json'}),...(token?{Authorization:'Bearer '+token}:{})},
      body:body===undefined?undefined:JSON.stringify(body)});
    return {status:response.status,data:await response.json()};
  }
  async function ok(method,path,body,token){
    const result=await req(method,path,body,token);
    assert.equal(result.status,200,JSON.stringify(result.data));return result.data;
  }
  const admin=(await ok('POST','/api/login',{username:'mirror-owner',password})).token;
  const project=(await ok('POST','/api/admin/projects',{code:'MIRROR',name:'Synthetic site',city:'Synthetic city'},admin)).project;
  const key='a'.repeat(64);
  const customerName='Synthetic contractor';
  const catalog={strictProjectIdentity:true,catalogComplete:true,automatic:false,
    customerWorkflows:[{customerName,signatureRequired:false,signatureReminder:false,whatsappUpdates:true}],
    projects:[{sourceKey:key,code:project.code,name:project.name,city:project.city,customerName}]};
  const link=await ok('PUT','/api/admin/apk-project-catalog',catalog,admin);
  const pid=link.projectLinks[0].id;
  async function employee(username,name){
    const u=(await ok('POST','/api/admin/users',{username,name,password,role:'employee',phone:'',projectIds:[pid]},admin)).user;
    return {id:u.id,token:(await ok('POST','/api/login',{username,password})).token};
  }
  const a=await employee('mirror-a','Synthetic A'),b=await employee('mirror-b','Synthetic B');
  await db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1,preferred_language=? WHERE id=?',[phone,'tr',a.id]);
  const submission=(clientId,workDate)=>({clientId,workDate,projectId:pid,start:'07:00',end:'15:45',breakMinutes:45,receiptIds:[],note:'',status:'submitted'});
  const e=(await ok('POST','/api/entries',submission('source-a','2026-01-05'),a.token)).entry;
  const pending=(await ok('POST','/api/entries',submission('source-pending','2026-01-06'),a.token)).entry;
  await ok('PUT','/api/admin/apk-worker-rates',{workers:[{name:'Synthetic B',userId:b.id,rateCents:2400}]},admin);
  const path='/api/admin/apk-work-mirror';
  const decision={sourceId:'team:'+e.id,workerName:'Synthetic A',projectKey:key,workDate:'2026-01-05',start:'07:00',end:'16:45',breakMinutes:45};
  const exact={version:1,worker:null,work:[decision],retired:[]};
  const secondWork={sourceId:'b'.repeat(64),workerName:'Synthetic B',projectKey:key,workDate:'2026-01-05',start:'08:00',end:'16:00',breakMinutes:30,rateCents:2400,earnedCents:17995};
  const second={version:1,worker:{userId:b.id,name:'Synthetic B',rateCents:2400},work:[secondWork],retired:[]};
  assert.equal((await req('PUT',path,exact,a.token)).status,403);
  await ok('PUT',path,second,admin);
  const report=async user=>(await ok('GET','/api/worker-report',undefined,user.token)).records;
  assert.equal((await report(a)).find(r=>r.sourceId===decision.sourceId).kind,'site');
  const first={...decision,end:'15:45'};
  await ok('PUT',path,{...exact,work:[first]},admin);
  const recorded=(await report(a)).find(r=>r.sourceId===decision.sourceId);
  assert.equal(recorded.kind,'werkbon');
  assert.equal(recorded.end,'15:45');
  await expectNotice('Saatler Werkbon’a kaydedildi');
  await ok('PUT',path,exact,admin);
  await expectNotice('Çalışma kaydınız güncellendi');
  const corrected=(await report(a)).find(r=>r.sourceId===decision.sourceId);
  assert.equal(corrected.kind,'werkbon');assert.equal(corrected.end,'16:45');assert.equal(corrected.status,'imported');assert.equal(corrected.apkAdjusted,true);
  assert.equal(corrected.rateCents,null);
  assert.equal((await report(b)).length,1);
  assert.equal((await report(b))[0].earnedCents,17995);
  assert.equal((await db.one('SELECT status FROM entries WHERE id=?',[pending.id])).status,'submitted');
  const revision=(await db.one('SELECT revision FROM entries WHERE id=?',[e.id])).revision;
  await ok('PUT',path,exact,admin);
  assert.equal((await db.one('SELECT revision FROM entries WHERE id=?',[e.id])).revision,revision);
  assert.equal((await deliver()).accepted,0);
  assert.equal(sent.length,2);
  assert.equal((await req('PUT','/api/admin/apk-sync',{workers:[],projects:[],work:[]},admin)).status,409);
  assert.equal((await req('PUT',path,{...second,work:[{...decision,workerName:'Synthetic B',rateCents:2400}]},admin)).status,409);
  assert.equal((await report(b)).length,1);
  const recent={...secondWork,sourceId:'c'.repeat(64),workDate:'2026-01-07',end:'17:00'};
  const unlinked={...recent,sourceId:'d'.repeat(64),projectKey:'e'.repeat(64)};
  const wrongWorker={...decision,workerName:'Synthetic B',rateCents:2400};
  const partial={...second,partial:true,work:[recent,unlinked,wrongWorker]};
  const repaired=await ok('PUT',path,partial,admin);
  assert.deepEqual(repaired.skipped,[unlinked.sourceId,wrongWorker.sourceId]);
  assert.equal(repaired.work,1);
  assert.equal((await report(b)).find(r=>r.sourceId===recent.sourceId).end,'17:00');
  assert.equal((await report(b)).find(r=>r.sourceId===secondWork.sourceId).earnedCents,17995);
  assert.equal((await report(a)).some(r=>r.sourceId===recent.sourceId),false);
  await ok('PUT',path,partial,admin);
  assert.equal((await report(b)).length,2);
  await ok('PUT',path,second,admin);
  assert.equal((await report(b)).length,1);
  await ok('PUT',path,{version:1,worker:null,work:[],retired:[decision.sourceId]},admin);
  assert.equal((await report(a)).find(r=>r.sourceId===decision.sourceId).status,'cancelled');
  await expectNotice('Çalışma kaydınız silindi');
  assert.deepEqual((await ok('PUT',path,exact,admin)).skipped,[decision.sourceId]);
  await ok('PUT','/api/admin/apk-worker-rates',{workers:[{name:'Synthetic A',userId:a.id,rateCents:1600}]},admin);
  const staleSnapshot={version:1,worker:{userId:a.id,name:'Synthetic A',rateCents:1600},work:[{...decision,rateCents:1600}],retired:[]};
  assert.deepEqual((await ok('PUT',path,staleSnapshot,admin)).skipped,[decision.sourceId]);
  assert.equal((await report(a)).find(r=>r.sourceId===decision.sourceId).status,'cancelled');
  assert.equal((await report(b)).length,1);
  assert.equal((await db.one('SELECT status FROM entries WHERE id=?',[pending.id])).status,'submitted');
  assert.equal(Number((await db.one("SELECT COUNT(*) AS n FROM audit WHERE entity_id=? AND action='apk_owner_work_changed'",[e.id])).n),1);
  // A repeat deletion, and an opted-out worker's new reflection, must not send anything.
  await ok('PUT',path,{version:1,worker:null,work:[],retired:[decision.sourceId]},admin);
  await db.execute('UPDATE users SET whatsapp_opt_in=0 WHERE id=?',[a.id]);
  await ok('PUT',path,{version:1,worker:null,work:[{...decision,sourceId:'team:'+pending.id,workDate:'2026-01-06'}],retired:[]},admin);
  assert.equal((await deliver()).accepted,0);
  assert.equal(sent.length,3);
});
