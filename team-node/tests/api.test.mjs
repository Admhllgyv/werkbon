import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createHmac, createHash } from 'node:crypto';
import { createApp } from '../src/app.mjs';
import { parseReceipt } from '../src/ocr.mjs';
import { todayAmsterdam } from '../src/api-support.mjs';
import {deliverWorkflowNotifications} from '../src/workflow-notifications.mjs';
import {localTime} from '../src/reminders.mjs';
import {applyStatuses} from '../src/whatsapp.mjs';
import { hasTestDb, testDatabase } from './helpers.mjs';

const PASSWORD = 'Test-only-password-123!';
// Synthetic fixture only: no merchant, phone, financial or personal production data.
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl6N10AAAAASUVORK5CYII=', 'base64');
const JPEG = Buffer.from('/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAABAAEDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAX/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFQEBAQAAAAAAAAAAAAAAAAAAAAb/xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oADAMBAAIRAxEAPwCfAB//2Q==', 'base64');
const RECEIPT_TEXT = 'ADM TEST SHOP\n04.12.2026\nSubtotaal 10,00\nBTW 2,10\nTOTAAL 12,10';
const BANK_TEXT = 'Detail\nVoorbeeldwinkel\n3 december 2026\n€ -16,17\nIn behandeling\nBedrag splitsen\nIk herken deze verrichting niet\nDetails van de verrichting\nBETALING DEBIT MASTERCARD VOORBEELDWINKEL';

async function fixture(t, options = {}) {
  const { db, config } = await testDatabase(t, options.config || {});
  const ownerId = await db.createAdmin('owner', 'Owner', PASSWORD);
  const recognized = options.recognize || (async raw => {
    if (!raw.equals(PNG)) throw Object.assign(new Error('Fotoğraf verisi okunamadı.'), { status: 422 });
    return { ...parseReceipt(options.ocrText || RECEIPT_TEXT), normalized: JPEG, mimeType: 'image/jpeg', originalMimeType: 'image/png' };
  });
  const app = createApp({ db, config, recognize: recognized, assistantSender: options.assistantSender, bestellingFetch: options.bestellingFetch, timewaxFetch: options.timewaxFetch, whatsappTestFetch: options.whatsappTestFetch, whatsappCheckFetch: options.whatsappCheckFetch });
  const server = app.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => new Promise(resolve => { server.closeAllConnections(); server.close(resolve); }));
  const base = `http://127.0.0.1:${server.address().port}`;
  async function request(method, url, payload, token, headers = {}) {
    const response = await fetch(base + url, { method, headers: { ...(payload === undefined ? {} : { 'Content-Type': 'application/json' }), ...(token ? { Authorization: 'Bearer ' + token } : {}), ...headers }, body: payload === undefined ? undefined : JSON.stringify(payload) });
    const bytes = Buffer.from(await response.arrayBuffer());
    let data = null; try { data = JSON.parse(bytes.toString()); } catch {}
    return { status: response.status, data, headers: response.headers, bytes };
  }
  async function login(username, password = PASSWORD) {
    const result = await request('POST', '/api/login', { username, password });
    assert.equal(result.status, 200, JSON.stringify(result.data));
    return result.data.token;
  }
  const admin = await login('owner');
  const project = await request('POST', '/api/admin/projects', { code: 'TEST', name: 'Test Project', city: 'Groningen' }, admin);
  assert.equal(project.status, 200, JSON.stringify(project.data));
  const pid = project.data.project.id;
  const created = await request('POST', '/api/admin/users', { username: 'employee', name: 'Çalışan', password: PASSWORD, role: 'employee', phone: '+32470000001', projectIds: [pid] }, admin);
  assert.equal(created.status, 200, JSON.stringify(created.data));
  const uid = created.data.user.id, employee = await login('employee');
  function entryBody(changes = {}) { return { clientId: 'client-id-001', workDate: '2026-12-07', projectId: pid, start: '07:00', end: '17:00', breakMinutes: 30, receiptIds: [], note: '', status: 'submitted', ...changes }; }
  async function entry(changes = {}) {
    const result = await request('POST', '/api/entries', entryBody(changes), employee);
    assert.equal(result.status, 200, JSON.stringify(result.data));
    return result.data.entry;
  }
  async function upload() {
    const result = await request('POST', '/api/receipts', { imageBase64: PNG.toString('base64'), mimeType: 'image/png', fileName: 'synthetic.png' }, employee);
    assert.equal(result.status, 200, JSON.stringify(result.data)); return result.data.receipt;
  }
  return { db, config, app, server, base, request, login, ownerId, admin, employee, uid, pid, entry, entryBody, upload };
}
const integration = (name, fn) => test(name, { skip: !hasTestDb }, fn);

integration('WhatsApp workflow settings are admin-only and company and employee choices remain independent', async t=>{
  const f=await fixture(t),base='/api/admin/whatsapp-event-settings/';
  const get=(scope,token=f.admin)=>f.request('GET',base+scope,undefined,token);
  const save=(scope,disabled,revision=0,token=f.admin)=>f.request('PUT',base+scope,{disabled,revision},token);
  assert.equal((await get(f.uid,f.employee)).status,403);
  assert.equal((await save('company',['work_approved'],0,f.employee)).status,403);
  assert.equal((await get('bad-scope')).status,404);
  assert.equal((await get(f.ownerId)).status,404);
  assert.equal((await save(f.uid,['bestelling_received'])).status,422);
  assert.equal((await save('company',['work_approved','work_approved'])).status,422);
  const first=(await get(f.uid)).data;
  assert.deepEqual(first.events.map(event=>event.key),
    ['work_approved','work_returned','work_cancelled','work_received','signature_missing','leave_decision','weekly_missing']);
  assert.ok(first.events.every(event=>event.enabled&&event.companyEnabled));
  assert.equal((await save('company',['work_approved'])).status,200);
  assert.equal((await save('company',[])).status,409);
  assert.equal((await save(f.uid,['signature_missing'])).status,200);
  const own=(await get(f.uid)).data;
  assert.deepEqual(own.events.find(event=>event.key==='work_approved'),{key:'work_approved',enabled:true,companyEnabled:false});
  assert.deepEqual(own.events.find(event=>event.key==='signature_missing'),{key:'signature_missing',enabled:false,companyEnabled:true});
  assert.equal((await save('company',[],1)).status,200);
  assert.equal((await get(f.uid)).data.events.find(event=>event.key==='signature_missing').enabled,false);
  const company=(await get('company')).data;
  assert.equal((await save('company',company.events.map(event=>event.key),company.revision)).status,200);
  assert.ok((await get(f.uid)).data.events.every(event=>!event.companyEnabled));
});

integration('personal shift message choices are independent and older APK saves preserve them', async t => {
  const f=await fixture(t);
  const timing={advanceStartMinutes:30,advanceEndMinutes:null,retryMinutes:120,ownerAlertMinutes:null};
  const save=(value,revision=0)=>f.request('PUT','/api/admin/reminder-schedules/'+f.uid,
    {revision,useDefault:false,timing:value},f.admin);
  for(const mutedMessages of [['start_retry','start_retry'],['end_advance'],null])
    assert.equal((await save({...timing,mutedMessages})).status,422);
  const result=await save({...timing,mutedMessages:['end_question','start_retry']});
  assert.equal(result.status,200);
  const worker=data=>data.workers.find(row=>row.scopeId===f.uid);
  assert.deepEqual(worker(result.data).timing.mutedMessages,['start_retry','end_question']);
  assert.deepEqual(worker(result.data).preview,{
    start:[{kind:'advance',time:'06:30'},{kind:'question',time:'07:00'}],
    end:[{kind:'retry',time:'17:45'}],
  });
  assert.deepEqual(result.data.standard.preview.end,[{kind:'question',time:'15:45'},{kind:'retry',time:'17:45'}]);
  const old=await save({...timing,retryMinutes:90},1);
  assert.equal(old.status,200);
  assert.deepEqual(worker(old.data).timing.mutedMessages,['start_retry','end_question']);
  const cleared=await save({...timing,mutedMessages:[]},2);
  assert.equal(cleared.status,200);
  assert.deepEqual(worker(cleared.data).timing.mutedMessages,[]);
});

integration('company WhatsApp hours are admin-only, revision checked and scheduled for the next local date', async t => {
  const f = await fixture(t);
  const route = '/api/admin/whatsapp-window';
  const get = () => f.request('GET', route, undefined, f.admin);
  const save = (start, end, revision = 0) => f.request('PUT', route, {start, end, revision}, f.admin);
  assert.equal((await f.request('GET', route, undefined, f.employee)).status, 403);
  assert.equal((await f.request('PUT', route, {start:'08:00',end:'19:00',revision:0}, f.employee)).status, 403);
  assert.deepEqual((await get()).data.current, {start:'06:00',end:'21:00'});
  assert.equal((await save('20:00', '06:00')).status, 422);
  assert.equal((await save('25:00', '26:00')).status, 422);
  assert.equal((await save('08:00', '08:00')).status, 422);
  assert.equal((await save('08:00', '18:00')).status, 200);
  assert.equal((await save('09:00', '12:00')).status, 409);
  const next = await save('08:30', '12:00', 1);
  assert.equal(next.status, 200);
  assert.deepEqual(next.data.current,{start:'06:00',end:'21:00'});
  assert.deepEqual(next.data.planned,{start:'08:30',end:'12:00'});
  assert.ok(next.data.effectiveFrom>next.data.today);
  const schedules = await f.request('GET','/api/admin/reminder-schedules',undefined,f.admin);
  assert.equal(schedules.status,200);
  assert.ok(schedules.data.standard.effectivePreview.start.some(event=>event.time==='07:00'));
  assert.ok(schedules.data.standard.preview.start.every(event=>event.time>='08:30'&&event.time<'12:00'));
});

integration('WhatsApp template drafts are private, localized, revision checked and independent of dispatch', async t => {
  const f = await fixture(t, {config: {
    whatsappLocaleTemplates: {nl: {name: 'synthetic_hours', language: 'nl'}},
    bestellingAlertTemplate: 'synthetic_orders', bestellingAlertLanguage: 'nl',
  }});
  const base = '/api/admin/whatsapp-templates';
  const read = locale => f.request('GET', base + '/' + locale, undefined, f.admin);
  const put = (locale, kind, message, revision = 0, state = 'draft', token = f.admin) =>
    f.request('PUT', [base, locale, kind].join('/'), {message, revision, state}, token);
  const select = (response, kind = 'start_question') => response.data.templates.find(x => x.kind === kind);
  assert.equal((await f.request('GET', base + '/nl', undefined, f.employee)).status, 403);
  assert.equal((await f.request('GET', base + '/nl')).status, 401);
  assert.equal((await put('nl', 'start_question', 'Test', 0, 'draft', f.employee)).status, 403);
  assert.equal((await read('zz')).status, 404);
  assert.equal((await put('nl', 'unknown', 'Test')).status, 404);
  const initial = await read('nl');
  assert.equal(initial.status, 200);
  assert.equal(initial.data.templates.length, 21);
  assert.deepEqual(select(initial).configured, {name: 'synthetic_hours', language: 'nl'});
  assert.deepEqual(select(initial, 'bestelling_received').configured, {name: 'synthetic_orders', language: 'nl'});
  assert.equal(select(await read('en')).configured, null);
  assert.equal((await put('nl', 'start_question', 'Hello @musteri')).status, 422);
  assert.equal((await put('nl', 'start_question', ' ', 0, 'pending_review')).status, 422);
  assert.equal((await put('nl', 'start_question', 'Hello', 0, 'approved')).status, 422);
  const message = 'Hallo @isim\n@mesaj · @portal';
  const writes = await Promise.all([
    put('nl', 'start_question', message.replace('\n', '\r\n'), 0, 'pending_review'),
    put('nl', 'start_question', message, 0, 'pending_review'),
  ]);
  assert.deepEqual(writes.map(r => r.status).sort(), [200, 409]);
  const recorded = select(await read('nl'));
  assert.deepEqual([recorded.message, recorded.revision, recorded.state], [message, 1, 'pending_review']);
  assert.deepEqual(recorded.configured, select(initial).configured);
  assert.equal(select(await read('en')).message, '');
  const audit = await f.db.one("SELECT details FROM audit WHERE action='whatsapp_template_draft_saved'");
  assert.doesNotMatch(audit.details, /Hallo|synthetic_hours/);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM reminders')).n), 0);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM workflow_notifications')).n), 0);
  assert.equal((await put('nl', 'start_question', '', 1)).status, 200);
  assert.deepEqual([select(await read('nl')).message, select(await read('nl')).revision], ['', 2]);
});

integration('daily and weekly manager summaries use approved local slots and link to private current totals',async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{outboundEnabled:true,whatsappManagerSummariesEnabled:true,whatsappManagerSummaryAppLinks:true,
    whatsappManagerSummaryAdmin:'owner',whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',
    whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappManagerSummaryTemplates:{daily:{en:{name:'synthetic_daily_en',language:'en'}},weekly:{en:{name:'synthetic_weekly_en',language:'en'}}},
  }});
  await f.db.execute("UPDATE users SET phone=?,whatsapp_opt_in=1,preferred_language='en' WHERE id=?",[phone,f.ownerId]);
  const url='/api/admin/whatsapp-manager-summaries';
  const load=(token=f.admin)=>f.request('GET',url,undefined,token);
  const save=(mode,payload,token=f.admin)=>f.request('PUT',url+'/'+mode,payload,token);
  assert.equal((await load(f.employee)).status,403);
  const {schedules}= (await load()).data;
  assert.ok(schedules.every(row=>!row.current.enabled));
  const daily={enabled:true,weekday:0,clock:'19:00',revision:0};
  assert.equal((await save('daily',daily,f.employee)).status,403);
  assert.equal((await save('daily',{...daily,clock:'21:00'})).status,422);
  const activated=await save('daily',daily);
  assert.equal(activated.status,200,JSON.stringify(activated.data));
  assert.equal((await save('daily',daily)).status,409);
  const setting=activated.data.schedules[0];
  assert.equal(setting.current.enabled,false);
  const {effectiveFrom:day}=setting,weekday=(new Date(day+'T00:00:00Z').getUTCDay()+6)%7+1;
  assert.equal((await save('weekly',{...daily,weekday})).status,200);
  const confirmed=await f.entry({workDate:day,end:'11:00'});
  assert.equal((await f.request('POST','/api/admin/entries/'+confirmed.id+'/approve',{revision:1},f.admin)).status,200);
  await f.db.execute("INSERT INTO apk_work(source_id,user_id,project_id,work_date,`start`,`end`,break_minutes,rate_cents,updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
    ['team:'+confirmed.id,f.uid,f.pid,day,'07:00','11:00',30,1600,new Date().toISOString()]);
  await f.entry({workDate:day,start:'12:00',note:'Synthetic private note',clientId:'summary-pending-work'});
  const sent=[];
  const fetchImpl=async(_url,options)=>{
    sent.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-summary-'+sent.length}]})};
  };
  await deliverWorkflowNotifications(f.db,{instant:localTime(setting.today,19),fetchImpl});
  await deliverWorkflowNotifications(f.db,{instant:localTime(day,18,59),fetchImpl});
  assert.equal(sent.length,0);
  await Promise.all([0,1].map(()=>deliverWorkflowNotifications(f.db,{instant:localTime(day,19),fetchImpl})));
  assert.equal(sent.length,2);
  for(const [mode,template] of [['daily','synthetic_daily_en'],['weekly','synthetic_weekly_en']]){
    const message=sent.find(item=>item.template.name===template);
    assert.equal(message.to,phone.slice(1));
    assert.equal(message.template.language.code,'en');
    const link=new URL(message.template.components[0].parameters[1].text),id=link.pathname.split('/').at(-1);
    const landing=await f.request('GET',link.pathname);
    assert.match(landing.bytes.toString(),/adm-werkbon:\/\/summary\//);
    assert.doesNotMatch(landing.bytes.toString(),/Synthetic|private note/);
    const target='/api/admin/whatsapp-manager-summary/'+id;
    assert.equal((await f.request('GET',target,undefined,f.employee)).status,403);
    const response=await f.request('GET',target,undefined,f.admin);
    assert.equal(response.status,200,JSON.stringify(response.data));
    const {summary}=response.data;
    assert.equal(summary.mode,mode);
    assert.equal(summary.end,day);
    assert.equal(summary.confirmedWork,1);
    assert.equal(summary.pendingWork,1);
    assert.equal(summary.minutes,210);
  }
  assert.doesNotMatch(JSON.stringify(sent),/Synthetic private note|1600|07:00/);
  assert.equal((await save('daily',{...daily,enabled:false,revision:1})).status,200);
});

