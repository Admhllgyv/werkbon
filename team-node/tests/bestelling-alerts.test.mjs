import test from 'node:test';
import assert from 'node:assert/strict';
import {setBestellingPolicies,mailAlertCandidate,tickBestellingAlerts,planBestellingAlerts,deliverBestellingAlerts} from '../src/bestelling-alerts.mjs';
import {testDatabase,hasTestDb} from './helpers.mjs';
import {saveWhatsAppEventSettings} from '../src/whatsapp-event-settings.mjs';
const instant=new Date('2026-12-07T10:00:00.000Z'),received='2026-12-07T09:00:00.000Z',from='2026-12-07T08:00:00.000Z';
const customer='Synthetic BE',phone='+32470000001',pdf=Buffer.from('%PDF-1.4\nSynthetic\n%%EOF');
test('only recent unambiguous order PDF metadata is eligible',()=>{
  const a={customerNames:[customer],receivedAt:received,filename:'Bestelling.pdf',subject:''};
  assert.equal(mailAlertCandidate(a,instant,from),true);
  assert.equal(mailAlertCandidate({...a,filename:'Invoice.pdf'},instant,from),false);
  assert.equal(mailAlertCandidate({...a,customerNames:[customer,'Other']},instant,from),true);
  assert.equal(mailAlertCandidate({...a,filename:'Werkbon.pdf',subject:'Bestelling'},instant,from),false);
  assert.equal(mailAlertCandidate({...a,customerNames:[]},instant,from),false);
  assert.equal(mailAlertCandidate({...a,receivedAt:'2026-12-06T09:00:00.000Z'},instant,from),false);
});
async function fixture(t){
  const {db,config}=await testDatabase(t,{outboundEnabled:true,bestellingAlertsEnabled:true,bestellingMailEnabled:true,
    bestellingOwnerUsername:'owner',bestellingNotifyFrom:from,bestellingAlertTemplate:'synthetic_order',bestellingAlertLanguage:'tr',
    bestellingGmailClientId:'fake',bestellingGmailClientSecret:'fake',bestellingGmailRefreshToken:'fake',
    bestellingMailSenders:[{customerName:customer,senders:['orders@example.test']}],whatsappPilotPhones:phone,whatsappToken:'fake',
    whatsappPhoneId:'1234',whatsappGraphVersion:'v99.0',whatsappAppSecret:'fake',whatsappVerifyToken:'fake',publicUrl:'https://example.test'});
  const uid=await db.createAdmin('owner','Synthetic Owner','Synthetic-password-123!');
  await db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',[phone,uid]);
  await db.transaction(c=>setBestellingPolicies(c,{id:uid},[customer]));
  const sent=[];let calls=0;
  const fetchImpl=async(url,options)=>{
    calls++;
    let result;
    if(url.includes('graph.facebook.com')){sent.push(JSON.parse(options.body));result={messages:[{id:'synthetic-'+sent.length}]};}
    else if(url.includes('oauth2.googleapis.com'))result={access_token:'fake',token_type:'Bearer'};
    else if(url.includes('/attachments/'))result={size:pdf.length,data:pdf.toString('base64url')};
    else if(url.includes('messages?'))result={messages:[{id:'mail1'},{id:'mail2'}]};
    else result={id:url.includes('/mail1?')?'mail1':'mail2',internalDate:String(Date.parse(received)),payload:{headers:[{name:'From',value:'orders@example.test'},{name:'Subject',value:'Bestelling'}],parts:[{partId:'1',mimeType:'application/pdf',filename:'Bestelling.pdf',body:{size:pdf.length,attachmentId:'attachment1'}}]}};
    return new Response(JSON.stringify(result),{status:200});
  };
  return {db,config,uid,sent,fetchImpl,calls:()=>calls};
}
const integration=(name,fn)=>test(name,{skip:!hasTestDb},fn);
integration('pausing order alerts stops polling, cancels queued notices and starts fresh on resume',async t=>{
  const f=await fixture(t),opts={instant,fetchImpl:f.fetchImpl};
  const save=(revision,disabled)=>f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    return saveWhatsAppEventSettings(c,f.db,{id:f.uid},'company',{revision,disabled},instant.toISOString());
  });
  await planBestellingAlerts(f.db,opts);
  const calls=f.calls();
  await save(0,['bestelling_received']);
  await tickBestellingAlerts(f.db,opts);
  assert.equal(f.calls(),calls);
  assert.equal((await f.db.one("SELECT COUNT(*) AS n FROM bestelling_mail_alerts WHERE status='cancelled'")).n,1);
  await save(1,[]);
  await f.db.execute("DELETE FROM bestelling_mail_alerts WHERE status='duplicate'");
  const resumed=await tickBestellingAlerts(f.db,opts);
  assert.equal(resumed.plan.examined,0,'Unseen mail older than reopening is not eligible');
  assert.equal(f.sent.length,0);
});

