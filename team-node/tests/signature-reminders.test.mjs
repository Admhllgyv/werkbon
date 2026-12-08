import test from 'node:test';
import assert from 'node:assert/strict';
import {newId,nowIso,tokenHash} from '../src/auth.mjs';
import {encodeSnapshot,signatureHash} from '../src/period-signatures.mjs';
import {uncoveredSignatureRows} from '../src/people.mjs';
import {localTime} from '../src/reminders.mjs';
import {reminderDue,planSignatureReminders,deliverSignatureReminders,tickSignatureReminders} from '../src/signature-reminders.mjs';
import {testDatabase,hasTestDb} from './helpers.mjs';
import {saveWhatsAppEventSettings} from '../src/whatsapp-event-settings.mjs';
const DAY='2026-12-11',MON='2026-12-07',WED='2026-12-09',THU='2026-12-10';
const row=(day,project='a',end='15:45')=>({project_id:project,work_date:day,start:'07:00',end});
const user={work_days:'[0,1,2,3,4]'};
test('last workday or first observed project switch, not every day or a future finish',()=>{
  const past=[row(MON),row(WED)];
  assert.equal(reminderDue(user,past,'a',{day:WED,hour:16,minute:0}),false);
  assert.equal(reminderDue(user,[...past,row(THU,'b',null)],'a',{day:THU,hour:8,minute:0}),true);
  assert.equal(reminderDue(user,[...past,row(THU,'b',null)],'a',{day:DAY,hour:10,minute:0}),false);
  assert.equal(reminderDue(user,[...past,row(DAY)],'a',{day:DAY,hour:14,minute:30}),false);
  assert.equal(reminderDue(user,[...past,row(DAY)],'a',{day:DAY,hour:15,minute:50}),true);
});
test('signature overlap cannot hide uncovered shifts',()=>{
  const a={workDate:MON,start:'07:00',end:'15:45',breakMinutes:45},b={...a,workDate:WED};
  assert.deepEqual(uncoveredSignatureRows([a,a,b],[[a],[a,b]]),[a]);
  assert.deepEqual(uncoveredSignatureRows([a,b],[[a],[b]]),[]);
});
async function fixture(t){
  const phone='+32470000001';
  const {db,config}=await testDatabase(t,{outboundEnabled:true,whatsappSignatureEnabled:true,whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',whatsappSignatureTemplates:{tr:{name:'synthetic_signature',language:'tr'}}});
  const uid=await db.createAdmin('worker','Synthetic worker','Synthetic-password-123!');
  await db.execute("UPDATE users SET role='employee',phone=?,whatsapp_opt_in=1 WHERE id=?",[phone,uid]);
  const pid=newId(),other=newId(),stamp=nowIso();
  for(const [id,code,customer,required] of [[pid,'SITE-A','Synthetic signed customer',1],[other,'SITE-B','Synthetic other customer',0]]){
    await db.execute('INSERT INTO projects(id,code,name,city) VALUES(?,?,?,?)',[id,code,code,'Test City']);
    await db.execute('INSERT INTO apk_project_links(project_id,source_key,customer_name,updated_at) VALUES(?,?,?,?)',[id,tokenHash(id),customer,stamp]);
    await db.execute('INSERT INTO customer_workflows(customer_key,customer_name,signature_required,signature_reminder,whatsapp_updates,updated_at) VALUES(?,?,?,?,?,?)',[tokenHash(customer),customer,required,1,1,stamp]);
  }
  const work=async(day,project=pid,end='15:45')=>{
    const id=newId();await db.execute('INSERT INTO entries(id,client_id,user_id,work_date,project_id,`start`,`end`,break_minutes,note,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',[id,id,uid,day,project,'07:00',end,45,'','submitted',stamp,stamp]);return id;
  };
  const sign=async(start,end,days,revision=1)=>{
    const image=Buffer.from('synthetic-signature-image');
    const json=encodeSnapshot({workerId:uid,workerName:'Synthetic worker',projectId:pid,projectCode:'SITE-A',projectName:'SITE-A',projectCity:'Test City',startDate:start,endDate:end,workRows:days.map(workDate=>({workDate,start:'07:00',end:'15:45',breakMinutes:45}))});
    await db.execute('INSERT INTO period_signatures(id,user_id,project_id,start_date,end_date,signer_name,signature_png,image_sha256,snapshot_json,snapshot_sha256,revision,signed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',[newId(),uid,pid,start,end,'Synthetic signer',image,signatureHash(image),json,signatureHash(json),revision,stamp]);
  };
  const sent=[];
  const fetchImpl=async(_url,options)=>{sent.push(JSON.parse(options.body));return {ok:true,json:async()=>({messages:[{id:'synthetic-signature-'+sent.length}]})};};
  return {db,config,uid,pid,other,work,sign,sent,fetchImpl};
}
const integration=(name,fn)=>test(name,{skip:!hasTestDb},fn);
integration('disabling an employee signature notification cancels queued delivery without reviving it',async t=>{
  const f=await fixture(t);await f.work(DAY);
  const instant=localTime(DAY,16), options={instant,fetchImpl:f.fetchImpl};
  assert.equal(await planSignatureReminders(f.db,instant),1);
  const save=(revision,disabled)=>f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    return saveWhatsAppEventSettings(c,f.db,{id:f.uid},f.uid,{revision,disabled},instant.toISOString());
  });
  await save(0,['signature_missing']);
  await tickSignatureReminders(f.db,options);
  assert.equal((await f.db.one('SELECT status FROM signature_reminders')).status,'cancelled');
  await save(1,[]);
  await tickSignatureReminders(f.db,options);
  assert.equal(f.sent.length,0);
  assert.equal((await f.db.one('SELECT status FROM signature_reminders')).status,'cancelled');
});