integration('portal submission receipts honor consent, pending revisions, event switches and the local window', async t=>{
  const f=await fixture(t,{config:{
    outboundEnabled:true,whatsappWorkReceivedEnabled:true,whatsappPilotPhones:'+32470000001',
    whatsappToken:'synthetic',whatsappPhoneId:'1234',whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',
    whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappWorkReceivedTemplates:{en:{name:'synthetic_received_en',language:'en'}},
  }});
  const sync={workers:[{name:'Synthetic worker',userId:f.uid,rateCents:2000}],
    projects:[{sourceKey:'synthetic-project',code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic customer'}],work:[],
    customerWorkflows:[{customerName:'Synthetic customer',signatureRequired:false,signatureReminder:false,whatsappUpdates:true}]};
  assert.equal((await f.request('PUT','/api/admin/apk-sync',sync,f.admin)).status,200);
  const outbox=()=>f.db.query("SELECT entry_id,entry_revision,status FROM workflow_notifications WHERE event='received'");
  const create=(day,extra={})=>f.entry({clientId:'received-'+day,workDate:day,...extra});
  const edit=(row,extra={})=>f.request('PUT','/api/entries/'+row.id,
    f.entryBody({clientId:row.clientId,workDate:row.workDate,revision:row.revision,...extra}),f.employee);
  await create('2026-12-01');
  assert.deepEqual(await outbox(),[]);
  assert.equal((await f.request('PUT','/api/profile',{preferredLanguage:'nl',whatsappOptIn:true},f.employee)).status,200);
  const draft=await create('2026-12-02',{status:'draft',end:null});
  assert.deepEqual(await outbox(),[]);
  const submitted=await edit(draft,{note:'Synthetic private note'});
  assert.equal(submitted.status,200,JSON.stringify(submitted.data));
  const updated=await edit(submitted.data.entry,{end:'16:00',note:'Synthetic private correction'});
  assert.equal(updated.status,200,JSON.stringify(updated.data));
  assert.deepEqual(await outbox(),[{entry_id:draft.id,entry_revision:updated.data.entry.revision,status:'pending'}]);
  const messages=[];
  const fetchImpl=async(_url,options)=>{
    messages.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-received-'+messages.length}]})};
  };
  const deliver=async(hour='12')=>{
    await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-08T02:00:00.000Z' WHERE status IN ('pending','waiting_setup')");
    await deliverWorkflowNotifications(f.db,{instant:new Date(`2026-12-08T${hour}:00:00.000Z`),fetchImpl});
  };
  await deliver('03');
  assert.equal((await outbox())[0].status,'pending');
  await deliver();
  assert.equal((await outbox())[0].status,'waiting_setup');
  assert.deepEqual(messages,[]);
  f.config.whatsappWorkReceivedTemplates.nl={name:'synthetic_received_nl',language:'nl'};
  const reviewed=await create('2026-12-03');
  assert.equal((await f.request('POST','/api/admin/entries/'+reviewed.id+'/approve',{revision:reviewed.revision},f.admin)).status,200);
  await deliver();await deliver();
  assert.equal((await outbox()).find(row=>row.entry_id===reviewed.id).status,'cancelled');
  assert.equal(messages.length,1);
  assert.equal(messages[0].to,'32470000001');
  assert.equal(messages[0].template.name,'synthetic_received_nl');
  assert.deepEqual(messages[0].template.components[0].parameters.map(p=>p.text),['2026-12-02','https://example.test']);
  const alreadySent=await edit(updated.data.entry,{end:'16:30'});
  assert.equal(alreadySent.status,200);
  assert.equal((await outbox()).filter(row=>row.entry_id===draft.id).length,1);
  const stopped=await create('2026-12-04');
  assert.equal((await f.request('PUT','/api/admin/whatsapp-event-settings/'+f.uid,{disabled:['work_received'],revision:0},f.admin)).status,200);
  await deliver();
  assert.equal((await outbox()).find(row=>row.entry_id===stopped.id).status,'cancelled');
  await create('2026-12-05');
  assert.equal((await outbox()).length,3);
  assert.equal(messages.length,1);
});

integration('weekly missing work follows the local configured slot and sends only missing non-exempt days once', async t=>{
  const f=await fixture(t,{config:{
    outboundEnabled:true,whatsappWeeklyMissingEnabled:true,
    whatsappPilotPhones:'+32470000001',whatsappToken:'synthetic',whatsappPhoneId:'1234',whatsappGraphVersion:'v99.0',
    whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappWeeklyMissingTemplates:{en:{name:'synthetic_weekly_en',language:'en'}},
  }});
  await f.db.execute("INSERT INTO whatsapp_weekly_missing VALUES('company',5,'17:45',4,'18:20','2026-12-01',1,'2026-11-30T12:00:00.000Z')");
  const consent=await f.request('PUT','/api/profile',{preferredLanguage:'nl',whatsappOptIn:true},f.employee);
  assert.equal(consent.status,200);
  await f.entry({clientId:'weekly-complete-record',workDate:'2026-11-30'});
  assert.equal((await f.request('POST','/api/absence',{workDate:'2026-12-01'},f.employee)).status,200);
  const leave=await f.request('POST','/api/leave',{
    clientId:'weekly-leave-exempt',startDate:'2026-12-02',endDate:'2026-12-02',kind:'leave',note:''},f.employee);
  assert.equal(leave.status,200,JSON.stringify(leave.data));
  assert.equal((await f.request('POST','/api/admin/leave/'+leave.data.request.id+'/decide',
    {revision:1,decision:'approved',reason:''},f.admin)).status,200);
  const outbox=()=>f.db.query("SELECT id,status FROM workflow_notifications WHERE event='weekly_missing' ORDER BY created_at");
  const messages=[];
  const fetchImpl=async(_url,options)=>{
    messages.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-weekly-'+messages.length}]})};
  };
  const deliver=instant=>deliverWorkflowNotifications(f.db,{instant,fetchImpl});
  await deliver('2026-12-02T18:00:00Z');
  await deliver('2026-12-03T17:19:00Z');
  await deliver('2026-12-03T20:00:00Z');
  assert.deepEqual(await outbox(),[]);
  await deliver('2026-12-03T17:20:00Z');
  assert.deepEqual((await outbox()).map(n=>n.status),['waiting_setup']);
  assert.deepEqual(messages,[]);
  f.config.whatsappWeeklyMissingTemplates.nl={name:'synthetic_weekly_nl',language:'nl'};
  await Promise.all([deliver('2026-12-03T17:24:00Z'),deliver('2026-12-03T17:24:00Z')]);
  await deliver('2026-12-03T18:00:00Z');
  assert.deepEqual((await outbox()).map(n=>n.status),['accepted']);
  assert.equal(messages.length,1);
  assert.equal(messages[0].template.name,'synthetic_weekly_nl');
  assert.deepEqual(messages[0].template.components[0].parameters.map(p=>p.text),['2026-12-03','https://example.test']);
  delete f.config.whatsappWeeklyMissingTemplates.nl;
  await deliver('2026-12-10T17:20:00Z');
  assert.deepEqual((await outbox()).map(n=>n.status),['accepted','waiting_setup']);
  assert.equal((await f.request('PUT','/api/admin/whatsapp-event-settings/'+f.uid,{disabled:['weekly_missing'],revision:0},f.admin)).status,200);
  assert.deepEqual((await outbox()).map(n=>n.status),['accepted','cancelled']);
  await deliver('2026-12-10T18:00:00Z');
  assert.equal(messages.length,1);
});

integration('weekly reminder timing is admin-only and uses the next local date with revision checks',async t=>{
  const f=await fixture(t),route='/api/admin/whatsapp-weekly-missing';
  const save=(value,token=f.admin)=>f.request('PUT',route,{revision:0,weekday:4,clock:'18:20',...value},token);
  assert.equal((await f.request('GET',route,undefined,f.employee)).status,403);
  assert.equal((await save({},f.employee)).status,403);
  assert.equal((await save({weekday:0})).status,422);
  assert.equal((await save({clock:'25:00'})).status,422);
  assert.equal((await save({clock:'21:00'})).status,422);
  const first=await save({});
  assert.equal(first.status,200,JSON.stringify(first.data));
  assert.deepEqual(first.data.current,{weekday:5,clock:'17:45'});
  assert.deepEqual(first.data.planned,{weekday:4,clock:'18:20'});
  assert.ok(first.data.effectiveFrom>first.data.today);
  assert.equal((await save({})).status,409);
  const next=await save({revision:1,weekday:6,clock:'19:30'});
  assert.equal(next.status,200);
  assert.deepEqual(next.data.current,first.data.current);
  assert.deepEqual(next.data.planned,{weekday:6,clock:'19:30'});
  assert.deepEqual((await f.request('GET',route,undefined,f.admin)).data,next.data);
});

integration('new correction alerts use one consenting manager and a private exact APK link',async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{
    outboundEnabled:true,whatsappCorrectionRequestEnabled:true,whatsappCorrectionRequestAppLinks:true,
    whatsappCorrectionRequestAdmin:'owner',whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',
    whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappCorrectionRequestTemplates:{tr:{name:'synthetic_correction_tr',language:'tr'}},
  }});
  await f.db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',[phone,f.ownerId]);
  const make=async(day,action)=>{
    const entry=await f.entry({clientId:'correction-alert-'+day,workDate:day});
    const reviewed=await f.request('POST','/api/admin/entries/'+entry.id+'/approve',{revision:entry.revision},f.admin);
    assert.equal(reviewed.status,200,JSON.stringify(reviewed.data));
    const body={targetType:'work',targetId:entry.id,revision:reviewed.data.entry.revision,action,reason:'Synthetic private correction reason'};
    const first=await f.request('POST','/api/correction-requests',body,f.employee);
    assert.equal(first.status,200,JSON.stringify(first.data));
    const repeated=await f.request('POST','/api/correction-requests',body,f.employee);
    assert.equal(repeated.data.request.id,first.data.request.id);
    return first.data.request;
  };
  const created=await make('2026-12-01','edit');
  const closed=await make('2026-12-02','cancel');
  const paths=id=>['/open/correction/'+id,'/api/admin/correction-requests/'+id];
  const [publicPage,protectedPage]=paths(created.id);
  const landing=await f.request('GET',publicPage);
  assert.equal(landing.status,200);
  assert.match(landing.bytes.toString(),new RegExp(`adm-werkbon://correction/${created.id}\\?origin=https%3A%2F%2Fexample.test`));
  assert.doesNotMatch(landing.bytes.toString(),/Synthetic private correction reason|2026-12-01/);
  assert.equal((await f.request('GET',protectedPage)).status,401);
  assert.equal((await f.request('GET',protectedPage,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',protectedPage,undefined,undefined,{Cookie:'adm_session='+f.admin})).status,403);
  assert.equal((await f.request('GET',protectedPage,undefined,f.admin)).data.request.id,created.id);
  assert.equal((await f.request('POST',paths(closed.id)[1]+'/decision',{decision:'declined',reason:'Synthetic private decision'},f.admin)).status,200);
  assert.equal((await f.request('GET',paths(closed.id)[1],undefined,f.admin)).status,404);
  const messages=[];
  const fetchImpl=async(_url,options)=>{
    messages.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-correction-'+messages.length}]})};
  };
  await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-08T10:00:00.000Z'");
  await deliverWorkflowNotifications(f.db,{instant:'2026-12-08T12:00:00Z',fetchImpl});
  await deliverWorkflowNotifications(f.db,{instant:'2026-12-08T12:05:00Z',fetchImpl});
  assert.equal(messages.length,1);
  assert.equal(messages[0].to,phone.slice(1));
  assert.equal(messages[0].template.name,'synthetic_correction_tr');
  assert.equal(messages[0].template.components[0].parameters[1].text,'https://example.test'+publicPage);
  assert.doesNotMatch(JSON.stringify(messages),/Synthetic private|2026-12-01|2026-12-02/);
  assert.deepEqual((await f.db.query("SELECT status FROM workflow_notifications WHERE event='correction_req' ORDER BY status")).map(row=>row.status),['accepted','cancelled']);
});

integration('new work manager alerts follow the current employee submission and keep work details in the APK',async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{outboundEnabled:true,whatsappManagerWorkEnabled:true,whatsappManagerWorkAppLinks:true,
    whatsappManagerWorkAdmin:'owner',whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',
    whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappManagerWorkTemplates:{tr:{name:'synthetic_manager_work',language:'tr'}},
  }});
  await f.db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',[phone,f.ownerId]);
  const draft=await f.entry({clientId:'manager-portal-draft',workDate:'2026-12-01',status:'draft',end:null});
  const outbox=()=>f.db.query("SELECT entry_id,entry_revision,status FROM workflow_notifications WHERE event='work_submitted'");
  assert.deepEqual(await outbox(),[]);
  const edit=(row,extra={})=>f.request('PUT','/api/entries/'+row.id,
    f.entryBody({clientId:row.clientId,workDate:row.workDate,revision:row.revision,...extra}),f.employee);
  const submitted=await edit(draft,{note:'Synthetic private work note'});
  assert.equal(submitted.status,200,JSON.stringify(submitted.data));
  const updated=await edit(submitted.data.entry,{end:'16:00',note:'Synthetic private work note'});
  assert.equal(updated.status,200);
  assert.deepEqual(await outbox(),[{entry_id:draft.id,entry_revision:updated.data.entry.revision,status:'pending'}]);
  const reviewed=await f.entry({clientId:'manager-reviewed-work',workDate:'2026-12-02'});
  assert.equal((await f.request('POST','/api/admin/entries/'+reviewed.id+'/approve',{revision:reviewed.revision},f.admin)).status,200);
  const signedDraft=await f.entry({clientId:'manager-signed-draft',workDate:'2026-12-03',status:'draft'});
  const signedDay=signedDraft.workDate,range={projectId:f.pid,startDate:signedDay,endDate:signedDay};
  const signedPreview=await f.request('GET','/api/period-signatures/preview?'+new URLSearchParams(range),undefined,f.employee);
  assert.equal(signedPreview.status,200,JSON.stringify(signedPreview.data));
  const sharp=(await import('sharp')).default;
  const png=await sharp(Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="300" height="100"><path d="M20 70 L60 30 L120 60 L200 25" stroke="black" stroke-width="4" fill="none"/></svg>')).png().toBuffer();
  const signed=await f.request('POST','/api/period-signatures',{...range,previewHash:signedPreview.data.previewHash,revision:null,
    signerName:'Synthetic signer',imageBase64:'data:image/png;base64,'+png.toString('base64')},f.employee);
  assert.equal(signed.status,200,JSON.stringify(signed.data));
  assert.deepEqual((await outbox()).find(item=>item.entry_id===signedDraft.id),{entry_id:signedDraft.id,entry_revision:2,status:'pending'});
  const exact='/api/admin/entries/'+draft.id;
  assert.equal((await f.request('GET',exact,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',exact,undefined,undefined,{Cookie:'adm_session='+f.admin})).status,403);
  assert.equal((await f.request('GET',exact,undefined,f.admin)).data.entry.revision,updated.data.entry.revision);
  assert.equal((await f.request('GET','/api/admin/entries/'+reviewed.id,undefined,f.admin)).status,404);
  const landing=await f.request('GET','/open/work/'+draft.id);
  assert.equal(landing.status,200);
  assert.match(landing.bytes.toString(),new RegExp(`adm-werkbon://work/${draft.id}\\?origin=`));
  assert.doesNotMatch(landing.bytes.toString(),/Synthetic private work note|2026-12-01/);
  const messages=[];
  const fetchImpl=async(_url,options)=>{
    messages.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-manager-work-'+messages.length}]})};
  };
  await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-08T10:00:00.000Z'");
  await deliverWorkflowNotifications(f.db,{instant:'2026-12-08T12:00:00Z',fetchImpl});
  await deliverWorkflowNotifications(f.db,{instant:'2026-12-08T12:05:00Z',fetchImpl});
  assert.equal(messages.length,2);
  assert.ok(messages.every(msg=>msg.to===phone.slice(1)&&msg.template.name==='synthetic_manager_work'));
  assert.deepEqual(messages.map(msg=>msg.template.components[0].parameters[1].text).sort(),
    [draft.id,signedDraft.id].map(id=>'https://example.test/open/work/'+id).sort());
  assert.doesNotMatch(JSON.stringify(messages),/Synthetic private work note|2026-12-01|17:00/);
  assert.equal((await outbox()).find(item=>item.entry_id===reviewed.id).status,'cancelled');
});

integration('manager missing-work alerts use only due unresolved reminder evidence',async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{outboundEnabled:true,whatsappManagerMissingEnabled:true,whatsappManagerMissingAppLinks:true,
    whatsappManagerMissingAdmin:'owner',whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',
    whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappManagerMissingTemplates:{en:{name:'synthetic_missing_en',language:'en'}},
  }});
  await f.db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',[phone,f.ownerId]);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee)).status,200);
  const day='2026-12-08',stamp=day+'T10:00:00.000Z',start='a'.repeat(32),end='b'.repeat(32),future='c'.repeat(32);
  for(const [id,phase,due,cycle] of [[start,'start',stamp,'synthetic-start'],[end,'end',stamp,'synthetic-end'],[future,'end',day+'T19:00:00.000Z','synthetic-future']]){
    await f.db.execute("INSERT INTO reminders(id,user_id,work_date,phase,stage,due_at,cycle,status,detail,created_at,updated_at) VALUES(?,?,?,?,3,?,?,'alert','',?,?)",[id,f.uid,day,phase,due,cycle,stamp,stamp]);
  }
  const detail=id=>'/api/admin/reminders/'+id+'/alert';
  assert.equal((await f.request('GET',detail(end),undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',detail(end),undefined,undefined,{Cookie:'adm_session='+f.admin})).status,403);
  assert.equal((await f.request('GET',detail(end),undefined,f.admin)).data.alert.id,end);
  const messages=[];
  const fetchImpl=async(_url,options)=>{
    messages.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-missing-notice-'+messages.length}]})};
  };
  const deliver=clock=>deliverWorkflowNotifications(f.db,{instant:`${day}T${clock}:00Z`,fetchImpl});
  const outbox=()=>f.db.query("SELECT entry_id,status FROM workflow_notifications WHERE event='missing_work' ORDER BY entry_id");
  await deliver('12:00');
  assert.deepEqual(await outbox(),[{entry_id:start,status:'waiting_setup'},{entry_id:end,status:'waiting_setup'}]);
  assert.deepEqual(messages,[]);
  assert.equal((await f.request('POST','/api/admin/reminders/'+start+'/resolve',{},f.admin)).status,200);
  assert.equal((await f.request('GET',detail(start),undefined,f.admin)).status,404);
  f.config.whatsappManagerMissingTemplates.tr={name:'synthetic_missing_tr',language:'tr'};
  await deliver('12:05');await deliver('12:10');
  assert.deepEqual(await outbox(),[{entry_id:start,status:'cancelled'},{entry_id:end,status:'accepted'}]);
  assert.equal(messages.length,1);
  assert.equal(messages[0].to,phone.slice(1));
  assert.equal(messages[0].template.name,'synthetic_missing_tr');
  assert.equal(messages[0].template.components[0].parameters[1].text,'https://example.test/open/missing/'+end);
  assert.doesNotMatch(JSON.stringify(messages),/Çalışan|2026-12-08|32470000001/);
});

integration('leave decisions use only their own approved language, honor consent and revisions, and never leak notes', async t=>{
  const f=await fixture(t,{config:{
    outboundEnabled:true,whatsappLeaveDecisionEnabled:true,whatsappWorkflowEnabled:false,
    whatsappPilotPhones:'+32470000001',whatsappToken:'synthetic',whatsappPhoneId:'1234',
    whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',
    publicUrl:'https://example.test',whatsappWorkflowTemplates:{nl:{name:'wrong_work_template',language:'nl'}},
    whatsappLeaveDecisionTemplates:{en:{name:'synthetic_leave_en',language:'en'}},
  }});
  const status=async()=>(await f.request('GET','/api/admin/whatsapp-status',undefined,f.admin)).data;
  assert.equal((await status()).leaveDecisionConfigured,true);
  assert.equal((await status()).workflowEnabled,false);
  assert.equal((await status()).languages.find(lang=>lang.code==='nl').leaveDecisionTemplateConfigured,false);
  const profile=(payload)=>f.request('PUT','/api/profile',payload,f.employee);
  const newLeave=async(day)=>{
    const body={clientId:'test-leave-'+day,startDate:day,endDate:day,kind:'sick',note:'Synthetic private health detail'};
    const res=await f.request('POST','/api/leave',body,f.employee);
    assert.equal(res.status,200,JSON.stringify(res.data));
    return {body, row:res.data.request};
  };
  const decide=(row,decision)=>f.request('POST','/api/admin/leave/'+row.id+'/decide',
    {revision:row.revision,decision,reason:'Synthetic private decision explanation'},f.admin);
  const counts=async()=>Number((await f.db.one('SELECT COUNT(*) AS n FROM workflow_notifications')).n);
  const instant=new Date('2026-12-10T12:00:00.000Z');
  const sent=[];
  const fetchImpl=async(_url,options)=>{
    const id='synthetic-leave-message-'+(sent.length+1);
    sent.push(JSON.parse(options.body));
    await applyStatuses(f.db,[{id,state:'delivered',timestamp:'123'}]);
    return {ok:true,json:async()=>({messages:[{id}]})};
  };
  const deliver=async()=>{
    await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-10T10:00:00.000Z' WHERE status IN ('pending','waiting_setup')");
    await deliverWorkflowNotifications(f.db,{instant,fetchImpl});
  };
  const unconsented=await newLeave('2026-12-20');
  assert.equal((await decide(unconsented.row,'approved')).status,200);
  assert.equal(await counts(),0);
  assert.equal((await profile({preferredLanguage:'nl',whatsappOptIn:true})).status,200);
  const approved=await newLeave('2026-12-21');
  assert.equal(await counts(),0);
  assert.equal((await decide(approved.row,'approved')).status,200);
  assert.equal((await decide(approved.row,'approved')).status,409);
  await deliver();
  assert.equal(sent.length,0);
  assert.equal((await f.db.one('SELECT status FROM workflow_notifications')).status,'waiting_setup');
  f.config.whatsappLeaveDecisionTemplates.nl={name:'synthetic_leave_nl',language:'nl'};
  const denied=await newLeave('2026-12-22');
  assert.equal((await decide(denied.row,'rejected')).status,200);
  await deliver();await deliver();
  assert.equal(sent.length,2);
  assert.ok(sent.every(payload=>payload.template.name==='synthetic_leave_nl'&&payload.to==='32470000001'));
  const messages=sent.map(payload=>payload.template.components[0].parameters.map(item=>item.text));
  assert.deepEqual(messages.sort(),[
    ['2026-12-21','Uw verlofaanvraag is goedgekeurd','https://example.test'],
    ['2026-12-22','Uw verlofaanvraag is afgewezen','https://example.test'],
  ]);
  assert.doesNotMatch(JSON.stringify(sent),/health detail|decision explanation|sick|wrong_work_template/);
  assert.ok((await f.db.query('SELECT status FROM workflow_notifications')).every(row=>row.status==='delivered'));
  const changed=await newLeave('2026-12-23');
  const decision=await decide(changed.row,'rejected');assert.equal(decision.status,200);
  assert.equal((await f.request('PUT','/api/leave/'+changed.row.id,{...changed.body,startDate:'2026-12-24',endDate:'2026-12-24',revision:decision.data.request.revision},f.employee)).status,200);
  await deliver();
  assert.equal((await f.db.one('SELECT status FROM workflow_notifications WHERE entry_id=?',[changed.row.id])).status,'cancelled');
  const paused=await newLeave('2026-12-25');
  assert.equal((await decide(paused.row,'approved')).status,200);
  assert.equal((await f.request('PUT','/api/admin/whatsapp-event-settings/'+f.uid,{disabled:['leave_decision'],revision:0},f.admin)).status,200);
  await deliver();
  assert.equal((await f.db.one('SELECT status FROM workflow_notifications WHERE entry_id=?',[paused.row.id])).status,'cancelled');
  assert.equal(sent.length,2);
});

integration('new leave alerts reach only the named consenting manager and contain no employee details', async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{
    outboundEnabled:true,whatsappLeaveRequestEnabled:true,whatsappLeaveRequestAdmin:'owner',
    whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',whatsappGraphVersion:'v99.0',
    whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappLeaveRequestTemplates:{tr:{name:'synthetic_leave_alert',language:'tr'}},
  }});
  const status=async()=>(await f.request('GET','/api/admin/whatsapp-status',undefined,f.admin)).data;
  const write=(day,body={})=>f.request('POST','/api/leave',{
    clientId:'manager-leave-'+day,startDate:day,endDate:day,kind:'sick',note:'Synthetic private health detail',...body,
  },f.employee);
  const request=async day=>{
    const r=await write(day);assert.equal(r.status,200,JSON.stringify(r.data));return r.data.request;
  };
  const rows=()=>f.db.query("SELECT * FROM workflow_notifications WHERE event='leave_requested' ORDER BY entry_revision");
  assert.equal((await status()).leaveRequestRecipientReady,false);
  await request('2026-12-17');assert.equal((await rows()).length,0);
  assert.equal((await f.request('PUT','/api/admin/users/'+f.ownerId,{phone},f.admin)).status,200);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.admin)).status,200);
  assert.equal((await status()).leaveRequestRecipientReady,true);
  assert.doesNotMatch(JSON.stringify(await status()),/32470000009|\bowner\b/);
  const pending=await request('2026-12-18');
  assert.equal((await write('2026-12-18')).data.request.id,pending.id);
  const changed=await f.request('PUT','/api/leave/'+pending.id,
    {clientId:pending.clientId,startDate:'2026-12-18',endDate:'2026-12-19',kind:'sick',revision:pending.revision},f.employee);
  assert.equal(changed.status,200,JSON.stringify(changed.data));
  assert.equal((await rows()).length,1);
  assert.equal((await rows())[0].entry_revision,changed.data.request.revision);
  assert.equal((await rows())[0].user_id,f.ownerId);
  const alreadyDecided=await request('2026-12-20');
  assert.equal((await f.request('POST','/api/admin/leave/'+alreadyDecided.id+'/decide',{revision:alreadyDecided.revision,decision:'approved'},f.admin)).status,200);
  const sent=[],instant=new Date('2026-12-10T12:00:00Z');
  const fetchImpl=async(_url,options)=>{
    sent.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-manager-alert-'+sent.length}]})};
  };
  const deliver=async()=>{
    await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-10T10:00:00.000Z' WHERE status IN ('pending','waiting_setup')");
    return deliverWorkflowNotifications(f.db,{instant,fetchImpl});
  };
  await deliver();await deliver();
  assert.equal(sent.length,1);
  assert.equal(sent[0].to,phone.slice(1));
  assert.equal(sent[0].template.name,'synthetic_leave_alert');
  assert.equal(sent[0].template.language.code,'tr');
  assert.equal(sent[0].template.components[0].parameters.length,2);
  assert.equal(sent[0].template.components[0].parameters[1].text,'https://example.test');
  assert.doesNotMatch(JSON.stringify(sent),/health|sick|2026-12-18|\bÇalışan\b/);
  assert.equal((await rows()).find(row=>row.entry_id===alreadyDecided.id).status,'cancelled');
  const revoked=await request('2026-12-21');
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:false},f.admin)).status,200);
  await deliver();
  assert.equal((await rows()).find(row=>row.entry_id===revoked.id).status,'cancelled');
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.admin)).status,200);
  const paused=await request('2026-12-22');
  assert.equal((await f.request('PUT','/api/admin/whatsapp-event-settings/company',
    {revision:0,disabled:['leave_requested']},f.admin)).status,200);
  await deliver();assert.equal(sent.length,1);
  assert.equal((await rows()).find(row=>row.entry_id===paused.id).status,'cancelled');

  assert.equal((await f.request('PUT','/api/admin/whatsapp-event-settings/company',{revision:1,disabled:[]},f.admin)).status,200);
  const resubmitted=await request('2026-12-23');
  const decline=await f.request('POST','/api/admin/leave/'+resubmitted.id+'/decide',
    {revision:resubmitted.revision,decision:'rejected'},f.admin);
  assert.equal(decline.status,200);
  const amend=(revision,endDate)=>f.request('PUT','/api/leave/'+resubmitted.id,
    {clientId:resubmitted.clientId,startDate:'2026-12-23',endDate,kind:'leave',revision},f.employee);
  const reopened=await amend(decline.data.request.revision,'2026-12-23');
  assert.equal(reopened.status,200);
  const amended=await amend(reopened.data.request.revision,'2026-12-24');
  assert.equal(amended.status,200);
  f.config.whatsappLeaveRequestAppLinks=true;
  await deliver();
  assert.equal(sent.length,2,'Only the reopened review is notified');
  assert.equal(sent[1].template.components[0].parameters[1].text,'https://example.test/open/leave/'+resubmitted.id);
  assert.deepEqual((await rows()).filter(row=>row.entry_id===resubmitted.id).map(row=>[row.entry_revision,row.status]),
    [[resubmitted.revision,'cancelled'],[amended.data.request.revision,'accepted']]);
});

integration('leave app links disclose no records and require APK manager access to view the exact pending request',async t=>{
  const f=await fixture(t,{config:{publicUrl:'https://example.test',whatsappLeaveRequestAppLinks:true}});
  const created=await f.request('POST','/api/leave',{clientId:'private-linked-leave',startDate:'2026-12-19',
    endDate:'2026-12-20',kind:'sick',note:'Synthetic private description'},f.employee);
  assert.equal(created.status,200);
  const {id,revision}=created.data.request;
  const landing='/open/leave/'+id, details='/api/admin/leave/'+id;
  const publicPage=await f.request('GET',landing,undefined,undefined,{Host:'synthetic-untrusted.test'});
  assert.equal(publicPage.status,200);
  assert.equal(publicPage.headers.get('cache-control'),'no-store');
  assert.match(publicPage.bytes.toString(),new RegExp('adm-werkbon://leave/'+id+'\\?origin=https%3A%2F%2Fexample\\.test'));
  assert.doesNotMatch(publicPage.bytes.toString(),/private description|2026-12-19|synthetic-untrusted/);
  assert.equal((await f.request('GET','/open/leave/not-a-reference')).status,404);
  assert.equal((await f.request('GET','/open/leave/'+'0'.repeat(32))).status,200,'Public landing does not confirm existence');
  assert.equal((await f.request('GET',details)).status,401);
  assert.equal((await f.request('GET',details,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',details,undefined,undefined,{Cookie:'adm_session='+f.admin})).status,403);
  const read=await f.request('GET',details,undefined,f.admin);
  assert.equal(read.status,200);
  assert.equal(read.data.request.note,'Synthetic private description');
  assert.equal(read.data.request.revision,revision);
  assert.equal((await f.request('POST',details+'/decide',{revision,decision:'approved'},f.admin)).status,200);
  assert.equal((await f.request('GET',details,undefined,f.admin)).status,404,'Closed links do not reveal old details');
  f.config.whatsappLeaveRequestAppLinks=false;
  assert.equal((await f.request('GET',landing)).status,404);
});

integration('missing public assets do not expose absolute hosting paths to anonymous visitors', async t => {
  const f = await fixture(t, { config: { staticDir: '/adm-test-private-path-with-no-assets' } });
  for (const asset of ['/', '/favicon.ico', '/manifest.webmanifest', '/app.js']) {
    const result = await f.request('GET', asset);
    assert.equal(result.status, 404);
    assert.deepEqual(result.data, { detail: 'Sayfa bulunamadı.' });
    assert.doesNotMatch(result.bytes.toString(), /adm-test-private-path|ENOENT|sendFile/);
  }
});

integration('admin approval, export, idempotent ACK and recovery preserve API contract', async t => {
  const f = await fixture(t), e = await f.entry();
  assert.deepEqual((await f.request('GET', '/api/admin/export', undefined, f.admin)).data.entries, []);
  assert.equal((await f.request('POST', `/api/admin/entries/${e.id}/approve`, { revision: 1 }, f.employee)).status, 403);
  const approved = await f.request('POST', `/api/admin/entries/${e.id}/approve`, { revision: 1 }, f.admin);
  assert.equal(approved.status, 200); assert.equal(approved.data.entry.status, 'approved');
  assert.equal((await f.request('GET', '/api/admin/export', undefined, f.admin)).data.entries.length, 1);
  for (let i = 0; i < 2; i++) assert.equal((await f.request('POST', '/api/admin/import-ack', { entryIds: [e.id] }, f.admin)).status, 200);
  assert.deepEqual((await f.request('GET', '/api/admin/export', undefined, f.admin)).data.entries, []);
  assert.equal((await f.request('GET', '/api/admin/export?includeImported=true', undefined, f.admin)).data.entries.length, 1);
  assert.equal((await f.request('PUT', `/api/entries/${e.id}`, f.entryBody({ revision: 1 }), f.employee)).status, 409);
});

integration('duplicate client ID is safe and changed payload cannot reuse it', async t => {
  const f = await fixture(t), e = await f.entry();
  assert.equal((await f.entry()).id, e.id);
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ end: '18:00' }), f.employee)).status, 409);
  const r = await f.upload();
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ receiptIds: [r.id] }), f.employee)).status, 409);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM entries')).count), 1);
});

integration('time/date validation, overnight rejection and overlap checks', async t => {
  const f = await fixture(t);
  for (const changes of [{ end: '06:00' }, { start: '25:00' }, { end: '07:10' }, { end: null }, { workDate: '2026-02-31' }, { workDate: '2026-2-03' }, { workDate: '1999-12-31' }, { workDate: '2101-01-01' }, { breakMinutes: 0.5 }, { breakMinutes: -1 }]) assert.equal((await f.request('POST', '/api/entries', f.entryBody(changes), f.employee)).status, 422, JSON.stringify(changes));
  await f.entry();
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ clientId: 'client-id-002', start: '16:00', end: '18:00' }), f.employee)).status, 409);
  await f.entry({ clientId: 'client-id-003', start: '17:00', end: '18:00', breakMinutes: 0 });
});

integration('parallel overlapping submissions cannot both commit', async t => {
  const f = await fixture(t);
  const results = await Promise.all(['one', 'two'].map(suffix => f.request('POST', '/api/entries', f.entryBody({ clientId: 'parallel-' + suffix }), f.employee)));
  assert.deepEqual(results.map(r => r.status).sort(), [200, 409]);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM entries')).count), 1);
});

integration('parallel same clientId submissions are idempotent', async t => {
  const f = await fixture(t);
  const results = await Promise.all([1, 2].map(() => f.request('POST', '/api/entries', f.entryBody(), f.employee)));
  assert.deepEqual(results.map(r => r.status), [200, 200]);
  assert.equal(results[0].data.entry.id, results[1].data.entry.id);
});

integration('staff see only assigned projects and cannot access private manager APIs', async t => {
  const f = await fixture(t);
  for (const url of ['/api/admin/pending', '/api/admin/users', '/api/admin/export', '/api/admin/reminders']) assert.equal((await f.request('GET', url, undefined, f.employee)).status, 403);
  const other = (await f.request('POST', '/api/admin/projects', { code: 'OTHER', name: 'Other' }, f.admin)).data.project;
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ projectId: other.id }), f.employee)).status, 403);
  const projects = (await f.request('GET', '/api/projects', undefined, f.employee)).data.projects;
  assert.deepEqual(new Set(projects.map(p=>p.id)), new Set([f.pid]));
});

integration('APK-only snapshot sync protects payroll, preserves approvals and serves private worker reports', async t => {
  const f = await fixture(t);
  const snapshot = {
    workers:[{userId:f.uid,name:'Worker A',rateCents:2500}],
    projects:[{sourceKey:'syn-project-key-01',code:'TEST',name:'Test Project',city:'Groningen',customerName:'Client'}],
    work:[{sourceId:'apk:sample-1',workerName:'Worker A',projectKey:'syn-project-key-01',workDate:'2026-12-03',start:'07:00',end:'16:00',breakMinutes:60}]
  };
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot,f.employee)).status,403);
  const first=await f.request('PUT','/api/admin/apk-sync',snapshot,f.admin);
  assert.equal(first.status,200,JSON.stringify(first.data));
  assert.equal(first.data.work,1);
  const report=await f.request('GET','/api/worker-report',undefined,f.employee);
  assert.equal(report.status,200,JSON.stringify(report.data));
  assert.equal(report.data.rateCents,2500);
  assert.equal(report.data.records.length,1);
  assert.equal(report.data.records[0].rateCents,2500);
  assert.equal(report.data.records[0].sourceId,'apk:sample-1');
  assert.equal((await f.request('GET','/api/worker-report')).status,401);
  const ownerReport=await f.request('GET','/api/worker-report',undefined,f.admin);
  assert.equal(ownerReport.data.rateCents,null);
  assert.deepEqual(ownerReport.data.records,[]);
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot,f.admin)).status,200);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM apk_work')).count),1);
  const raised={...snapshot,workers:[{userId:f.uid,name:'Worker A',rateCents:3000}]};
  assert.equal((await f.request('PUT','/api/admin/apk-sync',raised,f.admin)).status,200);
  const historical=await f.request('GET','/api/worker-report',undefined,f.employee);
  assert.equal(historical.data.rateCents,3000);
  assert.equal(historical.data.records[0].rateCents,2500);
  const invalid={...snapshot,work:[{...snapshot.work[0],projectKey:'missing-project'}]};
  assert.equal((await f.request('PUT','/api/admin/apk-sync',invalid,f.admin)).status,422);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM apk_work')).count),1);
});

