import test from 'node:test';
import assert from 'node:assert/strict';
import {testDatabase,hasTestDb} from './helpers.mjs';
import {publishInvoiceReady,deliverWorkflowNotifications} from '../src/workflow-notifications.mjs';
import {tokenHash} from '../src/auth.mjs';
const date=new Date('2026-12-10T09:00:00.000Z');
const key=tokenHash('synthetic-project-week');
const key2=tokenHash('second-synthetic-project-week');
const phone='+32470000001';
const integration=(name,fn)=>test(name,{skip:!hasTestDb},fn);
async function fixture(t){
  const f=await testDatabase(t,{outboundEnabled:true,whatsappInvoiceReadyEnabled:true,whatsappInvoiceReadyAdmin:'owner',
    whatsappInvoiceReadyTemplate:'synthetic_invoice_ready',whatsappInvoiceReadyLanguage:'tr',
    whatsappPilotPhones:phone,whatsappToken:'fake',whatsappPhoneId:'1234',whatsappGraphVersion:'v99.0',
    whatsappAppSecret:'fake',whatsappVerifyToken:'fake',publicUrl:'https://example.test'});
  const uid=await f.db.createAdmin('owner','Synthetic owner','Synthetic-password-123!');
  await f.db.execute("UPDATE users SET phone=?,whatsapp_opt_in=1,preferred_language='tr' WHERE id=?",[phone,uid]);
  const admin={id:uid,username:'owner'};
  const publish=(keys,stamp=date.toISOString(),user=admin)=>f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    return publishInvoiceReady(c,f.config,user,keys,stamp);
  });
  const sent=[];
  const fetchImpl=async(url,options)=>{
    sent.push(JSON.parse(options.body));return new Response(JSON.stringify({messages:[{id:'synthetic-'+sent.length}]}),{status:200});
  };
  return {...f,publish,admin,sent,fetchImpl};
}
integration('invoice-ready signal is opt-in owner-only, idempotent and contains no invoice data',async t=>{
  const f=await fixture(t);
  assert.deepEqual(await f.publish([key],date.toISOString(),{id:f.admin.id,username:'other'}),{configured:false,queued:0});
  assert.equal((await f.publish([key])).queued,1);
  assert.equal((await f.publish([key])).queued,0);
  assert.equal((await deliverWorkflowNotifications(f.db,{instant:date,fetchImpl:f.fetchImpl})).accepted,1);
  assert.deepEqual(f.sent,[{messaging_product:'whatsapp',to:phone.slice(1),type:'template',
    template:{name:'synthetic_invoice_ready',language:{code:'tr'}}}]);
  assert.equal((await f.publish([key])).queued,0);
  await deliverWorkflowNotifications(f.db,{instant:date,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,1);
});
integration('no stale or cancelled signal and no automatic uncertain retry',async t=>{
  const f=await fixture(t);
  await f.publish([key,key2]);
  await f.publish([key]);
  const later=new Date(date.getTime()+11*60000);
  await deliverWorkflowNotifications(f.db,{instant:later,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,0);
  await f.publish([key],later.toISOString());
  const uncertain=await deliverWorkflowNotifications(f.db,{instant:later,fetchImpl:async()=>{throw Error('synthetic uncertainty')}});
  assert.equal(uncertain.uncertain,1);
  await f.publish([key,key2],later.toISOString());
  await deliverWorkflowNotifications(f.db,{instant:later,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,0);
  assert.deepEqual((await f.db.query("SELECT status FROM workflow_notifications ORDER BY status")).map(x=>x.status),['cancelled','uncertain']);
});
integration('disabled or missing approved template creates no notice',async t=>{
  const f=await fixture(t);
  f.config.whatsappInvoiceReadyEnabled=false;
  assert.equal((await f.publish([key])).configured,false);
  f.config.whatsappInvoiceReadyEnabled=true;f.config.whatsappInvoiceReadyTemplate='';
  assert.equal((await f.publish([key])).configured,false);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM workflow_notifications')).n),0);
});