integration('Friday sends exact uncovered dates only; optional client and concurrent cron suppressed',async t=>{
  const f=await fixture(t);await f.work(MON);await f.work(WED);await f.work(THU);await f.work(DAY);await f.work(MON,f.other);
  await f.sign(MON,WED,[MON,WED]);
  const opts={instant:localTime(DAY,16),fetchImpl:f.fetchImpl};
  await f.db.execute("INSERT INTO whatsapp_delivery_window VALUES('company',360,1260,960,1080,?,1,?)",[DAY,nowIso()]);
  assert.equal(await planSignatureReminders(f.db,localTime(DAY,15,59)),0);
  await Promise.all([tickSignatureReminders(f.db,opts),tickSignatureReminders(f.db,opts)]);
  assert.equal(f.sent.length,1);
  assert.deepEqual(f.sent[0].template.components[0].parameters.map(p=>p.text),['SITE-A',THU+', '+DAY,'https://example.test']);
  assert.equal((await f.db.query('SELECT * FROM signature_reminders')).length,1);
});
integration('signature obtained or preference disabled after planning cancels send',async t=>{
  const f=await fixture(t);await f.work(WED);await f.work(THU,f.other,null);
  const instant=localTime(THU,8);
  assert.equal(await planSignatureReminders(f.db,instant),1);
  await f.sign(MON,WED,[WED]);
  await deliverSignatureReminders(f.db,{instant,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,0);
  assert.equal((await f.db.one('SELECT status FROM signature_reminders')).status,'cancelled');
  await f.work(DAY);
  const friday=localTime(DAY,16);
  assert.equal(await planSignatureReminders(f.db,friday),1);
  await f.db.execute("UPDATE customer_workflows SET signature_reminder=0");
  await deliverSignatureReminders(f.db,{instant:friday,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,0);
});
integration('missing locale waits and ambiguous send never retries',async t=>{
  const f=await fixture(t);await f.work(DAY);
  await f.db.execute("UPDATE users SET preferred_language='nl' WHERE id=?",[f.uid]);
  const instant=localTime(DAY,16);
  await tickSignatureReminders(f.db,{instant,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,0);assert.equal((await f.db.one('SELECT status FROM signature_reminders')).status,'waiting_setup');
  f.config.whatsappSignatureTemplates.nl={name:'synthetic_nl',language:'nl'};
  let attempts=0;const fetchImpl=async()=>{attempts++;throw new Error('synthetic timeout');};
  await tickSignatureReminders(f.db,{instant,fetchImpl});
  await tickSignatureReminders(f.db,{instant,fetchImpl});
  assert.equal(attempts,1);assert.equal((await f.db.one('SELECT status FROM signature_reminders')).status,'uncertain');
});