integration('entry revision, rejection and resubmission preserve approval evidence', async t => {
  const f = await fixture(t), e = await f.entry();
  assert.equal((await f.request('PUT', `/api/entries/${e.id}`, f.entryBody({ revision: 99 }), f.employee)).status, 409);
  const rejected = await f.request('POST', `/api/admin/entries/${e.id}/reject`, { revision: 1, reason: 'Mola eksik' }, f.admin);
  assert.equal(rejected.status, 200); assert.equal(rejected.data.entry.revision, 2);
  const edited = await f.request('PUT', `/api/entries/${e.id}`, f.entryBody({ revision: 2, breakMinutes: 45 }), f.employee);
  assert.equal(edited.status, 200); assert.equal(edited.data.entry.revision, 3); assert.equal(edited.data.entry.rejectionReason, '');
  assert.equal((await f.request('POST', `/api/admin/entries/${e.id}/approve`, { revision: 2 }, f.admin)).status, 409);
  assert.equal((await f.request('POST', `/api/admin/entries/${e.id}/approve`, { revision: 3 }, f.admin)).status, 200);
});

integration('foreign worker records and receipt images are not exposed', async t => {
  const f = await fixture(t);
  const ownerEntry = await f.request('POST', '/api/entries', f.entryBody(), f.admin);
  assert.equal(ownerEntry.status, 200);
  assert.equal((await f.request('PUT', `/api/entries/${ownerEntry.data.entry.id}`, f.entryBody({ revision: 1 }), f.employee)).status, 404);
  assert.deepEqual((await f.request('GET', '/api/entries', undefined, f.employee)).data.entries, []);
  const foreign = await f.request('POST', '/api/admin/users', { username: 'another', name: 'Other', password: PASSWORD, projectIds: [f.pid] }, f.admin);
  assert.equal(foreign.status, 200);
  const token = await f.login('another'), receipt = await f.upload();
  for (const suffix of ['', '?original=true']) assert.equal((await f.request('GET', `/api/receipts/${receipt.id}/image${suffix}`, undefined, token)).status, 404);
  assert.equal((await f.request('PUT', `/api/receipts/${receipt.id}`, { revision: 1, amount: 12.1, receiptDate: '2026-12-04', projectId: f.pid, category: 'Malzeme' }, token)).status, 404);
});

integration('day off cannot hide existing work; snooze validates local work date', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('POST', '/api/absence', { workDate: '2026-12-07' }, f.employee)).status, 200);
  assert.equal((await f.request('GET', '/api/day-status?date=2026-12-07', undefined, f.employee)).data.off, true);
  assert.equal((await f.request('POST', '/api/entries', f.entryBody(), f.employee)).status, 409);
  assert.equal((await f.request('DELETE', '/api/absence/2026-12-07', undefined, f.employee)).status, 200);
  await f.entry();
  assert.equal((await f.request('POST', '/api/absence', { workDate: '2026-12-07' }, f.employee)).status, 409);
  assert.equal((await f.request('POST', '/api/snooze', { workDate: todayAmsterdam(), phase: 'end', minutes: 60 }, f.employee)).status, 200);
  assert.equal((await f.request('POST', '/api/snooze', { workDate: todayAmsterdam(), phase: 'end', minutes: 5 }, f.employee)).status, 422);
  assert.equal((await f.request('POST', '/api/snooze', { workDate: '2000-01-01', phase: 'end', minutes: 30 }, f.employee)).status, 422);
});

integration('WhatsApp opt-in belongs to employee and resets when phone changes', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { whatsappOptIn: true }, f.admin)).status, 403);
  assert.equal((await f.request('PUT', '/api/profile', { whatsappOptIn: true }, f.employee)).status, 200);
  assert.equal((await f.request('GET', '/api/me', undefined, f.employee)).data.user.whatsappOptIn, true);
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { phone: '+32470000002' }, f.admin)).status, 200);
  assert.equal((await f.request('GET', '/api/me', undefined, f.employee)).data.user.whatsappOptIn, false);
});

integration('company WhatsApp uses the selected sender and requires a fresh inbound message for that number', async t=>{
  const first='123456789',next='123456790',unknown='123456791',phone='+32470000001';
  const secret='company-test-signing-secret',sent=[];
  const f=await fixture(t,{
    config:{whatsappAssistantEnabled:true,publicUrl:'https://synthetic.example',whatsappToken:'synthetic-token',whatsappPhoneId:first,
      whatsappCompanySenderIds:next,whatsappGraphVersion:'v23.0',whatsappAppSecret:secret,
      whatsappVerifyToken:'synthetic-verifier',whatsappPilotPhones:phone},
    assistantSender:async()=>{},
    whatsappCheckFetch:async(url)=>{
      const id=new URL(url).pathname.split('/').at(-1);
      return Response.json({id,display_phone_number:id===first?'+15550000001':'+15550000002'});
    },
    whatsappTestFetch:async(url,options)=>{
      sent.push({url,body:JSON.parse(options.body)});
      return Response.json({messages:[{id:'synthetic-company-message'}]});
    }
  });
  const route='/api/admin/whatsapp-company-message',settings='/api/admin/whatsapp-company-sender';
  const requestId='d'.repeat(32),recipientId=f.uid,message='Synthetic company message';
  const write=(senderId,id=requestId)=>f.request('POST',route,{senderId,requestId:id,recipientId,message},f.admin);
  const rotate=(id,admin=f.admin)=>f.request('PUT',settings,{id},admin);
  const inbound=(sender,tag)=>{
    const data={object:'whatsapp_business_account',entry:[{changes:[{field:'messages',value:{
      messaging_product:'whatsapp',metadata:{phone_number_id:sender},
      messages:[{type:'text',id:tag,from:phone.slice(1),timestamp:String(Math.floor(Date.now()/1000)),text:{body:'Merhaba'}}]
    }}]}]};
    const signature='sha256='+createHmac('sha256',secret).update(JSON.stringify(data)).digest('hex');
    return f.request('POST','/webhooks/whatsapp',data,undefined,{'X-Hub-Signature-256':signature});
  };
  assert.equal((await rotate(next,f.employee)).status,403);
  assert.equal((await rotate(unknown)).status,422);
  assert.equal((await f.request('GET',settings,undefined,f.admin)).data.activeId,first);
  assert.equal((await f.request('PUT','/api/admin/apk-worker-rates',
    {workers:[{userId:f.uid,name:'Synthetic worker',rateCents:0}]},f.admin)).status,200);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee)).status,200);
  assert.equal((await write(first)).status,422);
  assert.equal((await inbound(first,'synthetic-message-first')).status,200);
  assert.equal((await write(first)).data.state,'accepted');
  assert.equal((await write(first)).data.state,'accepted');
  assert.equal(sent.length,1);
  assert.match(sent[0].url,new RegExp('/'+first+'/messages$'));
  assert.deepEqual(sent[0].body,{messaging_product:'whatsapp',to:phone.slice(1),type:'text',text:{body:message}});
  assert.equal((await rotate(next)).data.activeId,next);
  const nextId='e'.repeat(32);
  assert.equal((await write(first,nextId)).status,409);
  assert.equal((await write(next,nextId)).status,422);
  assert.equal((await inbound(first,'synthetic-message-old')).status,200);
  assert.equal((await write(next,nextId)).status,422);
  assert.equal((await inbound(next,'synthetic-message-next')).status,200);
  assert.equal((await write(next,nextId)).data.state,'accepted');
  assert.match(sent[1].url,new RegExp('/'+next+'/messages$'));
});

integration('manual WhatsApp delivery test requires exact consent and reports signed webhook states without resending', async t => {
  const phone='+32470000001', requests=[];
  const f=await fixture(t,{config:{outboundEnabled:false,whatsappManualTestEnabled:true,whatsappToken:'synthetic-token',
    whatsappAppSecret:'synthetic-signing-secret',whatsappVerifyToken:'synthetic-verifier',
    whatsappPhoneId:'123456789',whatsappGraphVersion:'v23.0',whatsappPilotPhones:phone,
    whatsappTestTemplate:'synthetic_test',whatsappTestLanguage:'en_US'},
    whatsappTestFetch:async(url,options)=>{
      requests.push({url,body:JSON.parse(options.body)});
      return new Response(JSON.stringify({messages:[{id:'synthetic-manual-message'}]}),{status:200});
    }});
  const route='/api/admin/whatsapp-delivery-test';
  const payload={requestId:'a'.repeat(32),recipientId:f.uid};
  assert.equal((await f.request('POST',route,payload,f.employee)).status,403);
  assert.equal((await f.request('POST',route,payload,f.admin)).status,404);
  assert.equal((await f.request('PUT','/api/admin/apk-worker-rates',
    {workers:[{userId:f.uid,name:'Synthetic worker',rateCents:0}]},f.admin)).status,200);
  assert.equal((await f.request('POST',route,payload,f.admin)).status,422);
  await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee);
  await f.request('PUT','/api/admin/users/'+f.ownerId,{phone},f.admin);
  assert.equal((await f.request('POST',route,payload,f.admin)).status,422);
  await f.request('PUT','/api/admin/users/'+f.ownerId,{phone:''},f.admin);
  const former=await f.request('POST','/api/admin/users',
    {username:'former-synthetic-test',name:'Former test account',role:'employee',phone,password:PASSWORD},f.admin);
  assert.equal(former.status,200);
  assert.equal((await f.request('POST',route,payload,f.admin)).status,422);
  assert.equal((await f.request('PUT','/api/admin/users/'+former.data.user.id,{active:false},f.admin)).status,200);
  const testSetup=(await f.request('GET',route,undefined,f.admin)).data;
  assert.equal(testSetup.setupIssue,'');
  assert.deepEqual(testSetup.recipients.find(r=>r.id===f.uid),{id:f.uid,name:'Synthetic worker',reason:''});
  assert.equal((await f.request('GET','/api/admin/whatsapp-status',undefined,f.admin)).data.remindersEnabled,false);
  const sent=await f.request('POST',route,payload,f.admin);
  assert.equal(sent.status,200,JSON.stringify(sent.data));
  assert.deepEqual(sent.data,{state:'accepted'});
  assert.equal(requests.length,1);
  assert.deepEqual(requests[0].body,{messaging_product:'whatsapp',to:phone.slice(1),type:'template',
    template:{name:'synthetic_test',language:{code:'en_US'}}});
  assert.equal((await f.request('POST',route,payload,f.admin)).data.state,'accepted');
  assert.equal(requests.length,1);
  await applyStatuses(f.db,[{id:'synthetic-manual-message',state:'sent',timestamp:'1'},
    {id:'synthetic-manual-message',state:'delivered',timestamp:'2'}]);
  assert.deepEqual((await f.request('GET',route+'/'+payload.requestId,undefined,f.admin)).data,{state:'delivered'});
  assert.equal((await f.request('GET',route+'/'+payload.requestId,undefined,f.employee)).status,403);
});

integration('only the linked current administrator can close an exact unlinked phone conflict',async t=>{
  const f=await fixture(t);
  const number='+32470000001';
  const base='/api/admin/whatsapp-delivery-test';
  const old=await f.request('POST','/api/admin/users',
    {username:'older-synthetic-admin',name:'Older test admin',role:'admin',phone:number,password:PASSWORD},f.admin);
  assert.equal(old.status,200);
  const id=old.data.user.id;
  const oldSession=await f.login('older-synthetic-admin');
  await f.request('PUT','/api/admin/users/'+f.ownerId,{phone:number},f.admin);
  assert.equal((await f.request('PUT',base+'/conflict/'+id,{},f.admin)).status,409);
  await f.request('PUT','/api/admin/apk-worker-rates',{workers:[
    {userId:f.ownerId,name:'Synthetic owner',rateCents:0},{userId:f.uid,name:'Synthetic employee',rateCents:0}
  ]},f.admin);
  const result=await f.request('GET',base,undefined,f.admin);
  assert.deepEqual(result.data.conflicts.map(row=>[row.id,row.closable]).sort(),[[id,true],[f.uid,false]].sort());
  assert.equal((await f.request('PUT',base+'/conflict/'+id,{},f.employee)).status,403);
  assert.equal((await f.request('PUT',base+'/conflict/'+f.ownerId,{},f.admin)).status,422);
  assert.equal((await f.request('PUT',base+'/conflict/'+f.uid,{},f.admin)).status,409);
  assert.equal((await f.request('PUT',base+'/conflict/'+id,{},f.admin)).status,200);
  assert.equal((await f.request('GET','/api/me',undefined,oldSession)).status,401);
  assert.equal((await f.request('GET','/api/me',undefined,f.admin)).status,200);
  assert.ok(await f.db.one('SELECT id FROM users WHERE id=?',[id]));
});

integration('deactivation, role and password changes revoke sessions; last admin stays active', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('PUT', `/api/admin/users/${f.ownerId}`, { active: false }, f.admin)).status, 409);
  assert.equal((await f.request('PUT', `/api/admin/users/${f.ownerId}`, { role: 'employee' }, f.admin)).status, 409);
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { role: 'admin' }, f.admin)).status, 200);
  assert.equal((await f.request('GET', '/api/me', undefined, f.employee)).status, 401);
  const fresh = await f.login('employee');
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { password: 'Replacement-test-only-123!' }, f.admin)).status, 200);
  assert.equal((await f.request('GET', '/api/me', undefined, fresh)).status, 401);
  const changed = await f.login('employee', 'Replacement-test-only-123!');
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { active: false }, f.admin)).status, 200);
  assert.equal((await f.request('GET', '/api/me', undefined, changed)).status, 401);
});

integration('a linked owner can rename the same login and manage their personal reminders', async t => {
  const f = await fixture(t);
  const oldOtherSession = await f.login('owner');
  const accountRoute = '/api/admin/users/' + f.ownerId;
  const settingsRoute = '/api/admin/whatsapp-event-settings/' + f.ownerId;
  assert.equal((await f.request('GET', settingsRoute, undefined, f.admin)).status, 404);
  assert.equal((await f.request('PUT', '/api/admin/apk-worker-rates',
    {workers:[{userId:f.ownerId,name:'Synthetic owner',rateCents:0}]}, f.admin)).status, 200);
  assert.equal((await f.request('PUT', accountRoute, {username:'synthetic manager',name:'Synthetic owner'}, f.admin)).status, 200);
  const current = await f.request('GET','/api/me',undefined,f.admin);
  assert.equal(current.status,200);
  assert.equal(current.data.user.id,f.ownerId);
  assert.equal(current.data.user.role,'admin');
  assert.equal(current.data.user.username,'synthetic manager');
  assert.equal((await f.request('GET','/api/me',undefined,oldOtherSession)).status,401);
  assert.equal((await f.request('POST','/api/login',{username:'owner',password:PASSWORD})).status,401);
  const newLogin=await f.login('synthetic manager');
  const scheduleRoute='/api/admin/reminder-schedules';
  const schedules=await f.request('GET',scheduleRoute,undefined,newLogin);
  assert.equal(schedules.data.workers.find(row=>row.scopeId===f.ownerId).role,'admin');
  assert.equal((await f.request('PUT',scheduleRoute+'/'+f.ownerId,{revision:0,useDefault:true},newLogin)).status,200);
  assert.equal((await f.request('PUT',settingsRoute,{revision:0,disabled:['work_received']},newLogin)).status,200);
  assert.equal((await f.request('GET',settingsRoute,undefined,f.employee)).status,403);
  const work=await f.request('POST','/api/entries',f.entryBody(),newLogin);
  assert.equal(work.status,200);
  assert.equal(work.data.entry.workerId,f.ownerId);
  assert.equal((await f.request('PUT',accountRoute,{active:false},newLogin)).status,409);
});

integration('parallel administrator demotions cannot remove both active administrators', async t => {
  const f = await fixture(t);
  await f.request('PUT', `/api/admin/users/${f.uid}`, { role: 'admin' }, f.admin);
  const token = await f.login('employee');
  const results = await Promise.all([f.request('PUT', `/api/admin/users/${f.ownerId}`, { role: 'employee' }, f.admin), f.request('PUT', `/api/admin/users/${f.uid}`, { role: 'employee' }, token)]);
  assert.deepEqual(results.map(r => r.status).sort(), [200, 409]);
  assert.equal(Number((await f.db.one("SELECT COUNT(*) AS count FROM users WHERE role='admin' AND active=1")).count), 1);
});

integration('cookie sessions require CSRF header; cross origin rejected; safe headers present', async t => {
  const f = await fixture(t);
  const login = await f.request('POST', '/api/login', { username: 'owner', password: PASSWORD });
  const cookie = login.headers.get('set-cookie').split(';')[0];
  assert.match(login.headers.get('set-cookie'), /HttpOnly/); assert.match(login.headers.get('set-cookie'), /SameSite=Strict/); assert.match(login.headers.get('set-cookie'), /Max-Age=604800/);
  assert.equal((await f.request('POST', '/api/logout', {}, undefined, { Cookie: cookie })).status, 403);
  assert.equal((await f.request('POST', '/api/logout', {}, undefined, { Cookie: cookie, Authorization: 'invalid' })).status, 403);
  assert.equal((await f.request('POST', '/api/admin/projects', { code: 'A', name: 'B' }, f.admin, { Origin: 'https://evil.example' })).status, 403);
  const me = await f.request('GET', '/api/me', undefined, undefined, { Cookie: cookie });
  assert.equal(me.status, 200); assert.equal(me.headers.get('cache-control'), 'no-store'); assert.equal(me.headers.get('x-frame-options'), 'DENY'); assert.equal(me.headers.get('x-content-type-options'), 'nosniff'); assert.match(me.headers.get('content-security-policy'), /frame-ancestors 'none'/);
  assert.equal((await f.request('POST', '/api/logout', {}, undefined, { Cookie: cookie, 'X-Requested-With': 'XMLHttpRequest' })).status, 200);
  assert.equal((await f.request('GET', '/api/me', undefined, undefined, { Cookie: cookie })).status, 401);
});

integration('login attempts persist, throttle after ten failures and ignore spoofed proxy headers', async t => {
  const f = await fixture(t);
  for (let i = 0; i < 10; i++) assert.equal((await f.request('POST', '/api/login', { username: 'unknown', password: 'wrong' }, undefined, { 'X-Forwarded-For': `198.51.100.${i}` })).status, 401);
  assert.equal((await f.request('POST', '/api/login', { username: 'owner', password: PASSWORD })).status, 429);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM login_attempts')).count), 10);
});

integration('receipt proposal, confirmation, immutable images, revisions and export', async t => {
  const f = await fixture(t), r = await f.upload();
  assert.equal(r.amount, 12.1); assert.equal(r.receiptDate, '2026-12-04'); assert.equal(r.confirmed, false); assert.equal(r.needsReview, true);
  assert.equal((await f.request('POST', `/api/admin/receipts/${r.id}/approve`, { revision: 1 }, f.admin)).status, 409);
  const confirmed = await f.request('PUT', `/api/receipts/${r.id}`, { revision: 1, amount: 12.1, receiptDate: '2026-12-04', projectId: f.pid, category: 'Malzeme' }, f.employee);
  assert.equal(confirmed.status, 200); assert.equal(confirmed.data.receipt.revision, 2);
  const image = await f.request('GET', `/api/receipts/${r.id}/image`, undefined, f.admin), original = await f.request('GET', `/api/receipts/${r.id}/image?original=true`, undefined, f.employee);
  assert.equal(image.headers.get('content-type'), 'image/jpeg'); assert.deepEqual(image.bytes, JPEG); assert.deepEqual(original.bytes, PNG); assert.equal(original.headers.get('cache-control'), 'no-store');
  assert.equal((await f.request('POST', `/api/admin/receipts/${r.id}/approve`, { revision: 1 }, f.admin)).status, 409);
  assert.equal((await f.request('POST', `/api/admin/receipts/${r.id}/approve`, { revision: 2 }, f.admin)).status, 200);
  assert.equal((await f.request('GET', '/api/admin/export', undefined, f.admin)).data.receipts[0].amount, 12.1);
  assert.equal((await f.request('PUT', `/api/receipts/${r.id}`, { revision: 2, amount: 15, receiptDate: '2026-12-04', projectId: f.pid, category: 'Diğer' }, f.employee)).status, 409);
});

integration('manager receipt corrections reserve exact revisions, keep both photos and reject stale edits', async t=>{
  const f=await fixture(t),r=await f.upload(),root='/api/admin/receipts/'+r.id;
  const photoSha256=createHash('sha256').update(JPEG).digest('hex');
  const confirm={revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'};
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,confirm,f.employee)).status,200);
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  assert.equal((await f.request('POST','/api/admin/import-ack',{receiptIds:[r.id]},f.admin)).status,200);
  const lookup=()=>f.request('GET',root+'/werkbon',undefined,f.admin);
  const prepare=(payload,token=f.admin)=>f.request('POST',root+'/prepare-correction',payload,token);
  const complete=(id,revision,token=f.admin)=>f.request('POST','/api/admin/receipt-corrections/'+id+'/complete',{revision},token);
  const p={revision:2,action:'edit',photoSha256,amount:13.45,receiptDate:'2026-12-05',projectId:f.pid,category:'Parking'};
  assert.equal((await f.request('GET',root+'/werkbon',undefined,f.employee)).status,403);
  assert.equal((await lookup()).data.photoSha256,photoSha256);
  assert.equal((await prepare(p,f.employee)).status,403);
  assert.equal((await prepare({...p,revision:1})).status,409);
  assert.equal((await prepare({...p,photoSha256:'0'.repeat(64)})).status,409);
  assert.equal((await prepare({...p,amount:13.451})).status,422);
  const prepared=await prepare(p);assert.equal(prepared.status,200,JSON.stringify(prepared.data));
  const op=prepared.data.correction;
  assert.equal(op.state,'prepared');
  assert.equal((await prepare(p)).data.correction.id,op.id);
  assert.equal((await prepare({...p,amount:99})).status,409);
  assert.equal((await lookup()).data.receipt.amount,12.1);
  assert.equal((await f.request('GET','/api/admin/export?includeImported=true',undefined,f.admin)).data.receipts.length,0);
  assert.equal((await f.request('POST','/api/admin/import-ack',{receiptIds:[r.id]},f.admin)).status,409);
  assert.equal((await f.request('POST','/api/entries',f.entryBody({receiptIds:[r.id]}),f.employee)).status,409);
  assert.equal((await complete(op.id,2,f.employee)).status,403);
  assert.equal((await complete(op.id,1)).status,409);
  const done=await complete(op.id,2);assert.equal(done.status,200,JSON.stringify(done.data));
  assert.equal(done.data.receipt.amount,13.45);assert.equal(done.data.receipt.revision,3);
  assert.equal(done.data.receipt.workerId,f.uid);assert.equal(done.data.receipt.status,'imported');
  assert.equal((await complete(op.id,2)).data.receipt.revision,3);
  assert.equal((await f.request('GET','/api/receipts',undefined,f.employee)).data.receipts.find(x=>x.id===r.id).receiptDate,'2026-12-05');
  const cancel=await prepare({revision:3,action:'cancel',photoSha256,reason:'Synthetic manager cancellation'});
  assert.equal(cancel.status,200,JSON.stringify(cancel.data));
  const removed=await complete(cancel.data.correction.id,3);
  assert.equal(removed.status,200);assert.equal(removed.data.receipt.status,'cancelled');
  assert.equal(removed.data.receipt.revision,4);
  assert.equal((await complete(cancel.data.correction.id,3)).status,200);
  assert.equal((await complete(op.id,2)).status,409);
  assert.equal((await f.request('GET','/api/admin/export?includeImported=true',undefined,f.admin)).data.receipts.length,0);
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,{...confirm,revision:4},f.employee)).status,409);
  assert.equal((await f.request('POST','/api/entries',f.entryBody({receiptIds:[r.id]}),f.employee)).status,422);
  assert.deepEqual((await f.request('GET','/api/receipts/'+r.id+'/image?original=true',undefined,f.employee)).bytes,PNG);
  assert.deepEqual((await f.request('GET','/api/receipts/'+r.id+'/image',undefined,f.admin)).bytes,JPEG);
  assert.equal((await f.db.query('SELECT * FROM receipt_corrections WHERE receipt_id=?',[r.id])).length,2);
});
integration('manager receipt correction preserves existing linked work evidence',async t=>{
  const f=await fixture(t),r=await f.upload(),root='/api/admin/receipts/'+r.id;
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
  const e=await f.entry({receiptIds:[r.id]});
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  assert.equal((await f.request('POST',root+'/prepare-correction',{revision:2,action:'cancel',photoSha256:createHash('sha256').update(JPEG).digest('hex'),reason:'Synthetic cancellation'},f.admin)).status,409);
  assert.ok(await f.db.one('SELECT 1 FROM entry_receipts WHERE entry_id=? AND receipt_id=?',[e.id,r.id]));
  assert.equal((await f.db.one('SELECT status FROM receipts WHERE id=?',[r.id])).status,'approved');
});

integration('abandoning a prepared receipt correction fences late writes and permits a fresh revision',async t=>{
  const f=await fixture(t),r=await f.upload(),root='/api/admin/receipts/'+r.id;
  const photoSha256=createHash('sha256').update(JPEG).digest('hex');
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  const p={revision:2,action:'edit',photoSha256,amount:22.45,receiptDate:'2026-12-05',projectId:f.pid,category:'Parking'};
  const prepare=body=>f.request('POST',root+'/prepare-correction',body,f.admin);
  const abandon=(body,token=f.admin)=>f.request('POST',root+'/abandon-correction',body,token);
  const complete=(id,revision)=>f.request('POST','/api/admin/receipt-corrections/'+id+'/complete',{revision},f.admin);
  const first=await prepare(p);assert.equal(first.status,200,JSON.stringify(first.data));
  const id=first.data.correction.id;
  assert.equal((await abandon(p,f.employee)).status,403);
  assert.equal((await abandon({...p,amount:99})).status,409);
  const result=await abandon(p);assert.equal(result.status,200,JSON.stringify(result.data));
  assert.equal(result.data.correction.id,id);assert.equal(result.data.correction.state,'abandoned');
  assert.equal(result.data.receipt.revision,3);assert.equal(result.data.receipt.status,'approved');
  assert.equal(result.data.receipt.amount,12.1);assert.equal(result.data.receipt.receiptDate,'2026-12-04');
  assert.equal(result.data.photoSha256,photoSha256);
  assert.equal((await abandon(p)).data.receipt.revision,3);
  assert.equal((await prepare(p)).status,409);
  assert.equal((await complete(id,2)).status,409);
  // A legacy ACK after an abandonment may only change approved to imported.
  assert.equal((await f.request('POST','/api/admin/import-ack',{receiptIds:[r.id]},f.admin)).status,200);
  assert.equal((await abandon(p)).data.receipt.status,'imported');
  const next=await prepare({...p,revision:3});assert.equal(next.status,200,JSON.stringify(next.data));
  assert.equal((await complete(next.data.correction.id,3)).status,200);
  assert.equal((await abandon({...p,revision:3})).status,409);
  assert.equal((await abandon(p)).status,409);
  assert.deepEqual((await f.request('GET','/api/receipts/'+r.id+'/image?original=true',undefined,f.employee)).bytes,PNG);
});
integration('abandon fences a request that was rejected or never delivered, preserving linked work',async t=>{
  const f=await fixture(t),r=await f.upload(),root='/api/admin/receipts/'+r.id;
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
  const e=await f.entry({receiptIds:[r.id]});
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  const p={revision:2,action:'cancel',photoSha256:createHash('sha256').update(JPEG).digest('hex'),reason:'Synthetic cancellation'};
  const lookup=await f.request('GET',root+'/werkbon',undefined,f.admin);
  assert.equal(lookup.status,200);assert.match(lookup.data.blockedReason,/bağlı/);
  assert.equal((await f.request('POST',root+'/prepare-correction',p,f.admin)).status,409);
  const abandoned=await f.request('POST',root+'/abandon-correction',p,f.admin);
  assert.equal(abandoned.status,200,JSON.stringify(abandoned.data));
  assert.equal(abandoned.data.receipt.status,'approved');assert.equal(abandoned.data.receipt.revision,3);
  assert.equal(abandoned.data.receipt.amount,12.1);
  assert.equal((await f.request('POST',root+'/prepare-correction',p,f.admin)).status,409);
  assert.equal((await f.request('POST','/api/admin/receipt-corrections/'+abandoned.data.correction.id+'/complete',{revision:2},f.admin)).status,409);
  assert.ok(await f.db.one('SELECT 1 FROM entry_receipts WHERE entry_id=? AND receipt_id=?',[e.id,r.id]));
  assert.equal((await f.db.query('SELECT * FROM receipt_corrections WHERE receipt_id=?',[r.id])).length,1);
});