integration('identical forwarded PDF and concurrent cron deliver only one owner candidate alert',async t=>{
  const f=await fixture(t),opts={instant,fetchImpl:f.fetchImpl};
  await f.db.execute("INSERT INTO whatsapp_delivery_window VALUES('company',360,1260,660,1080,'2026-12-07',1,?)",[instant.toISOString()]);
  await planBestellingAlerts(f.db,opts);
  await deliverBestellingAlerts(f.db,{...opts,instant:new Date('2026-12-07T09:59:00Z')});
  assert.equal(f.sent.length,0);
  await Promise.all([tickBestellingAlerts(f.db,opts),tickBestellingAlerts(f.db,opts)]);
  await tickBestellingAlerts(f.db,opts);
  assert.equal(f.sent.length,1);
  assert.deepEqual(f.sent[0].template.components[0].parameters.map(p=>p.text),[customer,'2026-12-07']);
  assert.deepEqual((await f.db.query('SELECT status FROM bestelling_mail_alerts ORDER BY status')).map(r=>r.status),['accepted','duplicate']);
});
integration('disabled policy and missing consent prevent provider calls; revoked policy cancels queued alert',async t=>{
  const f=await fixture(t),opts={instant,fetchImpl:f.fetchImpl};
  await f.db.execute('UPDATE users SET whatsapp_opt_in=0 WHERE id=?',[f.uid]);
  await tickBestellingAlerts(f.db,opts);assert.equal(f.calls(),0);
  await f.db.execute('UPDATE users SET whatsapp_opt_in=1 WHERE id=?',[f.uid]);
  await planBestellingAlerts(f.db,opts);
  await f.db.transaction(c=>setBestellingPolicies(c,{id:f.uid},[]));
  await deliverBestellingAlerts(f.db,opts);
  assert.equal(f.sent.length,0);
  assert.ok((await f.db.query('SELECT status FROM bestelling_mail_alerts')).some(r=>r.status==='cancelled'));
});


integration('shared sender produces one generic order alert, never guesses BE or NL and does not replay a copy',async t=>{
  const f=await fixture(t),other='Synthetic NL';
  f.config.bestellingMailSenders.push({customerName:other,senders:['orders@example.test']});
  await f.db.transaction(c=>setBestellingPolicies(c,{id:f.uid},[customer,other]));
  await tickBestellingAlerts(f.db,{instant,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,1);
  assert.deepEqual(f.sent[0].template.components[0].parameters.map(p=>p.text),['Müşteri doğrulanacak','2026-12-07']);
  assert.deepEqual((await f.db.query('SELECT status FROM bestelling_mail_alerts ORDER BY status')).map(r=>r.status),['accepted','duplicate']);
  // Reducing the scope cannot turn an already notified exact document into another message.
  await f.db.transaction(c=>setBestellingPolicies(c,{id:f.uid},[other]));
  await tickBestellingAlerts(f.db,{instant,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,1);
});

integration('all shared-sender permissions revoked before delivery cancel the candidate',async t=>{
  const f=await fixture(t),other='Synthetic NL';
  f.config.bestellingMailSenders.push({customerName:other,senders:['orders@example.test']});
  await f.db.transaction(c=>setBestellingPolicies(c,{id:f.uid},[customer,other]));
  await planBestellingAlerts(f.db,{instant,fetchImpl:f.fetchImpl});
  await f.db.transaction(c=>setBestellingPolicies(c,{id:f.uid},[]));
  await deliverBestellingAlerts(f.db,{instant,fetchImpl:f.fetchImpl});
  assert.equal(f.sent.length,0);
  assert.ok((await f.db.query('SELECT status FROM bestelling_mail_alerts')).some(r=>r.status==='cancelled'));
});