integration('receipt recovery lookup is read-only, exact and never returns stale terminal results',async t=>{
  const f=await fixture(t),r=await f.upload(),root='/api/admin/receipts/'+r.id;
  const photoSha256=createHash('sha256').update(JPEG).digest('hex');
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  const lookup=(revision,token=f.admin)=>f.request('GET',root+'/corrections/'+revision,undefined,token);
  const prepare=p=>f.request('POST',root+'/prepare-correction',p,f.admin);
  const complete=(id,revision)=>f.request('POST','/api/admin/receipt-corrections/'+id+'/complete',{revision},f.admin);
  const p={revision:2,action:'edit',photoSha256,amount:19.45,receiptDate:'2026-12-05',projectId:f.pid,category:'Parking'};
  assert.equal((await lookup(2,f.employee)).status,403);
  assert.equal((await lookup('invalid')).status,422);
  assert.equal((await lookup(2)).status,404);
  const first=await prepare(p);assert.equal(first.status,200,JSON.stringify(first.data));
  const before=await f.db.query('SELECT * FROM receipts WHERE id=?',[r.id]);
  const journalBefore=await f.db.query('SELECT * FROM receipt_corrections WHERE receipt_id=?',[r.id]);
  const auditBefore=await f.db.query('SELECT * FROM audit WHERE entity_id=?',[r.id]);
  const pending=await lookup(2);assert.equal(pending.status,200);
  assert.equal(pending.data.correction.state,'prepared');
  assert.equal(pending.data.receipt.amount,12.1);
  assert.deepEqual(await f.db.query('SELECT * FROM receipts WHERE id=?',[r.id]),before);
  assert.deepEqual(await f.db.query('SELECT * FROM receipt_corrections WHERE receipt_id=?',[r.id]),journalBefore);
  assert.deepEqual(await f.db.query('SELECT * FROM audit WHERE entity_id=?',[r.id]),auditBefore);
  const done=await complete(first.data.correction.id,2);
  assert.equal(done.status,200);assert.equal(done.data.photoSha256,photoSha256);
  const verified=await lookup(2);assert.equal(verified.status,200);
  assert.equal(verified.data.correction.state,'completed');assert.equal(verified.data.receipt.amount,19.45);
  assert.equal(verified.data.photoSha256,photoSha256);
  const abandon=await f.request('POST',root+'/abandon-correction',{...p,revision:3,amount:20},f.admin);
  assert.equal(abandon.status,200,JSON.stringify(abandon.data));
  assert.equal((await lookup(2)).status,409);
  const closed=await lookup(3);assert.equal(closed.status,200);
  assert.equal(closed.data.correction.state,'abandoned');assert.equal(closed.data.receipt.revision,4);
  assert.equal(closed.data.receipt.amount,19.45);
});

integration('receipt reconciliation includes cancelled, unexported and pending sources without writing or exposing images',async t=>{
  const f=await fixture(t),first=await f.upload(),second=await f.upload(),draft=await f.upload();
  const root=id=>'/api/admin/receipts/'+id;
  const photoSha256=createHash('sha256').update(JPEG).digest('hex');
  for(const item of [first,second]){
    assert.equal((await f.request('PUT','/api/receipts/'+item.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
    assert.equal((await f.request('POST',root(item.id)+'/approve',{revision:2},f.admin)).status,200);
  }
  const action={revision:2,action:'cancel',photoSha256,reason:'Synthetic review test'};
  const a=await f.request('POST',root(first.id)+'/prepare-correction',action,f.admin);
  assert.equal(a.status,200,JSON.stringify(a.data));
  assert.equal((await f.request('POST','/api/admin/receipt-corrections/'+a.data.correction.id+'/complete',{revision:2},f.admin)).status,200);
  assert.equal((await f.request('POST',root(second.id)+'/prepare-correction',action,f.admin)).status,200);
  const route='/api/admin/receipts/reconciliation';
  assert.equal((await f.request('GET',route,undefined,f.employee)).status,403);
  const before=await f.db.query('SELECT * FROM receipts ORDER BY id');
  const log=await f.db.query('SELECT * FROM receipt_corrections ORDER BY id');
  const result=await f.request('GET',route,undefined,f.admin);
  assert.equal(result.status,200,JSON.stringify(result.data));
  assert.equal(result.data.version,1);assert.equal(result.data.complete,true);
  const byId=new Map(result.data.receipts.map(row=>[row.id,row]));
  assert.equal(byId.get(first.id).status,'cancelled');assert.equal(byId.get(first.id).revision,3);
  assert.equal(byId.get(second.id).correctionPending,true);
  assert.equal(byId.get(draft.id).status,'draft');
  assert.equal(byId.get(first.id).photoSha256,photoSha256);
  assert.equal(byId.get(first.id).originalAvailable,true);
  assert.equal(byId.get(first.id).amountCents,1210);
  assert.equal(byId.get(first.id).projectId,f.pid);
  for(const row of byId.values())for(const key of ['ocrText','imageBase64','data','workerName','workerId','token'])assert.ok(!Object.hasOwn(row,key));
  assert.deepEqual(await f.db.query('SELECT * FROM receipts ORDER BY id'),before);
  assert.deepEqual(await f.db.query('SELECT * FROM receipt_corrections ORDER BY id'),log);
});

integration('exact receipt reconciliation reads only the selected source and detects current changes',async t=>{
  const f=await fixture(t),first=await f.upload(),other=await f.upload();
  const root='/api/admin/receipts/'+first.id;
  assert.equal((await f.request('PUT','/api/receipts/'+first.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  assert.equal((await f.request('POST','/api/admin/import-ack',{receiptIds:[first.id]},f.admin)).status,200);
  const route=root+'/reconciliation';
  assert.equal((await f.request('GET',route,undefined,f.employee)).status,403);
  const before=await f.db.query('SELECT * FROM receipts ORDER BY id');
  const found=await f.request('GET',route,undefined,f.admin);
  assert.equal(found.status,200,JSON.stringify(found.data));
  assert.equal(found.data.complete,true);assert.equal(found.data.receipts.length,1);
  assert.equal(found.data.receipts[0].id,first.id);assert.equal(found.data.receipts[0].status,'imported');
  assert.equal(found.data.receipts[0].amountCents,1210);
  assert.deepEqual(await f.db.query('SELECT * FROM receipts ORDER BY id'),before);
  assert.equal((await f.request('GET','/api/admin/receipts/'+ '0'.repeat(32)+'/reconciliation',undefined,f.admin)).status,404);
  const prepared=await f.request('POST',root+'/prepare-correction',{revision:2,action:'cancel',photoSha256:createHash('sha256').update(JPEG).digest('hex'),reason:'Synthetic recovery race'},f.admin);
  assert.equal(prepared.status,200,JSON.stringify(prepared.data));
  assert.equal((await f.request('GET',route,undefined,f.admin)).data.receipts[0].correctionPending,true);
  assert.equal((await f.request('POST','/api/admin/receipt-corrections/'+prepared.data.correction.id+'/complete',{revision:2},f.admin)).status,200);
  const latest=(await f.request('GET',route,undefined,f.admin)).data.receipts[0];
  assert.equal(latest.status,'cancelled');assert.equal(latest.revision,3);
  assert.notEqual(latest.id,other.id);
});

integration('receipt inventory offers only the latest completed edit for restore review',async t=>{
  const f=await fixture(t),first=await f.upload(),root='/api/admin/receipts/'+first.id;
  assert.equal((await f.request('PUT','/api/receipts/'+first.id,{revision:1,amount:12.1,receiptDate:'2026-12-04',projectId:f.pid,category:'Malzeme'},f.employee)).status,200);
  assert.equal((await f.request('POST',root+'/approve',{revision:2},f.admin)).status,200);
  const read=async()=> (await f.request('GET',root+'/reconciliation',undefined,f.admin)).data.receipts[0];
  const p={revision:2,action:'edit',photoSha256:createHash('sha256').update(JPEG).digest('hex'),amount:24.5,receiptDate:'2026-12-07',projectId:f.pid,category:'Malzeme'};
  assert.equal((await read()).latestCompletedEdit,false);
  const prepared=await f.request('POST',root+'/prepare-correction',p,f.admin);
  assert.equal(prepared.status,200,JSON.stringify(prepared.data));
  assert.equal((await read()).latestCompletedEdit,false);
  assert.equal((await f.request('POST','/api/admin/receipt-corrections/'+prepared.data.correction.id+'/complete',{revision:2},f.admin)).status,200);
  const edited=await read();assert.equal(edited.latestCompletedEdit,true);assert.equal(edited.revision,3);assert.equal(edited.amountCents,2450);
  const abandoned=await f.request('POST',root+'/abandon-correction',{...p,revision:3,amount:25},f.admin);
  assert.equal(abandoned.status,200,JSON.stringify(abandoned.data));
  assert.equal((await read()).latestCompletedEdit,false);
});

integration('receipt decimal amount/date/category validation never rounds money silently', async t => {
  const f = await fixture(t), r = await f.upload();
  const payload = { revision: 1, amount: 12.1, receiptDate: '2026-12-04', projectId: f.pid, category: 'Malzeme' };
  for (const changes of [{ amount: 1.001 }, { amount: 0 }, { amount: -1 }, { amount: 1000000.01 }, { amount: '12.10' }, { category: '   ' }, { receiptDate: '2026-02-30' }]) assert.equal((await f.request('PUT', `/api/receipts/${r.id}`, { ...payload, ...changes }, f.employee)).status, 422);
  const accepted = await f.request('PUT', `/api/receipts/${r.id}`, { ...payload, amount: 16.17 }, f.employee);
  assert.equal(accepted.status, 200); assert.equal((await f.db.one('SELECT amount_cents FROM receipts WHERE id=?', [r.id])).amount_cents, 1617);
});

integration('bank screenshot evidence survives reload without replacing manual corrections', async t => {
  const f = await fixture(t, { ocrText: BANK_TEXT }), r = await f.upload();
  assert.equal(r.amount, 16.17); assert.equal(r.receiptDate, '2026-12-03'); assert.equal(r.bankTransaction, true); assert.equal(r.bankPending, true); assert.equal(r.bankIncoming, false); assert.equal(r.confirmed, false);
  assert.ok(r.warnings.some(w => w.includes('beklemede')));
  assert.deepEqual((await f.request('GET', '/api/admin/export', undefined, f.admin)).data.receipts, []);
  const changed = await f.request('PUT', `/api/receipts/${r.id}`, { revision: 1, amount: 12.34, receiptDate: '2026-12-02', projectId: f.pid, category: 'Diğer' }, f.employee);
  assert.equal(changed.status, 200);
  const saved = (await f.request('GET', '/api/receipts', undefined, f.employee)).data.receipts.find(x => x.id === r.id);
  assert.equal(saved.amount, 12.34); assert.equal(saved.receiptDate, '2026-12-02'); assert.equal(saved.confirmed, true); assert.equal(saved.bankPending, true); assert.equal(saved.ocrText, BANK_TEXT);
});

integration('invalid image/base64/type requests leave no stored receipt or file', async t => {
  const f = await fixture(t);
  for (const payload of [{ imageBase64: '!!!!', mimeType: 'image/jpeg' }, { imageBase64: Buffer.from('not an image').toString('base64'), mimeType: 'image/jpeg' }, { imageBase64: PNG.toString('base64'), mimeType: 'image/svg+xml' }]) assert.equal((await f.request('POST', '/api/receipts', payload, f.employee)).status, 422);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM receipts')).count), 0);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM receipt_files')).count), 0);
});

integration('photo upload rechecks session after slow recognition before any write', async t => {
  let release, started;
  const ready = new Promise(resolve => { started = resolve; });
  const hold = new Promise(resolve => { release = resolve; });
  const f = await fixture(t, { recognize: async () => { started(); await hold; return { ...parseReceipt(RECEIPT_TEXT), normalized: JPEG, originalMimeType: 'image/png' }; } });
  const uploading = f.request('POST', '/api/receipts', { imageBase64: PNG.toString('base64'), mimeType: 'image/png' }, f.employee);
  await ready;
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { active: false }, f.admin)).status, 200);
  release(); assert.equal((await uploading).status, 401);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM receipts')).count), 0);
});

integration('receipts remain owner-bound, confirmed before submitting and single-linked', async t => {
  const f = await fixture(t), r = await f.upload();
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ receiptIds: [r.id] }), f.employee)).status, 422);
  await f.request('PUT', `/api/receipts/${r.id}`, { revision: 1, amount: 12.1, receiptDate: '2026-12-04', projectId: f.pid, category: 'Malzeme' }, f.employee);
  await f.entry({ receiptIds: [r.id] });
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ clientId: 'client-other-001', workDate: '2026-12-08', receiptIds: [r.id] }), f.employee)).status, 409);
  assert.equal((await f.request('POST', '/api/entries', f.entryBody({ receiptIds: [r.id] }), f.admin)).status, 422);
});

integration('locked work correction requests are private, idempotent and do not mutate the target',async t=>{
  const f=await fixture(t),entry=await f.entry(),own='/api/correction-requests';
  const approve=await f.request('POST','/api/admin/entries/'+entry.id+'/approve',{revision:entry.revision},f.admin);
  assert.equal(approve.status,200);
  const payload={targetType:'work',targetId:entry.id,revision:approve.data.entry.revision,action:'edit',reason:'Check the end time'};
  assert.equal((await f.request('POST',own,payload,f.admin)).status,404);
  assert.equal((await f.request('POST',own,{...payload,revision:payload.revision+1},f.employee)).status,409);
  const saved=await f.request('POST',own,payload,f.employee);
  assert.equal(saved.status,200,JSON.stringify(saved.data));
  assert.equal((await f.request('POST',own,payload,f.employee)).data.request.id,saved.data.request.id);
  assert.equal((await f.request('POST',own,{...payload,action:'cancel'},f.employee)).status,409);
  assert.deepEqual((await f.request('GET',own,undefined,f.admin)).data.requests,[]);
  assert.equal((await f.request('GET','/api/admin/pending',undefined,f.admin)).data.correctionRequests[0].id,saved.data.request.id);
  const target='/api/admin/correction-requests/'+saved.data.request.id+'/target';
  assert.equal((await f.request('GET',target,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',target,undefined,f.admin)).data.record.id,entry.id);
  const review='/api/admin/correction-requests/'+saved.data.request.id+'/decision';
  const decision={decision:'reviewed',reason:'Checked with the worker'};
  assert.equal((await f.request('POST',review,decision,f.employee)).status,403);
  assert.equal((await f.request('POST',review,decision,f.admin)).status,200);
  assert.equal((await f.request('GET',own,undefined,f.employee)).data.requests[0].decisionNote,decision.reason);
  assert.deepEqual((await f.request('GET','/api/admin/pending',undefined,f.admin)).data.correctionRequests,[]);
  const original=await f.db.one('SELECT status,revision,`end` FROM entries WHERE id=?',[entry.id]);
  assert.deepEqual(original,{status:'approved',revision:payload.revision,end:entry.end});
});

integration('only the owner can discard an unsubmitted receipt draft at its current revision',async t=>{
  const f=await fixture(t);
  const draft=await f.upload();
  const url='/api/receipts/'+draft.id;
  assert.equal((await f.request('DELETE',url,{revision:draft.revision},f.admin)).status,404);
  assert.equal((await f.request('DELETE',url,{revision:draft.revision+1},f.employee)).status,409);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM receipt_files WHERE receipt_id=?',[draft.id])).n),2);
  assert.equal((await f.request('DELETE',url,{revision:draft.revision},f.employee)).status,200);
  assert.equal(await f.db.one('SELECT id FROM receipts WHERE id=?',[draft.id]),null);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM receipt_files WHERE receipt_id=?',[draft.id])).n),0);
  const receipt=await f.upload();
  const submitted=await f.request('PUT','/api/receipts/'+receipt.id,{revision:receipt.revision,
    amount:12.10,receiptDate:'2026-12-07',projectId:f.pid,category:'Parking'},f.employee);
  assert.equal(submitted.status,200);
  assert.equal((await f.request('DELETE','/api/receipts/'+receipt.id,{revision:submitted.data.receipt.revision},f.employee)).status,409);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM receipt_files WHERE receipt_id=?',[receipt.id])).n),2);
});

integration('image checksum failure is detected before serving bytes', async t => {
  const f = await fixture(t), r = await f.upload();
  await f.db.execute("UPDATE receipt_files SET data=? WHERE receipt_id=? AND kind='original'", [Buffer.from('corrupt'), r.id]);
  assert.equal((await f.request('GET', `/api/receipts/${r.id}/image?original=true`, undefined, f.employee)).status, 503);
  assert.equal((await f.request('GET', `/api/receipts/${r.id}/image`, undefined, f.employee)).status, 200);
});

integration('multi-item ACK rolls back every item when any is unapproved', async t => {
  const f = await fixture(t), approved = await f.entry(), pending = await f.entry({ clientId: 'second-entry-001', workDate: '2026-12-08' });
  await f.request('POST', `/api/admin/entries/${approved.id}/approve`, { revision: 1 }, f.admin);
  assert.equal((await f.request('POST', '/api/admin/import-ack', { entryIds: [approved.id, pending.id] }, f.admin)).status, 409);
  assert.equal((await f.db.one('SELECT status FROM entries WHERE id=?', [approved.id])).status, 'approved');
  assert.equal((await f.db.one('SELECT imported_at FROM entries WHERE id=?', [approved.id])).imported_at, null);
});

integration('user assignments roll back atomically and invalid profiles stay unchanged', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, { name: 'Wrong', projectIds: ['missing-project'] }, f.admin)).status, 422);
  assert.equal((await f.db.one('SELECT name FROM users WHERE id=?', [f.uid])).name, 'Çalışan');
  for (const changes of [{ role: 'superuser' }, { phone: '0400000000' }, { workDays: [0, 0] }, { active: 'false' }, { password: 'short' }, { name: ' ' }]) assert.equal((await f.request('PUT', `/api/admin/users/${f.uid}`, changes, f.admin)).status, 422);
  assert.equal((await f.request('POST', '/api/admin/users', { username: 'bad/user', name: 'Bad', password: PASSWORD }, f.admin)).status, 422);
});

integration('auth, unknown fields, malformed JSON and private-path isolation', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('GET', '/api/me')).status, 401);
  assert.equal((await f.request('GET', '/api/me', undefined, undefined, { Authorization: "Bearer ' OR 1=1" })).status, 401);
  assert.equal((await f.request('POST', '/api/entries', { ...f.entryBody(), workerId: f.ownerId }, f.employee)).status, 422);
  assert.equal((await f.request('POST', '/api/admin/projects', { code: 'X', name: 'Y', private: true }, f.admin)).status, 422);
  for (const url of ['/.env', '/src/config.mjs', '/tests/api.test.mjs', '/%2e%2e/db.py']) assert.equal((await f.request('GET', url)).status, 404);
  assert.equal((await fetch(f.base + '/api/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{bad' })).status, 422);
  assert.equal((await f.request('POST', '/webhooks/whatsapp', { entry: [] })).status, 403);
});

integration('signed WhatsApp webhook stays idempotent and cannot regress delivery', async t => {
  const secret = 'test-only-webhook-secret';
  const f = await fixture(t, { config: { whatsappAppSecret: secret } });
  const now = new Date().toISOString();
  await f.db.execute('INSERT INTO reminders(id,user_id,work_date,phase,stage,due_at,status,message_id,detail,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)', ['synthetic-reminder', f.uid, '2026-12-07', 'start', 1, now, 'accepted', 'test-message', '', now, now]);
  for (const state of ['read', 'sent', 'read']) {
    const data = { entry: [{ changes: [{ value: { statuses: [{ id: 'test-message', status: state, timestamp: '123' }] } }] }] };
    const signature = 'sha256=' + createHmac('sha256', secret).update(JSON.stringify(data)).digest('hex');
    const result = await f.request('POST', '/webhooks/whatsapp', data, undefined, { 'X-Hub-Signature-256': signature });
    assert.equal(result.status, 200, JSON.stringify(result.data));
  }
  assert.equal((await f.db.one('SELECT status FROM reminders WHERE message_id=?', ['test-message'])).status, 'read');
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM webhook_events')).count), 2);
});

integration('WhatsApp pilot: authenticated message, confirmation, approval queues, deduplication and consent', async t => {
  const secret='synthetic-inbound-secret', phone='+32470000001', phoneId='123456789';
  const replies=[],buttons=[];
  const f=await fixture(t,{
    config:{publicUrl:'https://ekip.example.test',whatsappAssistantEnabled:true,whatsappPilotPhone:phone,
      whatsappPhoneId:phoneId,whatsappToken:'synthetic-token',whatsappGraphVersion:'v27.0',
      whatsappAppSecret:secret,whatsappVerifyToken:'synthetic-verification'},
    assistantSender:async(to,text,actions)=>{assert.equal(to,phone);replies.push(text);buttons.push(actions);}
  });
  assert.equal(f.config.whatsappAssistantReady,true);
  assert.equal(f.config.whatsappReady,false);
  const yesterday=new Date(todayAmsterdam()+'T12:00:00Z');yesterday.setUTCDate(yesterday.getUTCDate()-1);
  const day=yesterday.toISOString().slice(0,10);
  let seq=0;
  async function send(text,{id='msg-'+(++seq),from=phone,sign=secret,target=phoneId,stamp=String(Math.floor(Date.now()/1000)),buttonId}={}){
    const data={object:'whatsapp_business_account',entry:[{changes:[{field:'messages',value:{
      messaging_product:'whatsapp',metadata:{phone_number_id:target},
      messages:[{id,from:from.slice(1),timestamp:stamp,...(buttonId?{type:'interactive',interactive:{type:'button_reply',button_reply:{id:buttonId,title:'untrusted title'}}}:{type:'text',text:{body:text}})}]
    }}]}]};
    const signature='sha256='+createHmac('sha256',sign).update(JSON.stringify(data)).digest('hex');
    return f.request('POST','/webhooks/whatsapp',data,undefined,{'X-Hub-Signature-256':signature});
  }
  const count=async table=>Number((await f.db.one('SELECT COUNT(*) AS n FROM '+table)).n);
  const action=(name='confirm')=>buttons.at(-1)?.find(b=>b.id.endsWith(':'+name))?.id;
  const confirmation=()=>action();
  const tap=(buttonId,options={})=>send('',{...options,buttonId});
  const pending=async()=> (await f.request('GET','/api/admin/pending',undefined,f.admin)).data;
  assert.equal((await send('Dün saat 7 de işe başladım',{sign:'wrong'})).status,403);
  assert.equal((await send('Dün saat 7 de işe başladım')).status,200);
  assert.equal(replies.length,0,'no employee opt-in');
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee)).status,200);
  for(const options of [{from:'+32470000002'},{target:'999'},{stamp:'1504902988'}]){
    assert.equal((await send('Dün saat 7 de işe başladım',options)).status,200);
  }
  assert.equal(replies.length,0,'unknown recipient, wrong phone ID and stale sample ignored');
  assert.equal((await send('Dün saat 7 de işe başladım')).status,200);
  assert.match(replies.at(-1),/şehri yaz/);
  assert.equal((await send('Groningen')).status,200);
  assert.match(replies.at(-1),/firmayı yaz/);
  assert.equal((await send('FVDL')).status,200);
  const startCode=confirmation();assert.ok(startCode);
  assert.equal(await count('entries'),0);
  assert.deepEqual(buttons.at(-1).map(b=>b.title),['Onayla','Düzenle','İptal']);
  assert.doesNotMatch(replies.at(-1),/ONAY \d{6}|adm:[a-f0-9]{32}/);
  assert.equal((await send('evet')).status,200);
  assert.equal((await send(startCode)).status,200);
  assert.equal((await send('ONAY 123456')).status,200);
  assert.equal(await count('entries'),0,'ordinary text and typed tokens cannot confirm');
  assert.equal((await tap(startCode,{id:'confirmed-start'})).status,200);
  const afterStart=replies.length;
  assert.equal((await tap(startCode,{id:'confirmed-start'})).status,200);
  assert.equal(replies.length,afterStart);
  let row=await f.db.one('SELECT * FROM whatsapp_work_requests');
  assert.equal(row.status,'open');assert.equal(row.work_date,day);assert.equal(row.start,'07:00');
  assert.equal(row.city,'Groningen');assert.equal(row.company,'FVDL');
  assert.equal(await count('entries'),0);assert.equal((await pending()).entries.length,0);
  assert.equal((await pending()).unmapped[0].id,row.id);
  assert.equal((await f.request('GET','/api/worker-report',undefined,f.employee)).data.unmapped[0].id,row.id);
  assert.equal((await send('Dün 15:45 bitirdim mola 45')).status,200);
  const endCode=confirmation();assert.ok(endCode);
  assert.equal((await tap(action('edit'))).status,200);
  assert.match(replies.at(-1),/Düzenlemek istediğin/);
  assert.equal((await tap(endCode)).status,200);
  assert.match(replies.at(-1),/geçerli değil/);
  assert.equal((await send('3')).status,200);
  assert.match(replies.at(-1),/Mola süresini/);
  assert.equal((await send('30')).status,200);
  const editedCode=confirmation();assert.ok(editedCode);assert.notEqual(editedCode,endCode);
  assert.equal((await tap(endCode)).status,200);
  assert.equal((await f.db.one('SELECT status FROM whatsapp_work_requests')).status,'open');
  assert.equal((await tap(editedCode)).status,200);
  row=await f.db.one('SELECT * FROM whatsapp_work_requests');
  assert.equal(row.status,'submitted');assert.equal(row.end,'15:45');assert.equal(row.break_minutes,30);
  assert.equal(await count('entries'),0);
  assert.equal((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries.length,0);
  const mapUrl='/api/admin/whatsapp-work/'+row.id+'/map',mapPayload={revision:row.revision,projectId:f.pid};
  assert.equal((await f.request('POST',mapUrl,mapPayload,f.employee)).status,403);
  assert.equal((await f.request('POST',mapUrl,{...mapPayload,projectId:'missing'},f.admin)).status,422);
  const mapped=await f.request('POST',mapUrl,mapPayload,f.admin);
  assert.equal(mapped.status,200,JSON.stringify(mapped.data));
  assert.equal((await f.request('POST',mapUrl,mapPayload,f.admin)).data.entry.id,mapped.data.entry.id);
  assert.equal((await pending()).unmapped.length,0);
  row=await f.db.one('SELECT * FROM entries');
  assert.equal(row.status,'submitted');assert.equal(await count('entries'),1);
  assert.equal((await pending()).entries[0].id,row.id);
  const approved=await f.request('POST','/api/admin/entries/'+row.id+'/approve',{revision:row.revision},f.admin);
  assert.equal(approved.status,200);
  assert.equal((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries[0].id,row.id);
  const next=new Date(todayAmsterdam()+'T12:00:00Z');next.setUTCDate(next.getUTCDate()+30);
  const from=next.toISOString().slice(0,10);next.setUTCDate(next.getUTCDate()+5);const to=next.toISOString().slice(0,10);
  const sentence='izin '+from+' '+to;
  assert.equal((await f.request('PUT','/api/admin/users/'+f.ownerId,{phone:'+32470000009'},f.admin)).status,200);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.admin)).status,200);
  Object.assign(f.config,{outboundEnabled:true,whatsappLeaveRequestEnabled:true,whatsappLeaveRequestAdmin:'owner',
    whatsappPilotPhones:'+32470000001,+32470000009'});
  assert.equal((await send(sentence)).status,200);
  assert.equal(await count('leave_requests'),0);
  assert.equal((await tap(action('cancel'))).status,200);
  assert.equal(await count('leave_requests'),0);
  assert.equal((await send(sentence)).status,200);
  const leaveCode=confirmation();assert.ok(leaveCode);
  assert.equal((await tap(leaveCode,{id:'confirmed-leave'})).status,200);
  assert.equal((await tap(leaveCode,{id:'confirmed-leave'})).status,200);
  const leave=await f.db.one('SELECT * FROM leave_requests');
  assert.equal(await count('leave_requests'),1);
  assert.equal(leave.status,'submitted');assert.equal(leave.source,'whatsapp');assert.equal(leave.start_date,from);
  assert.equal(leave.end_date,to);
  assert.deepEqual(await f.db.query("SELECT user_id,entry_id FROM workflow_notifications WHERE event='leave_requested'"),
    [{user_id:f.ownerId,entry_id:leave.id}]);
  assert.equal((await f.request('GET','/api/admin/leave',undefined,f.admin)).data.requests[0].id,leave.id);
  const decision=await f.request('POST','/api/admin/leave/'+leave.id+'/decide',{revision:leave.revision,decision:'approved'},f.admin);
  assert.equal(decision.status,200);
  assert.equal((await send(sentence)).status,200);
  assert.equal((await tap(confirmation())).status,200);
  assert.match(replies.at(-1),/çakışıyor/);assert.equal(await count('leave_requests'),1);
  assert.equal((await send('Dün saat 8 de işe başladım; şehir: Groningen; firma: FVDL')).status,200);
  assert.ok(confirmation());
  assert.equal((await tap(confirmation())).status,200);
  assert.equal(await count('entries'),1,'overlapping hours must not be added');
  // Phone ownership is unique; a second profile with the same number is ignored.
  const second=await f.request('POST','/api/admin/users',{username:'second',name:'Second synthetic worker',password:PASSWORD,phone:''},f.admin);
  assert.equal(second.status,200);
  // New API forbids duplicates; simulate pre-existing legacy data to verify fail-closed routing.
  await f.db.execute('UPDATE users SET phone=? WHERE id=?',[phone,second.data.user.id]);
  const before=replies.length;
  assert.equal((await send('Merhaba')).status,200);
  assert.equal(replies.length,before);
  await f.db.execute("UPDATE users SET phone='' WHERE id=?",[second.data.user.id]);
  assert.equal((await f.request('PUT','/api/profile',{preferredLanguage:'ro'},f.employee)).status,200);
  assert.equal((await send('Bună')).status,200);
  assert.match(replies.at(-1),/Bună!/);
  assert.equal((await send('concediu '+from+' '+to)).status,200);
  assert.deepEqual(buttons.at(-1).map(b=>b.title),['Confirmă','Modifică','Anulează']);
  const expired=confirmation();
  await f.db.execute("UPDATE whatsapp_sessions SET expires_at='2000-01-01T00:00:00.000Z' WHERE user_id=?",[f.uid]);
  assert.equal((await tap(expired)).status,200);
  assert.match(replies.at(-1),/expirat/);
  assert.equal(await count('leave_requests'),1);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:false},f.employee)).status,200);
  const last=replies.length;
  assert.equal((await send(sentence)).status,200);
  assert.equal(replies.length,last);
});


integration('team calendar and exact linked worker history are admin-only, bounded and attributable',async t=>{
  const f=await fixture(t),stamp=new Date().toISOString();
  const second=await f.request('POST','/api/admin/users',{username:'calendar-second',name:'Other worker',password:PASSWORD},f.admin);
  assert.equal(second.status,200);const secondId=second.data.user.id;
  await f.db.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?)',[f.uid,'Local worker',2000,stamp]);
  await f.db.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?)',[secondId,'Other worker',2100,stamp]);
  const leave=await f.request('POST','/api/leave',{clientId:'calendar-leave-01',startDate:'2026-11-29',endDate:'2026-12-03',kind:'leave'},f.employee);
  assert.equal(leave.status,200);
  await f.db.execute('INSERT INTO absences(user_id,work_date,created_at) VALUES(?,?,?)',[secondId,'2026-12-04',stamp]);
  for(const [id,uid,status] of [['calendar-receipt-a',f.uid,'approved'],['calendar-receipt-b',secondId,'approved'],['calendar-receipt-c',f.uid,'draft']])
    await f.db.execute('INSERT INTO receipts(id,user_id,project_id,amount_cents,receipt_date,category,ocr_text,confirmed,status,filename,mime_type,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)',
      [id,uid,f.pid,1234,'2026-12-05','Other','sensitive raw text',1,status,id+'.jpg','image/jpeg',stamp,stamp]);
  const range='start=2026-12-01&end=2026-12-31';
  const calendar='/api/admin/calendar?'+range,history='/api/admin/worker-history?'+range+'&worker=Local%20worker';
  assert.equal((await f.request('GET',calendar,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',history,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET','/api/admin/calendar?start=2026-11-01&end=2026-12-31',undefined,f.admin)).status,422);
  const c=await f.request('GET',calendar,undefined,f.admin);assert.equal(c.status,200);
  assert.equal(c.data.leaves[0].startDate,'2026-11-29');assert.equal(c.data.absences[0].userId,secondId);
  assert.equal(c.data.workers.length,2);
  assert.equal(c.data.workers.find(u=>u.id===f.uid).sourceWorker,'Local worker');
  assert.equal('phone' in c.data.workers[0],false);
  const h=await f.request('GET',history,undefined,f.admin);assert.equal(h.status,200);
  assert.equal(h.data.linked,true);assert.equal(h.data.workerId,f.uid);
  assert.equal(h.data.leaves.length,1);assert.equal(h.data.receipts.length,1);
  assert.equal(h.data.receipts[0].id,'calendar-receipt-a');assert.equal(h.data.receipts[0].amount,12.34);
  assert.equal('ocrText' in h.data.receipts[0],false);
  const unknown=await f.request('GET','/api/admin/worker-history?'+range+'&worker=local%20worker',undefined,f.admin);
  assert.equal(unknown.data.linked,false);
});


integration('WhatsApp status is admin-only and never discloses credentials or employee phone',async t=>{
  const secret='status-test-secret',phone='+32470000001';
  const f=await fixture(t,{config:{publicUrl:'https://ekip.example.test',whatsappAssistantEnabled:true,whatsappPilotPhone:phone,
    whatsappPhoneId:'123456789',whatsappToken:'status-test-token',whatsappGraphVersion:'v27.0',
    whatsappAppSecret:secret,whatsappVerifyToken:'status-test-verify'}});
  const endpoint='/api/admin/whatsapp-status';
  assert.equal((await f.request('GET',endpoint,undefined,f.employee)).status,403);
  const before=await f.request('GET',endpoint,undefined,f.admin);
  assert.equal(before.status,200);assert.equal(before.data.assistantConfigured,true);
  assert.equal(before.data.pilotEmployee,true);assert.equal(before.data.pilotConsent,false);
  assert.equal(before.data.remindersEnabled,false);
  await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee);
  const status=await f.request('GET',endpoint,undefined,f.admin);
  assert.equal(status.data.pilotConsent,true);
  assert.equal(status.data.languages.find(l=>l.code==='tr').consentingWorkers,1);
  const json=JSON.stringify(status.data);
  for(const value of [phone,secret,'status-test-token','status-test-verify','123456789'])assert.equal(json.includes(value),false,value);
});
integration('WhatsApp full shift stores city and company without guessing project identity',async t=>{
  const replies=[],buttons=[],secret='full-shift-secret',phone='+32470000001',phoneId='123456789';
  const f=await fixture(t,{config:{publicUrl:'https://ekip.example.test',whatsappAssistantEnabled:true,whatsappPilotPhone:phone,
    whatsappPhoneId:phoneId,whatsappToken:'fake',whatsappGraphVersion:'v27.0',whatsappAppSecret:secret,whatsappVerifyToken:'fake'},assistantSender:async(_,text,actions)=>{replies.push(text);buttons.push(actions);}});
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee)).status,200);
  let seq=0;
  async function send(text,buttonId){
    const data={object:'whatsapp_business_account',entry:[{changes:[{field:'messages',value:{
      messaging_product:'whatsapp',metadata:{phone_number_id:phoneId},messages:[{id:'full-shift-'+(++seq),from:phone.slice(1),timestamp:String(Math.floor(Date.now()/1000)),...(buttonId?{type:'interactive',interactive:{type:'button_reply',button_reply:{id:buttonId,title:'Confirm'}}}:{type:'text',text:{body:text}})}]
    }}]}]};
    const sign='sha256='+createHmac('sha256',secret).update(JSON.stringify(data)).digest('hex');
    assert.equal((await f.request('POST','/webhooks/whatsapp',data,undefined,{'X-Hub-Signature-256':sign})).status,200);
  }
  // Two matching projects deliberately share the city.
  const second=await f.request('POST','/api/admin/projects',{code:'ALT',name:'Other project',city:'Groningen'},f.admin);
  assert.equal(second.status,200);
  await send('Dün 07:00-15:45 çalıştım mola 45 proje UNKNOWN; şehir: Groningen; firma: FVDL');
  assert.match(replies.at(-1),/Projeyi yönetici eşleştirecek/);
  assert.match(replies.at(-1),/07:00/);assert.match(replies.at(-1),/15:45/);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM entries')).n),0);
  await send('',buttons.at(-1).find(b=>b.id.endsWith(':confirm')).id);
  const request=await f.db.one('SELECT * FROM whatsapp_work_requests');
  assert.equal(request.status,'submitted');assert.equal(request.start,'07:00');assert.equal(request.end,'15:45');
  assert.equal(request.city,'Groningen');assert.equal(request.company,'FVDL');assert.equal(request.project_hint,'UNKNOWN');
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM entries')).n),0);
  assert.equal((await f.request('POST','/api/entries',f.entryBody({clientId:'overlap-new',workDate:request.work_date,start:'08:00',end:'09:00',breakMinutes:0}),f.employee)).status,409);
  const result=await f.request('POST','/api/admin/whatsapp-work/'+request.id+'/cancel',{revision:request.revision,reason:'Wrong company'},f.admin);
  assert.equal(result.status,200,JSON.stringify(result.data));
  assert.equal((await f.request('GET','/api/admin/entry-review-history',undefined,f.admin)).data.unmapped[0].status,'cancelled');
  assert.equal((await f.request('POST','/api/entries',f.entryBody({clientId:'replacement-new',workDate:request.work_date,start:'08:00',end:'09:00',breakMinutes:0}),f.employee)).status,200);
});


integration('strict snapshot distinguishes shared references and protects old project bindings',async t=>{
  const f=await fixture(t);
  const a='a'.repeat(64),b='b'.repeat(64),c='c'.repeat(64);
  const worker={userId:f.uid,name:'Worker A',rateCents:2500};
  const first={sourceKey:a,code:'TEST',name:'Test Project',city:'Groningen',customerName:'Client'};
  const second={...first,sourceKey:b,name:'Test Project West',city:'Other city'};
  const work1={sourceId:'test-work-a',workerName:worker.name,projectKey:a,workDate:'2026-12-03',start:'07:00',end:'16:00',breakMinutes:60};
  const work2={...work1,sourceId:'test-work-b',projectKey:b,workDate:'2026-12-04'};
  const snapshot=(projects,work)=>({strictProjectIdentity:true,workers:[worker],projects,work});
  const list='/api/admin/apk-project-links';
  assert.equal((await f.request('GET',list,undefined,f.employee)).status,403);
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot([first],[work1]),f.admin)).status,200);
  let result=await f.request('GET',list,undefined,f.admin);
  assert.equal(result.status,200);assert.equal(result.data.links[0].projectId,f.pid);
  assert.equal(result.data.links[0].sourceKey,a);
  const both=await f.request('PUT','/api/admin/apk-sync',snapshot([first,second],[work1,work2]),f.admin);
  assert.equal(both.status,200,JSON.stringify(both.data));
  result=await f.request('GET',list,undefined,f.admin);
  const links=result.data.links;
  assert.equal(links.length,2);
  assert.equal(links.find(x=>x.sourceKey===a).projectId,f.pid);
  assert.notEqual(links.find(x=>x.sourceKey===b).projectId,f.pid);
  const report=await f.request('GET','/api/worker-report',undefined,f.employee);
  assert.equal(report.data.records.length,2);
  assert.equal(report.data.records.find(r=>r.sourceId===work1.sourceId).projectName,first.name);
  assert.equal(report.data.records.find(r=>r.sourceId===work2.sourceId).projectName,second.name);
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot([{...second,sourceKey:a}],[]),f.admin)).status,409);
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot([{...second,sourceKey:c}],[]),f.admin)).status,409);
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot([first,{...first,sourceKey:c}],[]),f.admin)).status,422);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM apk_work')).n),2);
  assert.equal((await f.request('GET',list,undefined,f.admin)).data.links.find(x=>x.sourceKey===a).projectId,f.pid);
  assert.equal((await f.request('PUT','/api/admin/apk-sync',snapshot([first,second],[work1,work2]),f.admin)).status,200);
  assert.equal((await f.request('GET',list,undefined,f.admin)).data.links.length,2);
});


integration('only APK admins may set standard or worker reminder schedules with revisions',async t=>{
  const f=await fixture(t);
  const path='/api/admin/reminder-schedules', get=async()=> (await f.request('GET',path,undefined,f.admin)).data;
  const initial=await get();
  assert.deepEqual(initial.standard.schedule,{start:['06:30','07:00','09:05'],end:['15:15','15:45','16:15']});
  assert.equal((await f.request('GET',path,undefined,f.employee)).status,403);
  const custom={revision:0,useDefault:false,start:['06:45','07:15','09:30'],end:['15:30','16:00','16:30']};
  assert.equal((await f.request('PUT',path+'/default',custom,f.employee)).status,403);
  const saved=await f.request('PUT',path+'/default',custom,f.admin);
  assert.equal(saved.status,200,JSON.stringify(saved.data));
  assert.equal(saved.data.standard.revision,1);
  assert.deepEqual(saved.data.standard.effectiveSchedule,initial.standard.schedule);
  assert.deepEqual(saved.data.standard.schedule,{start:custom.start,end:custom.end});
  assert.ok(saved.data.standard.effectiveFrom>saved.data.today);
  assert.equal((await f.request('PUT',path+'/default',custom,f.admin)).status,409);
  assert.equal((await f.request('PUT',path+'/'+f.uid,{...custom,end:['15:30','15:00','16:30']},f.admin)).status,422);
  const own=await f.request('PUT',path+'/'+f.uid,{...custom,start:['06:15','07:15','09:15']},f.admin);
  assert.equal(own.status,200,JSON.stringify(own.data));
  const worker=own.data.workers.find(x=>x.scopeId===f.uid);
  assert.equal(worker.useDefault,false);assert.equal(worker.schedule.start[0],'06:15');
  const reset=await f.request('PUT',path+'/'+f.uid,{revision:worker.revision,useDefault:true},f.admin);
  assert.equal(reset.status,200);assert.equal(reset.data.workers.find(x=>x.scopeId===f.uid).useDefault,true);
  assert.deepEqual((await get()).standard.schedule,{start:custom.start,end:custom.end});
});


integration('manager can edit employee language and workdays and share a phone without granting consent',async t=>{
  const f=await fixture(t);
  const path='/api/admin/users/'+f.uid;
  assert.equal((await f.request('PUT',path,{preferredLanguage:'ro'},f.employee)).status,403);
  assert.equal((await f.request('PUT',path,{preferredLanguage:'xx'},f.admin)).status,422);
  const changed=await f.request('PUT',path,{preferredLanguage:'ro',workDays:[0,1,3,5]},f.admin);
  assert.equal(changed.status,200,JSON.stringify(changed.data));
  assert.equal(changed.data.user.preferredLanguage,'ro');
  assert.deepEqual(changed.data.user.workDays,[0,1,3,5]);
  assert.equal(changed.data.user.whatsappOptIn,false);
  assert.equal((await f.request('PUT',path,{whatsappOptIn:true},f.admin)).status,403);
  const duplicate=await f.request('POST','/api/admin/users',{username:'second-worker',name:'Other',password:PASSWORD,phone:changed.data.user.phone},f.admin);
  assert.equal(duplicate.status,200);
  assert.notEqual(duplicate.data.user.id,f.uid);
  assert.equal(duplicate.data.user.phone,changed.data.user.phone);
  const ownerDuplicate=await f.request('PUT','/api/admin/users/'+f.ownerId,{phone:changed.data.user.phone},f.admin);
  assert.equal(ownerDuplicate.status,200);
  const entry=await f.entry();
  assert.equal((await f.request('PUT',path,{active:false},f.admin)).status,200);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).status,401);
  assert.ok(await f.db.one('SELECT id FROM entries WHERE id=?',[entry.id]));
  assert.equal((await f.request('PUT',path,{active:true},f.admin)).status,200);
});


integration('manager can record actual employee WhatsApp permission for the exact APK-linked phone, and employee can revoke it',async t=>{
  const f=await fixture(t),url='/api/admin/users/'+f.uid,phone='+32470000001';
  const consent={whatsappOptIn:true,whatsappConsentPhone:phone};
  assert.equal((await f.request('PUT',url,consent,f.employee)).status,403);
  assert.equal((await f.request('PUT',url,consent,f.admin)).status,422);
  assert.equal((await f.request('PUT','/api/admin/apk-worker-rates',{workers:[{name:'Synthetic worker',userId:f.uid,rateCents:1600}]},f.admin)).status,200);
  assert.equal((await f.request('PUT',url,{whatsappOptIn:true},f.admin)).status,403);
  assert.equal((await f.request('PUT',url,{...consent,whatsappConsentPhone:'+32470000002'},f.admin)).status,422);
  const recorded=await f.request('PUT',url,consent,f.admin);
  assert.equal(recorded.status,200,JSON.stringify(recorded.data));
  assert.equal(recorded.data.user.whatsappOptIn,true);
  const audit=await f.db.one("SELECT details FROM audit WHERE action='whatsapp_consent_recorded' AND entity_id=?",[f.uid]);
  assert.ok(audit);
  assert.equal(JSON.parse(audit.details).method,'employee_permission_recorded_by_manager');
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:false},f.employee)).status,200);
  assert.equal((await f.request('PUT',url,{preferredLanguage:'nl'},f.admin)).data.user.whatsappOptIn,false);
  assert.equal((await f.request('PUT',url,{...consent,phone:'+32470000002'},f.admin)).status,422);
  assert.equal((await f.request('PUT',url,{phone:'+32470000002'},f.admin)).data.user.whatsappOptIn,false);
  assert.equal((await f.request('PUT',url,consent,f.admin)).status,422);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).data.user.whatsappOptIn,false);
});

integration('manager edits pending work without approval and stale edits are rejected',async t=>{
  const f=await fixture(t),entry=await f.entry();
  const url='/api/admin/entries/'+entry.id;
  const other=(await f.request('POST','/api/admin/projects',{code:'ALT',name:'Other project',city:'Other city'},f.admin)).data.project;
  const edit={revision:1,workDate:entry.workDate,projectId:other.id,start:'08:00',end:'16:45',breakMinutes:45,note:'Manager checked'};
  assert.equal((await f.request('PUT',url,edit,f.employee)).status,403);
  const updated=await f.request('PUT',url,edit,f.admin);
  assert.equal(updated.status,200,JSON.stringify(updated.data));
  assert.equal(updated.data.entry.status,'submitted');assert.equal(updated.data.entry.revision,2);
  assert.equal(updated.data.entry.workerId,f.uid);assert.equal(updated.data.entry.projectId,other.id);
  assert.equal(updated.data.entry.breakMinutes,45);assert.equal(updated.data.entry.start,'08:00');
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
  assert.equal((await f.request('PUT',url,edit,f.admin)).status,409);
  assert.equal((await f.request('POST',url+'/approve',{revision:1},f.admin)).status,409);
  assert.equal((await f.request('POST',url+'/approve',{revision:2},f.admin)).status,200);
  assert.equal((await f.request('PUT',url,{...edit,revision:2},f.admin)).status,409);
});
integration('cancelled work remains in history, cannot be revived, and allows a replacement',async t=>{
  const f=await fixture(t),entry=await f.entry();
  const url='/api/admin/entries/'+entry.id, payload={revision:1,reason:'Duplicate request'};
  assert.equal((await f.request('POST',url+'/cancel',payload,f.employee)).status,403);
  const cancelled=await f.request('POST',url+'/cancel',payload,f.admin);
  assert.equal(cancelled.status,200,JSON.stringify(cancelled.data));
  assert.equal(cancelled.data.entry.status,'cancelled');
  assert.equal(cancelled.data.entry.revision,2);
  assert.equal((await f.request('PUT','/api/entries/'+entry.id,f.entryBody({revision:2}),f.employee)).status,409);
  assert.equal((await f.request('DELETE','/api/entries/'+entry.id,{revision:2},f.employee)).status,409);
  assert.equal((await f.request('POST',url+'/approve',{revision:2},f.admin)).status,409);
  assert.equal((await f.request('GET','/api/admin/entry-review-history',undefined,f.employee)).status,403);
  const history=await f.request('GET','/api/admin/entry-review-history',undefined,f.admin);
  assert.equal(history.data.entries[0].status,'cancelled');assert.equal(history.data.entries[0].rejectionReason,payload.reason);
  const replacement=await f.entry({clientId:'replacement-id'});
  assert.notEqual(replacement.id,entry.id);
  assert.equal((await f.request('GET','/api/admin/pending',undefined,f.admin)).data.entries.length,1);
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
});
integration('an employee can withdraw current pending work without losing its receipt or approval history',async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{outboundEnabled:true,whatsappManagerWorkEnabled:true,
    whatsappManagerWorkAdmin:'owner',whatsappPilotPhones:phone}});
  await f.db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',[phone,f.ownerId]);
  const r=await f.upload();
  assert.equal((await f.request('PUT','/api/receipts/'+r.id,{revision:1,amount:12.1,receiptDate:'2026-12-07',
    projectId:f.pid,category:'Material'},f.employee)).status,200);
  const entry=await f.entry({receiptIds:[r.id]});
  const url='/api/entries/'+entry.id,review='/api/admin/entries/'+entry.id+'/approve';
  const notice=()=>f.db.one("SELECT status FROM workflow_notifications WHERE entry_id=? AND event='work_submitted'",[entry.id]);
  assert.equal((await notice()).status,'pending');
  assert.equal((await f.request('DELETE',url,{revision:2},f.employee)).status,409);
  assert.equal((await f.request('DELETE',url,{revision:1},f.admin)).status,409);
  assert.equal((await f.request('DELETE',url,{revision:1},f.employee)).status,200);
  assert.equal((await notice()).status,'cancelled');
  assert.equal((await f.request('POST',review,{revision:1},f.admin)).status,409);
  const history=await f.request('GET','/api/admin/entry-review-history',undefined,f.admin);
  assert.equal(history.data.entries.find(row=>row.id===entry.id).status,'cancelled');
  assert.deepEqual((await f.request('GET','/api/receipts/'+r.id+'/image?original=1',undefined,f.employee)).bytes,PNG);
  const replacement=await f.entry({clientId:'replacement-after-withdrawal',receiptIds:[r.id]});
  assert.equal((await f.request('POST','/api/admin/entries/'+replacement.id+'/approve',{revision:1},f.admin)).status,200);
  assert.equal((await f.request('DELETE','/api/entries/'+replacement.id,{revision:2},f.employee)).status,409);
});
integration('review approval and edit reject hours overlapping synced APK records',async t=>{
  const f=await fixture(t),entry=await f.entry(),url='/api/admin/entries/'+entry.id;
  await f.db.execute('INSERT INTO apk_work(source_id,user_id,project_id,work_date,`start`,`end`,break_minutes,rate_cents,updated_at) VALUES(?,?,?,?,?,?,?,?,?)',
    ['apk:overlap',f.uid,f.pid,entry.workDate,'07:00','12:00',30,1000,new Date().toISOString()]);
  assert.equal((await f.request('POST',url+'/approve',{revision:1},f.admin)).status,409);
  const edited=await f.request('PUT',url,{revision:1,workDate:entry.workDate,projectId:f.pid,start:'12:00',end:'17:00',breakMinutes:30,note:''},f.admin);
  assert.equal(edited.status,200,JSON.stringify(edited.data));
  assert.equal((await f.request('POST',url+'/approve',{revision:2},f.admin)).status,200);
  assert.equal((await f.request('POST','/api/entries',f.entryBody({clientId:'new-overlap',start:'07:30',end:'09:00'}),f.employee)).status,409);
});

integration('multi-pilot conversations isolate languages and confirmations; unconsented, unknown and inactive workers are ignored',async t=>{
  const secret='multi-pilot-secret',a='+32470000001',b='+32470000002',unknown='+32470000003',phoneId='123456789',replies=[];
  const f=await fixture(t,{config:{publicUrl:'https://ekip.example.test',whatsappAssistantEnabled:true,whatsappPilotPhone:a,whatsappPilotPhones:[a,b,unknown].join(','),
    whatsappPhoneId:phoneId,whatsappToken:'fake',whatsappGraphVersion:'v27.0',whatsappAppSecret:secret,whatsappVerifyToken:'fake'},
    assistantSender:async(to,text,buttons)=>replies.push({to,text,buttons})});
  const created=await f.request('POST','/api/admin/users',{username:'second',name:'Second',password:PASSWORD,role:'employee',phone:b,projectIds:[f.pid]},f.admin);
  assert.equal(created.status,200);const secondId=created.data.user.id,second=await f.login('second');
  assert.equal((await f.request('PUT','/api/profile',{preferredLanguage:'en'},second)).status,200);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee)).status,200);
  let seq=0;
  async function send(from,text,buttonId){
    const data={object:'whatsapp_business_account',entry:[{changes:[{field:'messages',value:{
      messaging_product:'whatsapp',metadata:{phone_number_id:phoneId},messages:[{id:'multi-'+(++seq),from:from.slice(1),timestamp:String(Math.floor(Date.now()/1000)),...(buttonId?{type:'interactive',interactive:{type:'button_reply',button_reply:{id:buttonId,title:'untrusted'}}}:{type:'text',text:{body:text}})}]
    }}]}]};
    const sign='sha256='+createHmac('sha256',secret).update(JSON.stringify(data)).digest('hex');
    assert.equal((await f.request('POST','/webhooks/whatsapp',data,undefined,{'X-Hub-Signature-256':sign})).status,200);
  }
  await send(b,'Hello');await send(unknown,'Hello');await send('+32470000004','Hello');assert.equal(replies.length,0);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},second)).status,200);
  await send(a,'Merhaba');assert.match(replies.at(-1).text,/Merhaba/);assert.equal(replies.at(-1).to,a);
  await send(b,'Hello');assert.match(replies.at(-1).text,/Hello/);assert.equal(replies.at(-1).to,b);
  await send(a,'Dün 07:00-15:45 çalıştım mola 45; şehir: Groningen; firma: FVDL');
  const confirmA=replies.at(-1).buttons.find(x=>x.id.endsWith(':confirm')).id;
  await send(b,'Yesterday 08:00-17:00 worked break 60; city: Antwerp; company: Example');
  const confirmB=replies.at(-1).buttons.find(x=>x.id.endsWith(':confirm')).id;
  assert.notEqual(confirmA,confirmB);
  const count=async()=>Number((await f.db.one('SELECT COUNT(*) AS n FROM whatsapp_work_requests')).n);
  await send(b,'',confirmA);assert.equal(await count(),0);
  await send(a,'',confirmA);await send(b,'',confirmB);assert.equal(await count(),2);
  const rows=await f.db.query('SELECT user_id,city,`start` FROM whatsapp_work_requests');
  assert.equal(rows.find(r=>r.user_id===f.uid).city,'Groningen');
  assert.equal(rows.find(r=>r.user_id===secondId).city,'Antwerp');
  assert.equal(rows.find(r=>r.user_id===secondId).start,'08:00');
  const status=(await f.request('GET','/api/admin/whatsapp-status',undefined,f.admin)).data;
  assert.equal(status.pilotCount,3);assert.equal(status.pilotMatchedCount,2);assert.equal(status.pilotConsentCount,2);
  for(const phone of [a,b,unknown])assert.equal(JSON.stringify(status).includes(phone),false);
  assert.equal((await f.request('PUT','/api/admin/users/'+secondId,{active:false},f.admin)).status,200);
  const n=replies.length;await send(b,'Hello');assert.equal(replies.length,n);
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:false},f.employee)).status,200);
  await send(a,'Merhaba');assert.equal(replies.length,n);
});

integration('manager creates work for another account idempotently; overlap and permission checks still apply',async t=>{
  const f=await fixture(t),url='/api/admin/entries';
  const payload={workerId:f.uid,clientId:'manager-create-001',workDate:'2026-12-09',projectId:f.pid,start:'07:00',end:'15:45',breakMinutes:45,note:'Entered by manager'};
  assert.equal((await f.request('POST',url,payload,f.employee)).status,403);
  const added=await f.request('POST',url,payload,f.admin);
  assert.equal(added.status,200,JSON.stringify(added.data));
  const row=added.data.entry;
  assert.equal(row.workerId,f.uid);assert.equal(row.status,'submitted');assert.equal(row.start,'07:00');
  const retry=await f.request('POST',url,payload,f.admin);assert.equal(retry.status,200);assert.equal(retry.data.entry.id,row.id);
  assert.equal((await f.request('POST',url,{...payload,end:'16:00'},f.admin)).status,409);
  assert.equal((await f.request('POST',url,{...payload,clientId:'manager-create-002'},f.admin)).status,409);
  assert.equal((await f.request('POST',url,{...payload,workerId:'missing',clientId:'manager-create-003'},f.admin)).status,422);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM entries')).n),1);
  assert.equal((await f.request('GET','/api/entries',undefined,f.employee)).data.entries[0].id,row.id);
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
});
integration('manager may complete or cancel drafts and correct rejected hours without bypassing approval',async t=>{
  const f=await fixture(t);
  const draft=await f.entry({clientId:'draft-manager-1',status:'draft',end:null,breakMinutes:0});
  const drafts=()=>f.request('GET','/api/admin/entry-drafts',undefined,f.admin);
  assert.equal((await f.request('GET','/api/admin/entry-drafts',undefined,f.employee)).status,403);
  assert.equal((await drafts()).data.entries[0].id,draft.id);
  const url='/api/admin/entries/'+draft.id;
  const edit={revision:draft.revision,workDate:draft.workDate,projectId:f.pid,start:'07:00',end:'15:45',breakMinutes:45,note:'Completed by manager'};
  const submitted=await f.request('PUT',url,edit,f.admin);
  assert.equal(submitted.status,200,JSON.stringify(submitted.data));
  assert.equal(submitted.data.entry.status,'submitted');assert.equal(submitted.data.entry.revision,2);
  assert.deepEqual((await drafts()).data.entries,[]);
  assert.equal((await f.request('POST',url+'/reject',{revision:2,reason:'Wrong end'},f.admin)).status,200);
  assert.equal((await f.request('PUT',url,edit,f.admin)).status,409);
  const corrected=await f.request('PUT',url,{...edit,revision:3,end:'16:00'},f.admin);
  assert.equal(corrected.status,200,JSON.stringify(corrected.data));assert.equal(corrected.data.entry.status,'submitted');assert.equal(corrected.data.entry.rejectionReason,'');
  const next=await f.entry({clientId:'draft-manager-2',workDate:'2026-12-08',status:'draft',end:null,breakMinutes:0});
  const cancelled=await f.request('POST','/api/admin/entries/'+next.id+'/cancel',{revision:next.revision,reason:'Wrong day'},f.admin);
  assert.equal(cancelled.status,200);assert.equal(cancelled.data.entry.status,'cancelled');
  assert.deepEqual((await drafts()).data.entries,[]);
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
});

integration('client signs completed draft and submitted hours without manager approval; stale preview is rejected',async t=>{
  const f=await fixture(t),week='2026-01-05';
  const draft=await f.entry({clientId:'signed-draft',workDate:week,status:'draft',start:'07:00',end:'15:45',breakMinutes:45});
  const submitted=await f.entry({clientId:'signed-submitted',workDate:'2026-01-06',status:'submitted',start:'07:00',end:'15:45',breakMinutes:45});
  const url='/api/signatures/preview?projectId='+f.pid+'&weekStart='+week;
  const first=await f.request('GET',url,undefined,f.employee);
  assert.equal(first.status,200,JSON.stringify(first.data));
  assert.equal(first.data.workRows.length,2);
  assert.equal(first.data.workRows[0].start,'07:00');
  const sharp=(await import('sharp')).default;
  const png=await sharp(Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="300" height="100"><rect width="300" height="100" fill="white"/><path d="M20 70 L60 30 L120 60 L200 25" stroke="black" stroke-width="4" fill="none"/></svg>')).png().toBuffer();
  const payload={projectId:f.pid,weekStart:week,signerName:'Synthetic site supervisor',imageBase64:'data:image/png;base64,'+png.toString('base64'),revision:null,previewHash:first.data.previewHash};
  const corrected=await f.request('PUT','/api/admin/entries/'+submitted.id,{revision:1,workDate:'2026-01-06',projectId:f.pid,start:'07:00',end:'16:00',breakMinutes:45,note:''},f.admin);
  assert.equal(corrected.status,200);
  assert.equal((await f.request('PUT','/api/signatures',payload,f.employee)).status,409);
  assert.equal((await f.db.one('SELECT status FROM entries WHERE id=?',[draft.id])).status,'draft');
  const fresh=(await f.request('GET',url,undefined,f.employee)).data;
  assert.notEqual(fresh.previewHash,first.data.previewHash);
  const signed=await f.request('PUT','/api/signatures',{...payload,previewHash:fresh.previewHash},f.employee);
  assert.equal(signed.status,200,JSON.stringify(signed.data));assert.equal(signed.data.submittedDrafts,1);
  assert.equal((await f.db.one('SELECT status FROM entries WHERE id=?',[draft.id])).status,'submitted');
  assert.equal((await f.db.one('SELECT status FROM entries WHERE id=?',[submitted.id])).status,'submitted');
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
  const list='/api/signatures?from='+week+'&to='+week;
  assert.equal((await f.request('GET',list,undefined,f.employee)).data.signatures[0].valid,true);
  assert.equal((await f.request('GET',list,undefined,f.admin)).data.signatures.length,0);
  assert.equal((await f.request('PUT','/api/signatures',{...payload,previewHash:fresh.previewHash},f.employee)).status,409);
  const updated=await f.request('PUT','/api/admin/entries/'+draft.id,{revision:2,workDate:week,projectId:f.pid,start:'07:00',end:'15:30',breakMinutes:45,note:''},f.admin);
  assert.equal(updated.status,200,JSON.stringify(updated.data));
  assert.equal((await f.request('GET',list,undefined,f.employee)).data.signatures[0].valid,false);
});

integration('customer policy sync is optional for old APKs and status notifications are consented, scoped and idempotent',async t=>{
  const config={publicUrl:'https://ekip.example.test',outboundEnabled:true,whatsappWorkflowEnabled:true,whatsappPilotPhone:'+32470000001',
    whatsappToken:'synthetic',whatsappPhoneId:'123456789',whatsappGraphVersion:'v27.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',
    whatsappWorkflowTemplates:{en:{name:'synthetic_status_en',language:'en'}}};
  const f=await fixture(t,{config});
  const base={workers:[{name:'Synthetic worker',userId:f.uid,rateCents:2000}],projects:[{sourceKey:'synthetic-project',code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic customer'}],work:[]};
  const policy={customerName:'Synthetic customer',signatureRequired:true,signatureReminder:true,whatsappUpdates:true};
  const sync=body=>f.request('PUT','/api/admin/apk-sync',body,f.admin);
  assert.equal((await sync({...base,customerWorkflows:[policy]})).status,200);
  assert.equal((await sync(base)).status,200); // old APK preserves settings
  assert.equal((await sync({...base,customerWorkflows:[{...policy,whatsappUpdates:'yes'}]})).status,422);
  assert.equal((await f.request('PUT','/api/profile',{preferredLanguage:'en',whatsappOptIn:true},f.employee)).status,200);
  const outbox=()=>f.db.query('SELECT * FROM workflow_notifications ORDER BY created_at,id');
  const a=await f.entry({clientId:'notification-a',workDate:'2026-12-07'});
  const report=await f.request('GET','/api/worker-report',undefined,f.employee);
  assert.equal(report.data.records.find(r=>r.sourceId==='team:'+a.id).signatureRequired,true);
  const returned=await f.request('POST','/api/admin/entries/'+a.id+'/reject',{revision:a.revision,reason:'Synthetic private reason'},f.admin);
  assert.equal(returned.status,200,JSON.stringify(returned.data));
  assert.equal((await outbox()).length,1);
  assert.equal((await f.request('POST','/api/admin/entries/'+a.id+'/reject',{revision:a.revision,reason:'retry'},f.admin)).status,409);
  const b=await f.entry({clientId:'notification-b',workDate:'2026-12-08'});
  const approved=await f.request('POST','/api/admin/entries/'+b.id+'/approve',{revision:b.revision},f.admin);
  assert.equal(approved.status,200);
  assert.equal((await f.request('POST','/api/admin/entries/'+b.id+'/approve',{revision:b.revision},f.admin)).status,200);
  assert.equal((await outbox()).length,2);
  const c=await f.entry({clientId:'notification-c',workDate:'2026-12-09'});
  assert.equal((await f.request('POST','/api/admin/entries/'+c.id+'/cancel',{revision:c.revision,reason:'Synthetic note'},f.admin)).status,200);
  await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-10T10:00:00.000Z',updated_at='2026-12-10T10:00:00.000Z'");
  const payloads=[],instant=new Date('2026-12-10T12:00:00Z');
  const fetchImpl=async(_url,opts)=>{
    const payload=JSON.parse(opts.body);payloads.push(payload);
    const id='synthetic-status-'+payloads.length;
    await applyStatuses(f.db,[{id,state:'delivered',timestamp:'123'}]);
    return {ok:true,json:async()=>({messages:[{id}]})};
  };
  await f.db.execute("INSERT INTO whatsapp_delivery_window VALUES('company',360,1260,720,1080,'2026-12-10',1,?)",[instant.toISOString()]);
  await deliverWorkflowNotifications(f.db,{instant:new Date('2026-12-10T10:59:00Z'),fetchImpl});
  assert.equal(payloads.length,0);
  await Promise.all([deliverWorkflowNotifications(f.db,{instant,fetchImpl}),deliverWorkflowNotifications(f.db,{instant,fetchImpl})]);
  assert.equal(payloads.length,3);
  assert.deepEqual(new Set(payloads.map(p=>p.template.components[0].parameters[1].text)),new Set(['Correction required','Manager review complete','Entry cancelled']));
  assert.ok(payloads.every(p=>p.to==='32470000001'&&p.template.language.code==='en'));
  assert.doesNotMatch(JSON.stringify(payloads),/Synthetic private reason|Synthetic note/);
  assert.ok((await outbox()).every(n=>n.status==='delivered'));
  await deliverWorkflowNotifications(f.db,{instant,fetchImpl});assert.equal(payloads.length,3);
  const status=(await f.request('GET','/api/admin/whatsapp-status',undefined,f.admin)).data;
  assert.equal(status.workflowConfigured,true);assert.equal(JSON.stringify(status).includes('+32470000001'),false);
  assert.equal((await f.request('GET','/api/admin/whatsapp-status',undefined,f.employee)).status,403);
  const d=await f.entry({clientId:'notification-d',workDate:'2026-12-10'});
  assert.equal((await f.request('POST','/api/admin/entries/'+d.id+'/reject',{revision:d.revision,reason:'Return'},f.admin)).status,200);
  await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-10T10:00:00.000Z',updated_at='2026-12-10T10:00:00.000Z' WHERE status='pending'");
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:false},f.employee)).status,200);
  await deliverWorkflowNotifications(f.db,{instant,fetchImpl});assert.equal(payloads.length,3);
  assert.equal((await outbox()).find(n=>n.entry_id===d.id).status,'cancelled');
  assert.equal((await f.request('PUT','/api/profile',{whatsappOptIn:true},f.employee)).status,200);
  assert.equal((await sync({...base,customerWorkflows:[{...policy,whatsappUpdates:false}]})).status,200);
  const e=await f.entry({clientId:'notification-e',workDate:'2026-12-11'});
  assert.equal((await f.request('POST','/api/admin/entries/'+e.id+'/reject',{revision:e.revision,reason:'Return'},f.admin)).status,200);
  assert.equal((await outbox()).length,4);

  assert.equal((await sync({...base,customerWorkflows:[policy]})).status,200);
  const pending=await f.entry({clientId:'notification-paused',workDate:'2026-12-14'});
  assert.equal((await f.request('POST','/api/admin/entries/'+pending.id+'/reject',{revision:pending.revision,reason:'Return'},f.admin)).status,200);
  const eventRoute='/api/admin/whatsapp-event-settings/'+f.uid;
  assert.equal((await outbox()).find(n=>n.entry_id===pending.id).status,'pending');
  assert.equal((await f.request('PUT',eventRoute,{revision:0,disabled:['work_returned']},f.admin)).status,200);
  assert.equal((await outbox()).find(n=>n.entry_id===pending.id).status,'cancelled');
  const paused=await f.entry({clientId:'notification-while-paused',workDate:'2026-12-15'});
  assert.equal((await f.request('POST','/api/admin/entries/'+paused.id+'/reject',{revision:paused.revision,reason:'Return'},f.admin)).status,200);
  assert.equal((await outbox()).some(n=>n.entry_id===paused.id),false);
  assert.equal((await f.request('PUT',eventRoute,{revision:1,disabled:[]},f.admin)).status,200);
  await deliverWorkflowNotifications(f.db,{instant,fetchImpl});
  assert.equal(payloads.length,3);
  assert.equal((await outbox()).find(n=>n.entry_id===pending.id).status,'cancelled');
});


integration('independent selected signature periods retain original evidence and invalidate only changed work',async t=>{
  const phone='+32470000009';
  const f=await fixture(t,{config:{outboundEnabled:true,whatsappSignatureReceivedEnabled:true,whatsappSignatureReceivedAppLinks:true,
    whatsappSignatureReceivedAdmin:'owner',whatsappPilotPhones:phone,whatsappToken:'synthetic',whatsappPhoneId:'1234',
    whatsappGraphVersion:'v99.0',whatsappAppSecret:'synthetic',whatsappVerifyToken:'synthetic',publicUrl:'https://example.test',
    whatsappSignatureReceivedTemplates:{tr:{name:'synthetic_signature_received',language:'tr'}},
  }});
  await f.db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',[phone,f.ownerId]);
  const first=await f.entry({clientId:'period-first-01',workDate:'2026-01-05',status:'draft',start:'07:00',end:'15:45',breakMinutes:45});
  const second=await f.entry({clientId:'period-second-01',workDate:'2026-01-08',status:'draft',start:'07:00',end:'15:45',breakMinutes:45});
  const sharp=(await import('sharp')).default;
  const png=await sharp(Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="300" height="100"><rect width="300" height="100" fill="white"/><path d="M20 70 L60 30 L120 60 L200 25" stroke="black" stroke-width="4" fill="none"/></svg>')).png().toBuffer();
  const preview=(start,end)=>f.request('GET','/api/period-signatures/preview?projectId='+f.pid+'&startDate='+start+'&endDate='+end,undefined,f.employee);
  const sign=(startDate,endDate,p)=>f.request('POST','/api/period-signatures',{projectId:f.pid,startDate,endDate,previewHash:p.previewHash,revision:p.previous?.revision??null,signerName:'Synthetic signer',imageBase64:'data:image/png;base64,'+png.toString('base64')},f.employee);
  const list='/api/period-signatures?from=2026-01-05&to=2026-01-11';
  assert.equal((await preview('2026-01-05','2026-02-05')).status,422);
  assert.equal((await preview('2026-01-06','2026-01-07')).status,409);
  const a=await preview('2026-01-05','2026-01-07');assert.equal(a.status,200,JSON.stringify(a.data));
  assert.deepEqual(a.data.snapshot.workRows.map(r=>r.workDate),['2026-01-05']);
  const signedA=await sign('2026-01-05','2026-01-07',a.data);
  assert.equal(signedA.status,200,JSON.stringify(signedA.data));
  assert.equal((await f.db.one('SELECT status FROM entries WHERE id=?',[first.id])).status,'submitted');
  assert.equal((await f.db.one('SELECT status FROM entries WHERE id=?',[second.id])).status,'draft');
  assert.equal((await sign('2026-01-05','2026-01-07',a.data)).status,409);
  const b=await preview('2026-01-08','2026-01-09');assert.equal(b.status,200,JSON.stringify(b.data));
  const signedB=await sign('2026-01-08','2026-01-09',b.data);assert.equal(signedB.status,200,JSON.stringify(signedB.data));
  const rows=async()=>{const r=await f.request('GET',list,undefined,f.employee);assert.equal(r.status,200,JSON.stringify(r.data));return r.data.signatures;};
  assert.equal((await rows()).filter(r=>r.valid).length,2);
  assert.equal((await f.request('GET',list,undefined,f.admin)).data.signatures.length,0);
  assert.equal((await f.request('GET','/api/admin/period-signatures?from=2026-01-05&to=2026-01-11',undefined,f.employee)).status,403);
  const image='/api/admin/period-signatures/'+signedA.data.id+'/image';
  assert.equal((await f.request('GET',image,undefined,f.employee)).status,403);
  const original=await f.request('GET',image,undefined,f.admin);assert.equal(original.status,200);
  const changed=await f.request('PUT','/api/admin/entries/'+first.id,{revision:2,workDate:'2026-01-05',projectId:f.pid,start:'07:00',end:'15:30',breakMinutes:45,note:''},f.admin);
  assert.equal(changed.status,200,JSON.stringify(changed.data));
  const after=await rows();assert.equal(after.find(r=>r.id===signedA.data.id).valid,false);assert.equal(after.find(r=>r.id===signedB.data.id).valid,true);
  const a2=await preview('2026-01-05','2026-01-07');assert.equal(a2.status,200);assert.equal(a2.data.previous.revision,1);
  const signedA2=await sign('2026-01-05','2026-01-07',a2.data);assert.equal(signedA2.status,200,JSON.stringify(signedA2.data));
  const history=await rows();assert.equal(history.length,3);assert.equal(history.find(r=>r.id===signedA.data.id).superseded,true);
  assert.equal(history.find(r=>r.id===signedA.data.id).workRows[0].end,'15:45');
  assert.equal(history.find(r=>r.id===signedA2.data.id).workRows[0].end,'15:30');
  assert.equal(history.filter(r=>r.valid).length,2);
  assert.deepEqual((await f.request('GET',image,undefined,f.admin)).bytes,original.bytes);
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
  const exact='/api/admin/period-signatures/'+signedA2.data.id;
  assert.equal((await f.request('GET',exact)).status,401);
  assert.equal((await f.request('GET',exact,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',exact,undefined,undefined,{Cookie:'adm_session='+f.admin})).status,403);
  const exactResult=await f.request('GET',exact,undefined,f.admin);
  assert.equal(exactResult.status,200);
  assert.equal(exactResult.data.signature.id,signedA2.data.id);
  assert.equal(exactResult.data.signature.valid,true);
  const landing=await f.request('GET','/open/signature/'+signedA2.data.id);
  assert.equal(landing.status,200);
  assert.match(landing.bytes.toString(),new RegExp(`adm-werkbon://signature/${signedA2.data.id}\\?origin=`));
  assert.doesNotMatch(landing.bytes.toString(),/Synthetic signer|2026-01-05/);
  const messages=[];
  const fetchImpl=async(_url,options)=>{
    messages.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({messages:[{id:'synthetic-signature-notice-'+messages.length}]})};
  };
  await f.db.execute("UPDATE workflow_notifications SET created_at='2026-12-08T10:00:00.000Z'");
  await deliverWorkflowNotifications(f.db,{instant:'2026-12-08T12:00:00Z',fetchImpl});
  await deliverWorkflowNotifications(f.db,{instant:'2026-12-08T12:05:00Z',fetchImpl});
  assert.equal(messages.length,2);
  assert.ok(messages.every(msg=>msg.to===phone.slice(1)&&msg.template.name==='synthetic_signature_received'));
  assert.deepEqual(messages.map(msg=>msg.template.components[0].parameters[1].text).sort(),
    [signedB.data.id,signedA2.data.id].map(id=>'https://example.test/open/signature/'+id).sort());
  assert.doesNotMatch(JSON.stringify(messages),/Synthetic signer|2026-01-05|Test Project/);
  assert.equal((await f.db.one("SELECT status FROM workflow_notifications WHERE entry_id=? AND event='signature_added'",[signedA.data.id])).status,'cancelled');
});


integration('PDF v2 exposes exact current signed periods, skips superseded evidence and rejects unauthorized or unrelated project reads',async t=>{
  const f=await fixture(t),key='a'.repeat(64),otherKey='b'.repeat(64),week='2026-01-05';
  const synced=await f.request('PUT','/api/admin/apk-sync',{
    workers:[{name:'Synthetic worker',userId:f.uid,rateCents:2000}],
    projects:[{sourceKey:key,code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic customer'},{sourceKey:otherKey,code:'OTHER',name:'Other Project',city:'Other',customerName:'Other customer'}],work:[]},f.admin);
  assert.equal(synced.status,200,JSON.stringify(synced.data));
  const first=await f.entry({clientId:'pdf-range-first',workDate:'2026-01-05',start:'07:00',end:'15:45',breakMinutes:45});
  await f.entry({clientId:'pdf-range-second',workDate:'2026-01-08',start:'07:00',end:'15:45',breakMinutes:45});
  await f.entry({clientId:'pdf-range-nextweek',workDate:'2026-01-12',start:'07:00',end:'15:45',breakMinutes:45});
  const sharp=(await import('sharp')).default;
  const png=await sharp(Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="300" height="100"><rect width="300" height="100" fill="white"/><path d="M20 70 L60 30 L120 60 L200 25" stroke="black" stroke-width="4" fill="none"/></svg>')).png().toBuffer();
  const sign=async(startDate,endDate)=>{
    const q=new URLSearchParams({projectId:f.pid,startDate,endDate});
    const p=await f.request('GET','/api/period-signatures/preview?'+q,undefined,f.employee);
    assert.equal(p.status,200,JSON.stringify(p.data));
    const r=await f.request('POST','/api/period-signatures',{projectId:f.pid,startDate,endDate,previewHash:p.data.previewHash,revision:p.data.previous?.revision??null,signerName:'Synthetic signer',imageBase64:'data:image/png;base64,'+png.toString('base64')},f.employee);
    assert.equal(r.status,200,JSON.stringify(r.data));return r.data;
  };
  const old=await sign(week,'2026-01-07');
  const current=await sign(week,'2026-01-07');
  const cross=await sign('2026-01-08','2026-01-12');
  const url='/api/admin/signatures/pdf-v2?weekStart='+week+'&projectKey='+key;
  assert.equal((await f.request('GET',url,undefined,f.employee)).status,403);
  const read=async()=>{const r=await f.request('GET',url,undefined,f.admin);assert.equal(r.status,200,JSON.stringify(r.data));assert.equal(r.data.projectId,f.pid);return r.data.signatures;};
  const rows=await read();assert.equal(rows.length,2);
  assert.equal(rows.some(r=>r.id===old.id),false);
  assert.ok(rows.every(r=>r.valid&&r.linkedWorker==='Synthetic worker'&&r.projectId===f.pid&&r.imageBase64));
  assert.deepEqual(rows.find(r=>r.id===cross.id).workRows.map(r=>r.workDate),['2026-01-08','2026-01-12']);
  const other=await f.request('GET',url.replace(key,otherKey),undefined,f.admin);
  assert.equal(other.status,200);assert.deepEqual(other.data.signatures,[]);
  const legacy=await f.request('GET','/api/admin/signatures/pdf?weekStart='+week+'&projectKey='+key,undefined,f.admin);
  assert.equal(legacy.status,200);assert.deepEqual(legacy.data.signatures,[]);
  const changed=await f.request('PUT','/api/admin/entries/'+first.id,{revision:first.revision,workDate:week,projectId:f.pid,start:'07:00',end:'15:30',breakMinutes:45,note:''},f.admin);
  assert.equal(changed.status,200,JSON.stringify(changed.data));
  const after=await read();
  assert.equal(after.find(r=>r.id===current.id).valid,false);assert.equal(after.find(r=>r.id===current.id).imageBase64,null);
  assert.equal(after.find(r=>r.id===cross.id).valid,true);
});


integration('approval-free import reserves an exact revision and completes only after revision checked local acknowledgement',async t=>{
  const f=await fixture(t),key='c'.repeat(64);
  const a=await f.entry({clientId:'auto-claim-first',workDate:'2026-01-05',start:'07:00',end:'15:45',breakMinutes:45});
  const prepare=(row,p={},token=f.admin)=>f.request('POST','/api/admin/entries/'+row.id+'/prepare-import',{revision:row.revision,workerId:f.uid,workerName:'Synthetic worker',projectKey:key,...p},token);
  const complete=(row,p={},token=f.admin)=>f.request('POST','/api/admin/entries/'+row.id+'/complete-import',{revision:row.revision,...p},token);
  assert.equal((await prepare(a)).status,409,'No guessing before bindings exist');
  const bound=await f.request('PUT','/api/admin/apk-sync',{workers:[{name:'Synthetic worker',userId:f.uid,rateCents:2000}],projects:[{sourceKey:key,code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic customer'}],work:[]},f.admin);
  assert.equal(bound.status,200,JSON.stringify(bound.data));
  assert.equal((await prepare(a,{},f.employee)).status,403);
  assert.equal((await prepare(a,{revision:a.revision+1})).status,409);
  assert.equal((await prepare(a,{workerName:'Wrong worker'})).status,409);
  assert.equal((await prepare(a,{projectKey:'d'.repeat(64)})).status,409);
  assert.equal((await complete(a)).status,409);
  const attempts=await Promise.all([prepare(a),prepare(a)]);
  assert.deepEqual(attempts.map(r=>r.status).sort(),[200,409]);
  const ready=attempts.find(r=>r.status===200).data.entry;
  assert.equal(ready.automaticImport,true);assert.equal(ready.status,'approved');
  const reserved=await f.db.one('SELECT * FROM entries WHERE id=?',[a.id]);
  assert.equal(reserved.approved_by,null);
  assert.equal((await f.request('POST','/api/admin/import-ack',{entryIds:[a.id]},f.admin)).status,409);
  assert.equal((await complete(ready,{revision:ready.revision+1})).status,409);
  assert.equal((await complete(ready,{},f.employee)).status,403);
  assert.equal((await f.request('PUT','/api/admin/entries/'+a.id,{revision:a.revision,workDate:a.workDate,projectId:f.pid,start:'07:00',end:'15:00',breakMinutes:45,note:''},f.admin)).status,409);
  const ack=await complete(ready);assert.equal(ack.status,200,JSON.stringify(ack.data));assert.equal(ack.data.entry.status,'imported');
  assert.equal((await complete(ready)).status,200);
  assert.equal(Number((await f.db.one("SELECT COUNT(*) AS n FROM audit WHERE entity_id=? AND action='entry_auto_import_completed'",[a.id])).n),1);
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
  const draft=await f.entry({clientId:'auto-claim-draft',workDate:'2026-01-06',status:'draft',end:null,breakMinutes:0});
  assert.equal((await prepare(draft)).status,409);
  const future=await f.entry({clientId:'auto-claim-future',workDate:'2099-01-01'});
  assert.equal((await prepare(future)).status,422);
});


integration('imported work corrections preserve evidence, reopen exact revision and block stale snapshots',async t=>{
  const f=await fixture(t),key='a'.repeat(64),date='2026-01-05';
  const base={workers:[{name:'Synthetic worker',userId:f.uid,rateCents:2000}],projects:[{sourceKey:key,code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic customer'}],work:[]};
  const sync=work=>f.request('PUT','/api/admin/apk-sync',{...base,work},f.admin);
  assert.equal((await sync([])).status,200);
  const e=await f.entry({clientId:'correct-import-01',workDate:date,start:'07:00',end:'15:45',breakMinutes:45});
  const claim=async(revision)=>{
    const p=await f.request('POST','/api/admin/entries/'+e.id+'/prepare-import',{revision,workerId:f.uid,workerName:'Synthetic worker',projectKey:key},f.admin);
    assert.equal(p.status,200,JSON.stringify(p.data));
    const a=await f.request('POST','/api/admin/entries/'+e.id+'/complete-import',{revision},f.admin);
    assert.equal(a.status,200,JSON.stringify(a.data));return a.data.entry;
  };
  const imported=await claim(e.revision);
  const direct='/api/admin/entries/'+e.id+'/werkbon';
  assert.equal((await f.request('GET',direct,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET',direct,undefined,f.admin)).data.entry.revision,imported.revision);
  const oldWork={sourceId:'team:'+e.id,workerName:'Synthetic worker',projectKey:key,workDate:date,start:'07:00',end:'15:45',breakMinutes:45};
  assert.equal((await sync([oldWork])).status,200);
  const prepare=(payload,token=f.admin)=>f.request('POST','/api/admin/entries/'+e.id+'/prepare-correction',payload,token);
  const payload={revision:imported.revision,action:'edit',workDate:date,projectId:f.pid,start:'07:00',end:'15:30',breakMinutes:45,note:'Synthetic correction'};
  assert.equal((await prepare(payload,f.employee)).status,403);
  assert.equal((await prepare({...payload,revision:99})).status,409);
  const p=await prepare(payload);assert.equal(p.status,200,JSON.stringify(p.data));
  const op=p.data.correction;assert.equal(op.original.end,'15:45');
  assert.equal((await prepare(payload)).data.correction.id,op.id);
  assert.equal((await prepare({revision:imported.revision,action:'reject',reason:'Other action'})).status,409);
  const pending=await f.request('GET','/api/admin/entries/'+e.id+'/correction',undefined,f.admin);
  assert.equal(pending.data.correction.id,op.id);
  assert.equal((await f.request('GET','/api/admin/entries/'+e.id+'/correction',undefined,f.employee)).status,403);
  const complete=(id,revision)=>f.request('POST','/api/admin/work-corrections/'+id+'/complete',{revision},f.admin);
  assert.equal((await complete(op.id,99)).status,409);
  const completed=await complete(op.id,imported.revision);
  assert.equal(completed.status,200,JSON.stringify(completed.data));
  assert.equal(completed.data.entry.status,'imported');assert.equal(completed.data.entry.end,'15:30');
  assert.equal(completed.data.entry.revision,imported.revision+1);
  assert.equal(await f.db.one('SELECT * FROM apk_work WHERE source_id=?',[oldWork.sourceId]),null);
  assert.equal((await sync([oldWork])).status,409);
  assert.equal((await complete(op.id,imported.revision)).status,200);
  const revised=completed.data.entry;
  const saved=await f.request('GET','/api/admin/work-corrections/'+op.id,undefined,f.admin);
  assert.equal(saved.data.correction.state,'completed');
  assert.equal((await f.request('GET','/api/admin/work-corrections/'+op.id,undefined,f.employee)).status,403);
  assert.deepEqual((await f.request('GET','/api/admin/export',undefined,f.admin)).data.entries,[]);
  const newWork={...oldWork,end:'15:30'};
  assert.equal((await sync([newWork])).status,200);
  assert.equal((await sync([oldWork])).status,409);
  assert.equal((await f.db.one('SELECT * FROM apk_work WHERE source_id=?',[oldWork.sourceId])).end,'15:30');
  const reject=await prepare({revision:revised.revision,action:'reject',reason:'Check departure'});
  assert.equal(reject.status,200,JSON.stringify(reject.data));
  const returned=await complete(reject.data.correction.id,revised.revision);
  assert.equal(returned.status,200,JSON.stringify(returned.data));assert.equal(returned.data.entry.status,'rejected');
  assert.equal((await sync([newWork])).status,409);
  const employee=await f.request('PUT','/api/entries/'+e.id,f.entryBody({clientId:'correct-import-01',revision:returned.data.entry.revision,workDate:date,start:'07:00',end:'15:45',breakMinutes:45}),f.employee);
  assert.equal(employee.status,200,JSON.stringify(employee.data));
  const again=await claim(employee.data.entry.revision);
  const cancel=await prepare({revision:again.revision,action:'cancel',reason:'Duplicate request'});
  assert.equal(cancel.status,200,JSON.stringify(cancel.data));
  assert.equal((await complete(cancel.data.correction.id,again.revision)).data.entry.status,'cancelled');
  assert.equal((await f.request('GET',direct,undefined,f.admin)).status,404);
  assert.equal((await sync([oldWork])).status,409);
  const history=await f.db.query('SELECT * FROM work_corrections WHERE entry_id=? ORDER BY entry_revision',[e.id]);
  assert.deepEqual(history.map(r=>r.state),['completed','completed','completed']);
  assert.equal(JSON.parse(history[0].original_json).end,'15:45');
});

integration('Werkbon can correct an exact approved record already saved on the APK before import acknowledgement',async t=>{
  const f=await fixture(t),key='a'.repeat(64),date='2026-01-05';
  const setup={workers:[{name:'Synthetic worker',userId:f.uid,rateCents:2000}],
    projects:[{sourceKey:key,code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic customer'}],work:[]};
  assert.equal((await f.request('PUT','/api/admin/apk-sync',setup,f.admin)).status,200);
  const saved=await f.entry({workDate:date,start:'07:00',end:'15:45',breakMinutes:45});
  const base='/api/admin/entries/'+saved.id;
  assert.equal((await f.request('GET',base+'/werkbon',undefined,f.admin)).status,404);
  assert.equal((await f.request('POST',base+'/approve',{revision:saved.revision},f.admin)).status,200);
  const approved=(await f.request('GET',base+'/werkbon',undefined,f.admin)).data.entry;
  assert.equal(approved.status,'approved');
  const payload={revision:approved.revision,action:'edit',workDate:date,projectId:f.pid,start:'08:00',end:'16:00',breakMinutes:30,note:'',reason:''};
  const prepared=await f.request('POST',base+'/prepare-correction',payload,f.admin);
  assert.equal(prepared.status,200,JSON.stringify(prepared.data));
  const done=await f.request('POST','/api/admin/work-corrections/'+prepared.data.correction.id+'/complete',{revision:approved.revision},f.admin);
  assert.equal(done.status,200,JSON.stringify(done.data));
  const report=await f.request('GET','/api/worker-report',undefined,f.employee);
  assert.deepEqual(report.data.records.map(row=>[row.start,row.end,row.breakMinutes,row.status]),[['08:00','16:00',30,'imported']]);
});


integration('Bestelling mailbox is admin APK only and disabled by default',async t=>{
  let calls=0;
  const f=await fixture(t,{bestellingFetch:async()=>{calls++;throw Error('must not fetch');}});
  const body={customerNames:['Synthetic customer']};
  assert.equal((await f.request('POST','/api/admin/bestelling-mail/scan',body,f.employee)).status,403);
  assert.equal((await f.request('POST','/api/admin/bestelling-mail/scan',body,undefined)).status,401);
  assert.equal((await f.request('POST','/api/admin/bestelling-mail/pdf',{...body,messageId:'a',partId:'1'},f.employee)).status,403);
  const response=await f.request('POST','/api/admin/bestelling-mail/scan',body,f.admin);
  assert.equal(response.status,200);assert.deepEqual(response.data,{enabled:false,configured:false,candidates:[],truncated:false});
  assert.equal(calls,0);
});

integration('Bestelling alert policy is admin-only and empty snapshot removes tracking',async t=>{
  const f=await fixture(t),url='/api/admin/bestelling-mail/policies';
  assert.equal((await f.request('PUT',url,{customerNames:['Synthetic BE']},f.employee)).status,403);
  assert.equal((await f.request('PUT',url,{customerNames:['Synthetic BE','synthetic be']},f.admin)).status,422);
  const a=await f.request('PUT',url,{customerNames:['Synthetic BE']},f.admin);
  assert.equal(a.status,200);assert.equal(a.data.ok,true);
  assert.equal((await f.db.query('SELECT customer_name FROM bestelling_mail_policies')).length,1);
  assert.equal((await f.request('PUT',url,{customerNames:[]},f.admin)).status,200);
  assert.equal((await f.db.query('SELECT customer_name FROM bestelling_mail_policies')).length,0);
});


integration('APK project-only catalog refreshes choices and signature policy independently of payroll while preserving historical work',async t=>{
  const f=await fixture(t),url='/api/admin/apk-project-catalog';
  const a={sourceKey:'a'.repeat(64),code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic FVDL'};
  const b={sourceKey:'b'.repeat(64),code:'SITEB',name:'Ninove IPXL',city:'Ninove',customerName:'Synthetic signed'};
  const workflows=[{customerName:a.customerName,signatureRequired:false,signatureReminder:false,whatsappUpdates:true},{customerName:b.customerName,signatureRequired:true,signatureReminder:true,whatsappUpdates:true}];
  const payload=projects=>({strictProjectIdentity:true,catalogComplete:true,projects,customerWorkflows:workflows});
  const put=projects=>f.request('PUT',url,payload(projects),f.admin);
  const before=await f.entry();
  assert.equal((await f.request('PUT',url,payload([a,b]),f.employee)).status,403);
  const result=await put([a,b]);assert.equal(result.status,200,JSON.stringify(result.data));
  const get=async(token=f.admin)=>(await f.request('GET','/api/projects',undefined,token)).data.projects;
  const list=await get();assert.equal(list.length,2);
  assert.deepEqual((await get(f.employee)).map(p=>p.code),['TEST']);
  assert.equal(list.find(p=>p.code==='TEST').signatureRequired,false);
  assert.equal(list.find(p=>p.code==='SITEB').signatureRequired,true);
  assert.equal(list.find(p=>p.code==='SITEB').customerName,b.customerName);
  assert.equal((await put([b])).status,200);
  assert.deepEqual((await get()).map(p=>p.code),['SITEB']);
  assert.ok(await f.db.one('SELECT id FROM entries WHERE id=?',[before.id]));
  assert.equal((await f.request('GET','/api/worker-report',undefined,f.employee)).data.records.find(r=>r.sourceId==='team:'+before.id).projectName,'Test Project');
  assert.equal((await f.request('POST','/api/entries',f.entryBody({clientId:'retired-project',workDate:'2026-12-01'}),f.employee)).status,422);
  assert.equal((await put([a,b])).status,200);
  assert.equal((await get()).find(p=>p.code==='TEST').id,f.pid);
});

integration('exact project code correction keeps the portal id, assignments and historical work',async t=>{
  const f=await fixture(t),url='/api/admin/apk-project-catalog';
  const a={sourceKey:'a'.repeat(64),code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic BE'};
  const b={sourceKey:'b'.repeat(64),code:'SECOND',name:'Other site',city:'Ninove',customerName:'Synthetic NL'};
  const payload=projects=>({strictProjectIdentity:true,catalogComplete:true,projects,customerWorkflows:[]});
  const put=(projects,token=f.admin)=>f.request('PUT',url,payload(projects),token);
  const old=await f.entry();
  assert.equal((await put([a,b])).status,200);
  const previousIdentity={code:a.code,name:a.name,customerName:a.customerName};
  const corrected={...a,code:'FIXED',name:'New name',previousIdentity};
  assert.equal((await put([corrected,b],f.employee)).status,403);
  assert.equal((await put([{...corrected,previousIdentity:{...previousIdentity,customerName:b.customerName}},b])).status,409);
  assert.equal((await put([{...corrected,code:b.code},b])).status,409);
  const result=await put([corrected,b]);
  assert.equal(result.status,200,JSON.stringify(result.data));
  assert.equal(result.data.projectLinks.find(p=>p.sourceKey===a.sourceKey).id,f.pid);
  assert.equal((await put([corrected,b])).status,200);
  assert.equal((await put([a,b])).status,409);
  assert.equal((await f.db.one('SELECT project_id FROM entries WHERE id=?',[old.id])).project_id,f.pid);
  const visible=(await f.request('GET','/api/projects',undefined,f.employee)).data.projects;
  assert.deepEqual(visible.map(p=>[p.id,p.code,p.customerName]),[[f.pid,'FIXED',a.customerName]]);
  assert.equal((await f.db.one('SELECT customer_name FROM apk_project_links WHERE source_key=?',[b.sourceKey])).customer_name,b.customerName);
});

integration('automatic snapshots cannot retire omitted portal projects or clear their history and policy',async t=>{
  const f=await fixture(t);
  const a={sourceKey:'a'.repeat(64),code:'TEST',name:'Test Project',city:'Groningen',customerName:'Example customer'};
  const b={sourceKey:'b'.repeat(64),code:'OTHER',name:'Second site',city:'Brussels',customerName:'Other customer'};
  const policy={customerName:a.customerName,signatureRequired:true,signatureReminder:false,whatsappUpdates:true};
  const worker={userId:f.uid,name:'Example worker',rateCents:2500};
  const work={sourceId:'existing-a',workerName:worker.name,projectKey:a.sourceKey,workDate:'2026-12-03',start:'07:00',end:'16:00',breakMinutes:60};
  const payload={strictProjectIdentity:true,catalogComplete:true,projects:[a],customerWorkflows:[policy]};
  const catalog=body=>f.request('PUT','/api/admin/apk-project-catalog',body,f.admin);
  const sync=body=>f.request('PUT','/api/admin/apk-sync',body,f.admin);
  assert.equal((await sync({...payload,workers:[worker],work:[work]})).status,200);
  const incomplete={...payload,automatic:true,projects:[b],customerWorkflows:[]};
  assert.equal((await catalog({...incomplete,projects:[]})).status,409);
  assert.equal((await catalog(incomplete)).status,409);
  assert.equal((await sync({...incomplete,workers:[worker],work:[]})).status,409);
  assert.equal((await f.db.one('SELECT source_id FROM apk_work WHERE source_id=?',[work.sourceId])).source_id,work.sourceId);
  const projects=(await f.request('GET','/api/projects',undefined,f.admin)).data.projects;
  assert.deepEqual(projects.map(p=>[p.code,p.signatureRequired]),[['TEST',true]]);
  assert.equal((await catalog({...payload,automatic:true,customerWorkflows:[]})).status,200);
  assert.equal((await f.request('GET','/api/projects',undefined,f.admin)).data.projects[0].signatureRequired,true);
  assert.equal((await catalog({...payload,automatic:true,projects:[{...a,active:false},b]})).status,200);
  const links=(await f.request('GET','/api/admin/apk-project-links',undefined,f.admin)).data.links;
  assert.equal(links.find(p=>p.sourceKey===a.sourceKey).active,false);
  assert.equal((await catalog(incomplete)).status,200);
});

integration('customer grant covers new same-customer catalog projects but not another customer',async t=>{
  const f=await fixture(t),url='/api/admin/apk-project-catalog';
  const a={sourceKey:'a'.repeat(64),code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic FVDL'};
  const b={sourceKey:'b'.repeat(64),code:'SAME',name:'Other site',city:'Ninove',customerName:a.customerName};
  const c={sourceKey:'c'.repeat(64),code:'OTHER',name:'Other customer site',city:'Luik',customerName:'Synthetic Gozen'};
  const result=await f.request('PUT',url,{strictProjectIdentity:true,catalogComplete:true,projects:[a,b,c],customerWorkflows:[]},f.admin);
  assert.equal(result.status,200,JSON.stringify(result.data));
  const projects=(await f.request('GET','/api/projects',undefined,f.employee)).data.projects;
  assert.deepEqual(new Set(projects.map(p=>p.code)),new Set(['TEST','SAME']));
  const all=(await f.request('GET','/api/projects',undefined,f.admin)).data.projects;
  const blocked=all.find(p=>p.code==='OTHER');
  assert.equal((await f.request('POST','/api/entries',f.entryBody({projectId:blocked.id}),f.employee)).status,403);
  await f.entry({projectId:projects.find(p=>p.code==='SAME').id});
});
integration('worker can change and cancel own approved leave using current revision',async t=>{
  const f=await fixture(t),payload={clientId:'leave-approval-edit',startDate:'2026-12-30',endDate:'2026-12-31',kind:'leave',note:''};
  const made=await f.request('POST','/api/leave',payload,f.employee);assert.equal(made.status,200,JSON.stringify(made.data));
  const id=made.data.request.id;
  const decision=await f.request('POST','/api/admin/leave/'+id+'/decide',{revision:1,decision:'approved',reason:''},f.admin);assert.equal(decision.status,200);
  const edit=await f.request('PUT','/api/leave/'+id,{...payload,endDate:'2026-12-30',revision:2},f.employee);
  assert.equal(edit.status,200,JSON.stringify(edit.data));assert.equal(edit.data.request.status,'submitted');
  assert.equal((await f.request('POST','/api/admin/leave/'+id+'/decide',{revision:3,decision:'approved',reason:''},f.admin)).status,200);
  assert.equal((await f.request('DELETE','/api/leave/'+id,{revision:3},f.employee)).status,409);
  assert.equal((await f.request('DELETE','/api/leave/'+id,{revision:4},f.employee)).status,200);
  assert.equal((await f.db.one('SELECT status FROM leave_requests WHERE id=?',[id])).status,'cancelled');
});


integration('APK customer assignment editor uses exact customer groups, preserves inactive anchors and rejects stale writes',async t=>{
  const f=await fixture(t),entry=await f.entry();
  const make=async(name,customerName,key)=>{
    const res=await f.request('POST','/api/admin/projects',{code:'SAME-CODE',name,city:'Test city'},f.admin);
    assert.equal(res.status,200);
    const id=res.data.project.id;
    if(customerName!==null)await f.db.execute('INSERT INTO apk_project_links(source_key,project_id,customer_name,updated_at) VALUES(?,?,?,?)',[key.repeat(64),id,customerName,new Date().toISOString()]);
    return id;
  };
  const be=await make('BE site','Synthetic BE','a');
  const be2=await make('Second BE site','Synthetic BE','b');
  const nl=await make('NL site','Synthetic NL','c');
  const unlinked=await make('No customer',null,'d');
  const ownerUrl='/api/admin/users/'+f.ownerId+'/customer-access';
  const owner=await f.request('GET',ownerUrl,undefined,f.admin);
  assert.equal(owner.status,200);
  assert.equal(owner.data.unrestricted,true);
  assert.ok(owner.data.groups.find(g=>g.key==='customer:Synthetic BE').selected);
  assert.ok(owner.data.groups.find(g=>g.key==='customer:Synthetic NL').selected);
  assert.equal((await f.request('PUT',ownerUrl,{revision:owner.data.revision,selectedKeys:[]},f.admin)).status,409);
  const url='/api/admin/users/'+f.uid+'/customer-access';
  const get=async()=>{
    const result=await f.request('GET',url,undefined,f.admin);
    assert.equal(result.status,200,JSON.stringify(result.data));return result.data;
  };
  const save=(snapshot,selectedKeys,token=f.admin)=>f.request('PUT',url,{revision:snapshot.revision,selectedKeys},token);
  assert.equal((await f.request('GET',url,undefined,f.employee)).status,403);
  const initial=await get();
  assert.equal(initial.groups.find(g=>g.key==='project:'+f.pid).selected,true);
  assert.equal(initial.groups.find(g=>g.key==='customer:Synthetic BE').activeCount,2);
  assert.equal(initial.groups.find(g=>g.key==='customer:Synthetic NL').selected,false);
  const selection=['project:'+f.pid,'customer:Synthetic BE'];
  assert.equal((await save(initial,selection,f.employee)).status,403);
  assert.equal((await save(initial,['invalid-group'])).status,422);
  assert.equal((await save(initial,['customer:Synthetic BE','customer:Synthetic BE'])).status,422);
  const added=await save(initial,selection);
  assert.equal(added.status,200,JSON.stringify(added.data));
  const visible=async()=>new Set((await f.request('GET','/api/projects',undefined,f.employee)).data.projects.map(p=>p.id));
  assert.deepEqual(await visible(),new Set([f.pid,be,be2]));
  assert.equal((await f.request('POST','/api/entries',f.entryBody({clientId:'blocked-nl-entry',projectId:nl}),f.employee)).status,403);
  assert.equal((await save(initial,['customer:Synthetic NL'])).status,409);
  const anchor=(await f.db.one('SELECT a.project_id FROM assignments a JOIN apk_project_links l ON l.project_id=a.project_id WHERE a.user_id=? AND l.customer_name=?',[f.uid,'Synthetic BE'])).project_id;
  // Retire both original projects; the existing grant still covers future projects of the exact customer.
  await f.db.execute('UPDATE projects SET active=0 WHERE id IN (?,?)',[be,be2]);
  const retired=await get();
  assert.equal(retired.groups.find(g=>g.key==='customer:Synthetic BE').selected,true);
  assert.equal(retired.groups.find(g=>g.key==='customer:Synthetic BE').activeCount,0);
  assert.equal((await save(retired,selection)).status,200);
  assert.ok(await f.db.one('SELECT 1 FROM assignments WHERE user_id=? AND project_id=?',[f.uid,anchor]));
  const future=await make('New BE site','Synthetic BE','e');
  assert.deepEqual(await visible(),new Set([f.pid,future]));
  assert.equal((await save(retired,[])).status,409);
  const latest=await get();
  const changed=await save(latest,['customer:Synthetic NL','project:'+unlinked]);
  assert.equal(changed.status,200,JSON.stringify(changed.data));
  assert.deepEqual(await visible(),new Set([nl,unlinked]));
  assert.ok((await f.request('GET','/api/entries',undefined,f.employee)).data.entries.some(e=>e.id===entry.id),'Existing hours survive a revoked grant');
  const cleared=await save(await get(),[]);
  assert.equal(cleared.status,200);assert.deepEqual(await visible(),new Set());
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM entries WHERE id=?',[entry.id])).count),1);
});


integration('Timewax requires an explicit grant, isolates resource plans and cannot write hours',async t=>{
  const calls=[];
  const f=await fixture(t,{timewaxFetch:async(url,options)=>{
    calls.push({url:String(url),method:options.method});
    if(String(url)==='https://oauth2.googleapis.com/token')return Response.json({access_token:'synthetic',token_type:'Bearer',scope:'https://www.googleapis.com/auth/calendar.events.readonly'});
    assert.match(String(url),/calendar\/v3\/calendars\/work%40group.calendar.google.com\/events/);
    return Response.json({items:[
      {id:'a',summary:'[ADM-TIMEWAX-A] Groningen site',start:{dateTime:'2026-12-07T07:00:00+01:00'},end:{dateTime:'2026-12-07T15:45:00+01:00'},description:'not disclosed'},
      {id:'b',summary:'Private appointment',start:{date:'2026-12-07'},end:{date:'2026-12-08'}},
      {id:'c',summary:'[ADM-TIMEWAX-B] Other resource',start:{date:'2026-12-07'},end:{date:'2026-12-08'}}
    ]});
  }});
  Object.assign(f.config,{timewaxEnabled:true,timewaxGoogleClientId:'test',timewaxGoogleClientSecret:'test',timewaxGoogleRefreshToken:'test',
    timewaxMappings:[{userId:f.uid,calendarId:'work@group.calendar.google.com',titlePrefix:'[ADM-TIMEWAX-A] '}]});
  const q='?start=2026-12-01&end=2026-12-31',access='/api/admin/timewax-access';
  const grant=(enabled,expectedEnabled,token=f.admin)=>f.request('PUT',access,{changes:[{userId:f.uid,enabled,expectedEnabled}]},token);
  assert.equal((await f.request('GET','/api/timewax'+q,undefined,f.employee)).status,403);
  assert.equal(calls.length,0);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).data.settings.timewaxAvailable,false);
  assert.equal((await grant(true,false,f.employee)).status,403);
  assert.equal((await f.request('GET',access,undefined,f.employee)).status,403);
  assert.equal((await grant(true,false)).status,200);
  assert.equal((await grant(true,false)).status,409);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).data.settings.timewaxAvailable,true);
  assert.equal((await f.request('GET','/api/timewax'+q+'&workerId='+f.ownerId,undefined,f.employee)).status,422);
  assert.equal((await f.request('GET','/api/timewax?start=2026-01-01&end=2026-12-31',undefined,f.employee)).status,422);
  const result=await f.request('GET','/api/timewax'+q,undefined,f.employee);
  assert.equal(result.status,200,JSON.stringify(result.data));
  assert.deepEqual(result.data.events,[{title:'Groningen site',startDate:'2026-12-07',endDate:'2026-12-07',endAtDate:'2026-12-07',startTime:'07:00',endTime:'15:45',allDay:false}]);
  assert.doesNotMatch(JSON.stringify(result.data),/Private appointment|Other resource|calendar.google.com|not disclosed/);
  assert.equal((await f.request('GET','/api/admin/timewax'+q+'&workerId='+f.uid,undefined,f.admin)).status,200);
  assert.equal((await f.request('GET','/api/admin/timewax'+q+'&workerId='+f.uid,undefined,f.employee)).status,403);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM entries')).n),0);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM apk_work')).n),0);
  assert.ok(calls.every(c=>c.url==='https://oauth2.googleapis.com/token'?c.method==='POST':c.method==='GET'));
  f.config.timewaxMappings[0].titlePrefix='[ADM-NEW-SOURCE] ';
  assert.equal((await f.request('GET','/api/timewax'+q,undefined,f.employee)).status,403);
  assert.equal((await grant(false,true)).status,200);
  const before=calls.length;
  assert.equal((await f.request('GET','/api/timewax'+q,undefined,f.employee)).status,403);
  assert.equal(calls.length,before);
});

integration('Timewax independent employee selection and revocation persist; rejected batches stay atomic',async t=>{
  const f=await fixture(t),url='/api/admin/timewax-access';
  const second=await f.request('POST','/api/admin/users',{username:'second',name:'Second synthetic worker',password:PASSWORD,role:'employee',projectIds:[f.pid]},f.admin);
  assert.equal(second.status,200,JSON.stringify(second.data));
  const other=second.data.user.id,otherToken=await f.login('second');
  const save=changes=>f.request('PUT',url,{changes},f.admin);
  const flags=async()=>Object.fromEntries((await f.request('GET',url,undefined,f.admin)).data.accounts.map(a=>[a.id,a.enabled]));
  const grant=(userId,enabled,expectedEnabled)=>({userId,enabled,expectedEnabled});
  assert.equal((await save([grant(f.uid,true,false),grant(other,true,true)])).status,409);
  assert.equal((await flags())[f.uid],false);
  assert.equal((await flags())[other],false);
  assert.equal((await save([grant(f.uid,true,false)])).status,200);
  assert.equal((await flags())[f.uid],true);
  assert.equal((await flags())[other],false);
  const range='?start=2026-12-01&end=2026-12-31';
  for(const token of [f.employee,otherToken]){
    assert.equal((await f.request('GET','/api/timewax'+range,undefined,token)).status,403);
    assert.equal((await f.request('GET','/api/me',undefined,token)).data.settings.timewaxAvailable,false);
  }
  assert.equal((await save([grant(f.uid,false,true),grant(other,true,false)])).status,200);
  assert.equal((await flags())[f.uid],false);
  assert.equal((await flags())[other],true);
  assert.equal((await f.request('GET','/api/timewax'+range,undefined,f.employee)).status,403);
  assert.equal((await f.request('GET','/api/timewax'+range,undefined,otherToken)).status,403);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM entries')).n),0);
});

integration('reader transfer preview uses an isolated key and exact grants; never stores observations as plans',async t=>{
  const f=await fixture(t),url='/api/timewax-reader/preview';
  const origin='chrome-extension://'+'a'.repeat(32),key='twr_'+'b'.repeat(64);
  const sources=['ADM Synthetic A','ADM Synthetic B'];
  const mappings=[{source:sources[0],userId:f.ownerId},{source:sources[1],userId:f.uid}];
  const payload={version:1,complete:false,observedAt:new Date().toISOString(),sources,ambiguous:0,skipped:0,
    rows:[{date:'2026-12-07',code:'E123456',title:'Synthetic site',people:[0,1]}]};
  const send=(p=payload,k=key,h={Origin:origin})=>f.request('POST',url,p,k,h);
  assert.equal((await send()).status,404);
  Object.assign(f.config,{timewaxEnabled:true,timewaxPilotEnabled:true,timewaxPilotWorkers:[f.ownerId,f.uid],
    timewaxReaderPreview:{enabled:true,origin,tokenHash:createHash('sha256').update(key).digest('hex'),mappings}});
  assert.equal((await send(payload,key,{})).status,403);
  assert.equal((await send(payload,key,{Origin:'https://example.test'})).status,403);
  assert.equal((await send(payload,f.admin)).status,401);
  assert.equal((await send(payload,'twr_'+'c'.repeat(64))).status,401);
  assert.equal((await send(payload,key,{Origin:origin,Cookie:'adm_session=synthetic'})).status,401);
  assert.equal((await send()).status,403);
  const granted=await f.request('PUT','/api/admin/timewax-access',{changes:mappings.map(m=>({userId:m.userId,enabled:true,expectedEnabled:false}))},f.admin);
  assert.equal(granted.status,200,JSON.stringify(granted.data));
  const tableCounts=async()=>Object.fromEntries(await Promise.all(['entries','apk_work','projects','timewax_pilot_snapshots','audit'].map(async table=>[table,Number((await f.db.one('SELECT COUNT(*) AS n FROM '+table)).n)])));
  const before=await tableCounts();
  for(const bad of [{...payload,complete:true},{...payload,rows:[]},{...payload,sources:[...sources].reverse()},
    {...payload,observedAt:'2000-01-01T00:00:00.000Z'},{...payload,ambiguous:1},
    {...payload,rows:[payload.rows[0],payload.rows[0]]},
    {...payload,rows:[{...payload.rows[0],people:[0,0]}]},
    {...payload,rows:[{...payload.rows[0],date:'2026-02-31'}]},
    {...payload,rows:[{...payload.rows[0],hours:8}]}]){
    assert.equal((await send(bad)).status,422,JSON.stringify(bad));
  }
  const received=await send();
  assert.equal(received.status,200,JSON.stringify(received.data));
  assert.equal(received.headers.get('access-control-allow-origin'),origin);
  assert.equal(received.data.mode,'preview-only');assert.equal(received.data.stored,false);
  assert.equal(received.data.complete,false);assert.equal(received.data.plans,1);assert.equal(received.data.personDays,2);
  assert.deepEqual(received.data.bySource,[1,1]);
  assert.equal(received.data.sha256,createHash('sha256').update(JSON.stringify(payload.rows)).digest('hex'));
  assert.equal((await send()).data.sha256,received.data.sha256);
  assert.deepEqual(await tableCounts(),before);
  // Even the dedicated key cannot call normal APIs or create a reviewed snapshot.
  assert.equal((await f.request('GET','/api/me',undefined,key)).status,401);
  assert.equal((await f.request('POST','/api/entries',f.entryBody(),key,{Origin:origin})).status,403);
  const options=await f.request('OPTIONS',url,undefined,null,{Origin:origin,'Access-Control-Request-Method':'POST','Access-Control-Request-Headers':'authorization,content-type'});
  assert.equal(options.status,204);assert.equal(options.headers.get('access-control-allow-origin'),origin);
  assert.equal((await f.request('OPTIONS',url,undefined,null,{Origin:'https://example.test','Access-Control-Request-Method':'POST'})).status,403);
  assert.equal((await f.request('PUT','/api/admin/timewax-access',{changes:[{userId:f.uid,enabled:false,expectedEnabled:true}]},f.admin)).status,200);
  assert.equal((await send()).status,403);
});

integration('reviewed browser pilot is scoped, versioned, date-only and never invents an uncovered week',async t=>{
  const f=await fixture(t,{timewaxFetch:async()=>{throw new Error('Pilot must not call any external provider');}});
  Object.assign(f.config,{timewaxEnabled:true,timewaxPilotEnabled:true,timewaxPilotWorkers:[f.uid]});
  const access='/api/admin/timewax-access',path='/api/admin/timewax-pilot/'+f.uid,weekStart='2026-12-07';
  const query='?start=2026-12-07&end=2026-12-13';
  const read=(id=f.uid,token=f.admin)=>f.request('GET','/api/admin/timewax-pilot/'+id+'?weekStart='+weekStart,undefined,token);
  const save=(payload,token=f.admin)=>f.request('PUT',path,payload,token);
  const grant=(enabled,expectedEnabled)=>f.request('PUT',access,{changes:[{userId:f.uid,enabled,expectedEnabled}]},f.admin);
  const rows=[{date:weekStart,code:'E123456',title:'Synthetic site'},{date:'2026-12-08',code:'E123457',title:'Second synthetic site'}];
  const p={weekStart,expectedRevision:0,expectedRemoved:0,reviewed:true,rows};
  assert.equal((await read()).status,403);
  assert.equal((await grant(true,false)).status,200);
  assert.equal((await f.request('GET',access,undefined,f.admin)).data.mode,'browser-pilot');
  assert.equal((await read()).data.revision,0);
  assert.equal((await read(f.ownerId)).status,403);
  assert.equal((await read(f.uid,f.employee)).status,403);
  assert.equal((await save(p,f.employee)).status,403);
  assert.equal((await f.request('GET','/api/timewax'+query,undefined,f.employee)).status,503);
  assert.equal((await save({...p,reviewed:false})).status,422);
  assert.equal((await save({...p,rows:[]})).status,422);
  assert.equal((await save({...p,rows:[{...rows[0],date:'2026-12-14'}]})).status,422);
  assert.equal((await save({...p,rows:[{...rows[0],startTime:'07:00'}]})).status,422);
  const first=await save({...p,rows:[...rows,rows[0]]});
  assert.equal(first.status,200,JSON.stringify(first.data));assert.equal(first.data.revision,1);assert.equal(first.data.rows.length,2);
  assert.equal((await read()).data.revision,1);
  const plan=await f.request('GET','/api/timewax'+query,undefined,f.employee);
  assert.equal(plan.status,200,JSON.stringify(plan.data));assert.equal(plan.data.mode,'browser-pilot');
  assert.deepEqual(plan.data.events[0],{title:'E123456 · Synthetic site',startDate:weekStart,endDate:weekStart,endAtDate:weekStart,startTime:null,endTime:null,allDay:true,dateOnly:true});
  assert.equal((await f.request('GET','/api/timewax?start=2026-12-07&end=2026-12-20',undefined,f.employee)).status,503);
  assert.equal((await save({...p,expectedRevision:1,rows:[rows[0]]})).status,409);
  const next=await save({...p,expectedRevision:1,expectedRemoved:1,rows:[rows[0]]});
  assert.equal(next.status,200,JSON.stringify(next.data));assert.equal(next.data.revision,2);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM timewax_pilot_snapshots')).n),2);
  assert.equal((await save({...p,expectedRevision:1})).status,409);
  assert.equal((await grant(false,true)).status,200);
  assert.equal((await f.request('GET','/api/timewax'+query,undefined,f.employee)).status,403);
  assert.equal((await read()).status,403);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM entries')).n),0);
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS n FROM apk_work')).n),0);
});

integration('Timewax selection survives reopening with no source and denies planning until exact source approval',async t=>{
  const f=await fixture(t),url='/api/admin/timewax-access';
  const request=(enabled,expectedEnabled)=>f.request('PUT',url,{changes:[{userId:f.uid,enabled,expectedEnabled}]},f.admin);
  const read=async()=> (await f.request('GET',url,undefined,f.admin)).data.accounts.find(a=>a.id===f.uid);
  assert.equal((await request(true,false)).status,200);
  assert.equal((await read()).enabled,true);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).data.settings.timewaxAvailable,false);
  Object.assign(f.config,{timewaxEnabled:true,timewaxGoogleClientId:'test',timewaxGoogleClientSecret:'test',
    timewaxGoogleRefreshToken:'test',timewaxMappings:[{userId:f.uid,calendarId:'work@example.test',titlePrefix:'[TEST-RESOURCE] '}]});
  assert.equal((await read()).sourceChanged,true);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).data.settings.timewaxAvailable,false);
  assert.equal((await request(true,true)).status,200);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).data.settings.timewaxAvailable,true);
  assert.equal((await request(false,true)).status,200);
  assert.equal((await read()).enabled,false);
});

integration('APK owner can provision a portal account and rate together and recover an identical retry',async t=>{
  const f=await fixture(t),url='/api/admin/apk-worker-account';
  const payload={name:'Synthetic hire',username:'synthetic-hire',password:'Synthetic-pilot-password-012',phone:'+32470000202',rateCents:2898};
  assert.equal((await f.request('POST',url,payload,f.employee)).status,403);
  const created=await f.request('POST',url,payload,f.admin);
  assert.equal(created.status,200,JSON.stringify(created.data));
  const id=created.data.user.id;
  assert.equal((await f.request('POST',url,payload,f.admin)).data.user.id,id);
  assert.equal((await f.request('POST',url,{...payload,password:'Different-pilot-password-012'},f.admin)).status,409);
  const token=await f.login(payload.username,payload.password);
  assert.equal((await f.request('GET','/api/me',undefined,token)).data.user.phone,payload.phone);
  assert.equal((await f.request('GET','/api/worker-report',undefined,token)).data.rateCents,payload.rateCents);
  assert.equal((await f.request('PUT','/api/admin/apk-worker-deactivate',{name:payload.name,userId:id},f.admin)).status,200);
  assert.equal((await f.request('GET','/api/me',undefined,token)).status,401);
});


integration('explicit recovery reopens the same legacy employee account, rotates password and preserves history',async t=>{
  const f=await fixture(t),url='/api/admin/apk-worker-account';
  const entry=await f.entry();
  const nextPassword='Synthetic-recovery-password-42';
  const payload={name:'Synthetic recovered worker',username:'employee',password:nextPassword,
    phone:'+32470000001',rateCents:2500,recoverUserId:f.uid};
  assert.equal((await f.request('POST',url,payload,f.employee)).status,403);
  assert.equal((await f.request('POST',url,{...payload,recoverUserId:f.ownerId},f.admin)).status,409);
  assert.equal((await f.request('POST',url,{...payload,username:'owner',recoverUserId:f.ownerId,phone:''},f.admin)).status,409);
  assert.equal((await f.request('PUT','/api/admin/users/'+f.uid,{active:false},f.admin)).status,200);
  assert.equal((await f.request('POST',url,{...payload,phone:'+32470000002'},f.admin)).status,409);
  const reopened=await f.request('POST',url,payload,f.admin);
  assert.equal(reopened.status,200,JSON.stringify(reopened.data));
  assert.equal(reopened.data.user.id,f.uid);
  assert.equal(reopened.data.user.active,true);
  assert.equal((await f.request('POST','/api/login',{username:'employee',password:PASSWORD})).status,401);
  const token=await f.login('employee',nextPassword);
  assert.equal((await f.request('GET','/api/me',undefined,token)).data.user.id,f.uid);
  assert.equal((await f.request('GET','/api/me',undefined,f.employee)).status,401);
  assert.equal((await f.db.one('SELECT user_id FROM entries WHERE id=?',[entry.id])).user_id,f.uid);
  assert.equal((await f.db.one('SELECT source_worker FROM apk_worker_links WHERE user_id=?',[f.uid])).source_worker,payload.name);
  assert.equal((await f.request('POST',url,{...payload,name:'Different local worker'},f.admin)).status,409);
  assert.equal((await f.request('PUT','/api/admin/apk-worker-deactivate',{name:payload.name,userId:f.uid},f.admin)).status,200);
  assert.equal((await f.request('POST',url,payload,f.admin)).data.user.id,f.uid);
});

integration('explicit archived project stays linked and retains history on every full catalog sync',async t=>{
  const f=await fixture(t),url='/api/admin/apk-project-catalog';
  const a={sourceKey:'a'.repeat(64),code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic'};
  const before=await f.entry();
  const put=projects=>f.request('PUT',url,{strictProjectIdentity:true,catalogComplete:true,projects,customerWorkflows:[]},f.admin);
  assert.equal((await put([a])).status,200);
  assert.equal((await put([{...a,active:false}])).status,200);
  assert.equal((await put([{...a,active:false}])).status,200);
  assert.equal(Number((await f.db.one('SELECT active FROM projects WHERE id=?',[f.pid])).active),0);
  assert.ok(await f.db.one('SELECT id FROM entries WHERE id=?',[before.id]));
  assert.equal((await f.request('GET','/api/projects',undefined,f.employee)).data.projects.length,0);
  assert.ok((await f.request('GET','/api/worker-report',undefined,f.employee)).data.records.some(r=>r.sourceId==='team:'+before.id));
  assert.equal((await put([{...a,active:'false'}])).status,422);
  assert.equal((await put([{...a,active:true}])).status,200);
  assert.equal((await f.request('GET','/api/projects',undefined,f.employee)).data.projects[0].id,f.pid);
});


integration('inactive linked staff history remains syncable, new dated rates do not rewrite prior rows',async t=>{
  const f=await fixture(t);
  const worker={userId:f.uid,name:'Synthetic worker',rateCents:3000};
  const project={sourceKey:'p'.repeat(64),code:'TEST',name:'Test Project',city:'Groningen',customerName:'Synthetic'};
  const row={sourceId:'synthetic-a',workerName:worker.name,projectKey:project.sourceKey,workDate:'2026-11-23',start:'07:00',end:'15:45',breakMinutes:45,rateCents:2500};
  const payload={workers:[worker],projects:[project],work:[row]};
  const sync=p=>f.request('PUT','/api/admin/apk-sync',p,f.admin);
  assert.equal((await sync(payload)).status,200);
  assert.equal((await f.request('PUT','/api/admin/users/'+f.uid,{active:false},f.admin)).status,200);
  assert.equal((await sync({...payload,work:[{...row,rateCents:2900},{...row,sourceId:'synthetic-b',workDate:'2026-11-24',rateCents:2800}]})).status,200);
  assert.equal(Number((await f.db.one('SELECT rate_cents FROM apk_work WHERE source_id=?',['synthetic-a'])).rate_cents),2500);
  assert.equal(Number((await f.db.one('SELECT rate_cents FROM apk_work WHERE source_id=?',['synthetic-b'])).rate_cents),2800);
  assert.equal((await sync({...payload,workers:[],work:[]})).status,409);
  assert.ok(await f.db.one('SELECT source_id FROM apk_work WHERE source_id=?',['synthetic-a']));
  assert.equal((await f.request('PUT','/api/admin/apk-worker-rates',{workers:[worker]},f.admin)).status,200);
  assert.equal(Number((await f.db.one('SELECT active FROM users WHERE id=?',[f.uid])).active),0);
});


integration('only exact previously linked identity can be deactivated from worker card',async t=>{
  const f=await fixture(t),url='/api/admin/apk-worker-deactivate';
  const w={userId:f.uid,name:'Synthetic worker',rateCents:2000};
  assert.equal((await f.request('PUT',url,{userId:f.uid,name:w.name},f.employee)).status,403);
  assert.equal((await f.request('PUT',url,{userId:f.uid,name:w.name},f.admin)).status,409);
  assert.equal((await f.request('PUT','/api/admin/apk-worker-rates',{workers:[w]},f.admin)).status,200);
  assert.equal((await f.request('PUT',url,{userId:f.uid,name:'Other'},f.admin)).status,409);
  const users=await f.request('GET','/api/admin/users',undefined,f.admin);
  assert.equal(users.data.users.find(u=>u.id===f.uid).apkSourceWorker,w.name);
  assert.equal((await f.request('PUT',url,{userId:f.uid,name:w.name},f.admin)).status,200);
  assert.equal((await f.request('PUT',url,{userId:f.uid,name:w.name},f.admin)).status,200);
  assert.ok(await f.db.one('SELECT user_id FROM apk_worker_links WHERE user_id=?',[f.uid]));
  assert.equal(Number((await f.db.one('SELECT active FROM users WHERE id=?',[f.uid])).active),0);
});


integration('personal work defaults are private and retime relative reminders without changing recorded work',async t=>{
  const f=await fixture(t);
  const worker={userId:f.uid,name:'Worker A',rateCents:2500};
  const project={sourceKey:'syn-project-key-01',code:'TEST',name:'Test Project',city:'Groningen',customerName:'Client'};
  const work={sourceId:'apk:sample-defaults',workerName:worker.name,projectKey:project.sourceKey,workDate:'2026-12-03',start:'07:00',end:'15:45',breakMinutes:45};
  const payload={workers:[worker],projects:[project],work:[work]};
  const before=await f.request('GET','/api/me',undefined,f.employee);
  assert.equal(before.data.settings.workDefaults,null);
  const sync=p=>f.request('PUT','/api/admin/apk-sync',p,f.admin);
  const withDefaults={...payload,workers:[{...worker,workDefaults:{start:390,pause:50,end:960}}]};
  assert.equal((await f.request('PUT','/api/admin/apk-sync',withDefaults,f.employee)).status,403);
  assert.equal((await sync(withDefaults)).status,200);
  const after=await f.request('GET','/api/me',undefined,f.employee);
  assert.deepEqual(after.data.settings.workDefaults,{start:'06:30',end:'16:00',breakMinutes:50});
  assert.deepEqual(after.data.settings.reminderSchedule,before.data.settings.reminderSchedule);
  assert.deepEqual(after.data.settings.reminderPreview,{
    start:[{kind:'question',time:'06:30'},{kind:'retry',time:'08:30'}],
    end:[{kind:'question',time:'16:00'},{kind:'retry',time:'18:00'}],
  });
  assert.equal(after.data.settings.retryMinutes,120);
  const timing={advanceStartMinutes:30,advanceEndMinutes:null,retryMinutes:120,ownerAlertMinutes:30};
  const url='/api/admin/reminder-schedules/'+f.uid;
  assert.equal((await f.request('PUT',url,{revision:0,useDefault:false,timing},f.employee)).status,403);
  const personal=await f.request('PUT',url,{revision:0,useDefault:false,timing},f.admin);
  assert.equal(personal.status,200,JSON.stringify(personal.data));
  const settings=personal.data.workers.find(u=>u.scopeId===f.uid);
  assert.deepEqual(settings.timing,timing);
  assert.deepEqual(settings.preview.start[0],{kind:'advance',time:'06:00'});
  assert.equal(settings.effectivePreview.start[0].kind,'question');
  const own=await f.request('GET','/api/me',undefined,f.admin);
  assert.equal(own.data.settings.workDefaults,null);
  assert.equal((await sync(payload)).status,200);
  assert.deepEqual((await f.request('GET','/api/me',undefined,f.employee)).data.settings.workDefaults,after.data.settings.workDefaults);
  assert.equal((await sync({...payload,workers:[{...worker,workDefaults:{start:390,pause:50,end:400}}]})).status,422);
  assert.equal((await sync({...payload,workers:[{...worker,workDefaults:{start:390,pause:50,end:960,email:'not-synced@example.test'}}]})).status,422);
  const actual=await f.db.one('SELECT \x60start\x60,\x60end\x60,break_minutes FROM apk_work WHERE source_id=?',[work.sourceId]);
  assert.deepEqual([actual.start,actual.end,Number(actual.break_minutes)],[work.start,work.end,work.breakMinutes]);
  assert.deepEqual((await f.request('GET','/api/me',undefined,f.employee)).data.settings.workDefaults,after.data.settings.workDefaults);
});

integration('shared optional phone permits independent Turkish user names and manager linking',async t=>{
  const f=await fixture(t),url='/api/admin/apk-worker-account';
  const common={password:'abcdefgh',phone:'+32470000001',rateCents:1900};
  const first=await f.request('POST',url,{...common,name:'Synthetic first',username:'Örnek İşçi'},f.admin);
  const second=await f.request('POST',url,{...common,name:'Synthetic second',username:'Ornek Isci',role:'admin'},f.admin);
  assert.equal(first.status,200,JSON.stringify(first.data));
  assert.equal(second.status,200,JSON.stringify(second.data));
  assert.notEqual(first.data.user.id,second.data.user.id);
  const firstToken=await f.login('örnek işçi',common.password);
  const secondToken=await f.login('Ornek Isci',common.password);
  assert.equal((await f.request('GET','/api/admin/users',undefined,firstToken)).status,403);
  assert.equal((await f.request('GET','/api/admin/users',undefined,secondToken)).status,200);
  assert.equal((await f.request('POST',url,{...common,name:'Synthetic duplicate',username:'Örnek İşçi'},f.admin)).status,409);
  const existingLink=await f.request('PUT','/api/admin/apk-worker-rates',{workers:[
    {name:'Synthetic original manager',userId:f.ownerId,rateCents:0}
  ]},f.admin);
  assert.equal(existingLink.status,200,JSON.stringify(existingLink.data));
  assert.equal((await f.request('GET','/api/me',undefined,f.admin)).data.user.id,f.ownerId);
  const noPhone=await f.request('POST',url,{name:'Synthetic third',username:'no phone',password:'abcdefgh',rateCents:0},f.admin);
  assert.equal(noPhone.status,200,JSON.stringify(noPhone.data));
  assert.equal(noPhone.data.user.phone,'');
});

integration('schema 32 upgrades the username comparison without changing legacy IDs or login',async t=>{
  const f=await fixture(t);
  await f.db.execute('ALTER TABLE users MODIFY username VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL');
  await f.db.execute('ALTER TABLE apk_work DROP COLUMN earned_cents');
  await f.db.execute('DELETE FROM schema_versions WHERE version=33');
  await f.db.execute('INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(32,?)',[new Date().toISOString()]);
  await f.db.init();
  const token=await f.login('EMPLOYEE',PASSWORD);
  const account=(await f.request('GET','/api/me',undefined,token)).data.user;
  assert.equal(account.id,f.uid);
  assert.equal(account.phone,'+32470000001');
  assert.equal(Number((await f.db.one('SELECT MAX(version) AS version FROM schema_versions')).version),33);
  assert.ok(await f.db.one("SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='apk_work' AND COLUMN_NAME='earned_cents'"));
});
