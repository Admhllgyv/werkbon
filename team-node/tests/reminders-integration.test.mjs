import test from 'node:test';
import assert from 'node:assert/strict';
import { newId, nowIso } from '../src/auth.mjs';
import { testDatabase, hasTestDb } from './helpers.mjs';
import { tick, plan, deliver, cancelObsolete, listReminders, localTime } from '../src/reminders.mjs';
import { applyStatuses } from '../src/whatsapp.mjs';
import { saveReminderSchedule, effectiveReminderSchedule } from '../src/reminder-settings.mjs';
import { DEFAULT_REMINDER_SCHEDULE } from '../src/reminder-schedule.mjs';
import {publishWorkerDefaults} from '../src/worker-defaults.mjs';
import {saveWhatsAppWindow} from '../src/whatsapp-window.mjs';

const options = { skip: !hasTestDb };
const DAY = '2026-12-07';
const when = (hour, minute = 0, day = DAY) => localTime(day, hour, minute);

async function fixture(t, legacy=true) {
  const { db, config } = await testDatabase(t);
  const uid = await db.createAdmin('owner', 'Test Yönetici', 'Long-Test-Password-Only!');
  if(legacy)await db.execute('INSERT INTO reminder_schedules(scope_id,previous_json,schedule_json,effective_from,revision,updated_at) VALUES(?,?,?,?,?,?)',
    ['default',null,JSON.stringify(DEFAULT_REMINDER_SCHEDULE),'2026-01-01',1,nowIso()]);
  const pid = newId();
  await db.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?', ['+32470000001', uid]);
  await db.execute('INSERT INTO projects(id,code,name,city) VALUES(?,?,?,?)', [pid, 'TEST', 'Test Proje', 'Test Şehir']);
  const sent = [];
  const sender = async (user, phase) => { sent.push({ user: user.id, phase }); return `test-message-${sent.length}`; };
  const work = async (end = null, day = DAY) => {
    const id = newId();
    await db.execute('INSERT INTO entries(id,client_id,user_id,work_date,project_id,`start`,`end`,break_minutes,note,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)', [id, id, uid, day, pid, '06:45', end, 0, '', 'draft', nowIso(), nowIso()]);
    return id;
  };
  const rows = () => db.query('SELECT * FROM reminders ORDER BY work_date,due_at,id');
  return { db, config, uid, pid, sent, sender, work, rows };
}

test('scheduled questions and escalation remain idempotent on repeated cron runs', options, async t => {
  const f = await fixture(t);
  for (const [hour, minute] of [[6, 30], [6, 30], [7, 0], [9, 5]]) await tick(f.db, { instant: when(hour, minute), sender: f.sender });
  assert.equal(f.sent.length, 2);
  const rows = await f.rows();
  assert.equal(rows.length, 3);
  assert.deepEqual(rows.map(row => row.status), ['accepted', 'accepted', 'alert']);
});

test('company delivery window preserves today and skips stages outside the new interval', options, async t => {
  const f = await fixture(t, false);
  await f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    await saveWhatsAppWindow(c,f.db,{id:f.uid},{start:'05:30',end:'15:45',revision:0},DAY,when(8).toISOString());
  });
  const next = '2026-12-08';
  await f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    const saved=await saveReminderSchedule(c,'default',{revision:0,useDefault:false,timing:{
      advanceStartMinutes:90,advanceEndMinutes:null,retryMinutes:120,ownerAlertMinutes:null,
    }},DAY,when(8).toISOString());
    assert.equal(saved.effective_from,next);
  });
  await tick(f.db,{instant:when(15,45),sender:f.sender});
  assert.ok(f.sent.some(event=>event.phase==='end'),'Original interval remains today');
  f.sent.length=0;
  for(const [hour,minute] of [[5,29],[5,30],[7,0],[15,45],[17,45]])
    await tick(f.db,{instant:when(hour,minute,next),sender:f.sender});
  assert.deepEqual(f.sent.map(msg=>msg.phase),['start','start']);
  const messages=(await f.rows()).filter(row=>row.work_date===next);
  assert.deepEqual(messages.map(row=>[row.phase,Number(row.stage),row.status]),
    [['start',1,'accepted'],['start',2,'accepted']]);
});

test('muted shift messages do not dispatch or revive expired advance and initial messages', options, async t => {
  const f=await fixture(t,false);
  const next='2026-12-08';
  await f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    await saveReminderSchedule(c,f.uid,{revision:0,useDefault:false,timing:{
      advanceStartMinutes:30,advanceEndMinutes:null,retryMinutes:120,ownerAlertMinutes:null,
      mutedMessages:['start_question','start_retry','end_retry'],
    }},DAY,when(8).toISOString());
  });
  await tick(f.db,{instant:when(7,5,next),sender:f.sender});
  assert.equal(f.sent.length,0);
  await tick(f.db,{instant:when(17,45,next),sender:f.sender});
  assert.equal(f.sent.length,0);
  assert.deepEqual(await f.rows(),[]);
});

test('concurrent cron jobs atomically claim each reminder once', options, async t => {
  const f = await fixture(t);
  await Promise.all(Array.from({ length: 5 }, () => tick(f.db, { instant: when(6, 30), sender: f.sender })));
  assert.equal(f.sent.length, 1);
  assert.equal((await f.rows()).length, 1);
  assert.equal((await f.rows())[0].status, 'accepted');
});

test('complete manually entered shifts suppress morning and evening questions', options, async t => {
  const f = await fixture(t);
  await f.work('16:30');
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  await tick(f.db, { instant: when(15, 15), sender: f.sender });
  assert.deepEqual(f.sent, []);
  assert.deepEqual(await f.rows(), []);
});

test('a saved answer between planning and delivery cancels the queued question', options, async t => {
  const f = await fixture(t);
  await plan(f.db, when(6, 30));
  await f.work();
  await deliver(f.db, { instant: when(6, 30), sender: f.sender });
  assert.equal(f.sent.length, 0);
  assert.equal((await f.rows())[0].status, 'cancelled');
});

test('cancelObsolete cancels a visible missing-hours alert after an answer', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(9, 5), sender: f.sender });
  await f.work();
  await f.db.transaction(async c => {
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    await cancelObsolete(c, f.uid, DAY, when(9, 6));
  });
  assert.equal((await f.rows())[0].status, 'cancelled');
  assert.equal((await listReminders(f.db)).alerts.length, 0);
});

test('a day off and inactive user suppress both phases', options, async t => {
  const f = await fixture(t);
  await f.db.execute('INSERT INTO absences(user_id,work_date,created_at) VALUES(?,?,?)', [f.uid, DAY, nowIso()]);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  await tick(f.db, { instant: when(18), sender: f.sender });
  assert.equal((await f.rows()).length, 0);
  await f.db.execute('DELETE FROM absences WHERE user_id=?', [f.uid]);
  await f.db.execute('UPDATE users SET active=0 WHERE id=?', [f.uid]);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  assert.equal(f.sent.length, 0);
});

test('restart skips stale stages and never backfills a burst of questions', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(7, 45), sender: f.sender });
  assert.equal(f.sent.length, 1);
  assert.equal((await f.rows())[0].stage, 2);
  await tick(f.db, { instant: when(18, 10), sender: f.sender });
  assert.equal(f.sent.length, 1);
  assert.equal((await listReminders(f.db)).alerts.length, 2);
});

test('snooze resets the questions and owner escalation to the requested baseline', options, async t => {
  const f = await fixture(t);
  await f.db.execute('INSERT INTO snoozes(user_id,work_date,phase,until_at) VALUES(?,?,?,?)', [f.uid, DAY, 'start', when(9).toISOString()]);
  await tick(f.db, { instant: when(8, 50), sender: f.sender });
  assert.equal(f.sent.length, 0);
  for (const [hour, minute] of [[9, 0], [9, 30], [10, 0]]) await tick(f.db, { instant: when(hour, minute), sender: f.sender });
  assert.equal(f.sent.length, 2);
  assert.deepEqual((await f.rows()).map(row => row.stage), [1, 2, 3]);
});

test('early evening snooze cannot trigger an end question before 15:15', options, async t => {
  const f = await fixture(t);
  await f.work();
  await f.db.execute('INSERT INTO snoozes(user_id,work_date,phase,until_at) VALUES(?,?,?,?)', [f.uid, DAY, 'end', when(9, 30).toISOString()]);
  await tick(f.db, { instant: when(9, 30), sender: f.sender });
  assert.equal(f.sent.length, 0);
  await tick(f.db, { instant: when(15, 15), sender: f.sender });
  assert.equal(f.sent.length, 1);
  assert.equal(f.sent[0].phase, 'end');
});

test('a new snooze cycle after the first question produces a new idempotent question', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  await f.db.execute('INSERT INTO snoozes(user_id,work_date,phase,until_at) VALUES(?,?,?,?)', [f.uid, DAY, 'start', when(8).toISOString()]);
  await tick(f.db, { instant: when(8), sender: f.sender });
  await tick(f.db, { instant: when(8), sender: f.sender });
  assert.equal(f.sent.length, 2);
  assert.equal(new Set((await f.rows()).map(row => row.cycle)).size, 2);
});

test('quiet hours and unscheduled weekends do not send, scheduled Sundays do', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(6, 30, '2026-12-06'), sender: f.sender });
  await tick(f.db, { instant: when(22), sender: f.sender });
  assert.equal(f.sent.length, 0);
  await f.db.execute('UPDATE users SET work_days=? WHERE id=?', ['[6]', f.uid]);
  await tick(f.db, { instant: when(6, 30, '2026-12-06'), sender: f.sender });
  assert.equal(f.sent.length, 1);
});

test('summer clock schedules 06:30 locally at 04:30 UTC', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: new Date('2026-07-06T04:29:00Z'), sender: f.sender });
  assert.equal(f.sent.length, 0);
  await tick(f.db, { instant: new Date('2026-07-06T04:30:00Z'), sender: f.sender });
  assert.equal(f.sent.length, 1);
  assert.equal((await f.rows())[0].due_at, '2026-07-06T04:30:00.000Z');
});

test('unconfigured WhatsApp is reported waiting_setup without a claimed delivery', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(6, 30) });
  assert.equal((await f.rows())[0].status, 'waiting_setup');
  assert.equal((await f.rows())[0].message_id, null);
});

test('employee opt-out prevents calls and uncertain send is never retried automatically', options, async t => {
  const f = await fixture(t);
  await f.db.execute('UPDATE users SET whatsapp_opt_in=0 WHERE id=?', [f.uid]);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  assert.equal(f.sent.length, 0);
  assert.equal((await f.rows())[0].status, 'no_consent');
  await f.db.execute('UPDATE users SET whatsapp_opt_in=1 WHERE id=?', [f.uid]);
  let attempts = 0;
  const fail = async () => { attempts++; throw new Error('test-only timeout'); };
  await tick(f.db, { instant: when(6, 31), sender: fail });
  await tick(f.db, { instant: when(6, 32), sender: fail });
  assert.equal(attempts, 1);
  assert.equal((await f.rows())[0].status, 'uncertain');
  const alerts = (await listReminders(f.db)).alerts;
  assert.equal(alerts.length, 1);
  assert.match(alerts[0].message, /WhatsApp/);
});

test('abandoned in-flight claims require review, including outside sending hours', options, async t => {
  const f = await fixture(t);
  await plan(f.db, when(6, 30));
  await f.db.execute("UPDATE reminders SET status='dispatching',updated_at=?", [when(6, 30).toISOString()]);
  await tick(f.db, { instant: when(22), sender: f.sender });
  assert.equal((await f.rows())[0].status, 'uncertain');
  assert.equal(f.sent.length, 0);
});

test('yesterday unsent questions are cancelled instead of sent at startup', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(6, 30) });
  await tick(f.db, { instant: when(6, 30, '2026-12-08'), sender: f.sender });
  assert.equal(f.sent.length, 1);
  const rows = await f.rows();
  assert.equal(rows.find(row => row.work_date === DAY).status, 'cancelled');
});

test('bounded cron batch leaves remaining pending work for the next run', options, async t => {
  const f = await fixture(t);
  const old = await f.db.one('SELECT * FROM users WHERE id=?', [f.uid]);
  for (const [name,phone] of [['test2','+32470000002'],['test3','+32470000003']])
    await f.db.execute('INSERT INTO users(id,username,name,password_hash,role,phone,whatsapp_opt_in,work_days,created_at) VALUES(?,?,?,?,?,?,?,?,?)',
      [newId(),name,name,old.password_hash,'employee',phone,1,'[0,1,2,3,4]',nowIso()]);
  await tick(f.db, { instant: when(6, 30), sender: f.sender, maxDeliveries: 1 });
  assert.equal(f.sent.length, 1);
  assert.equal((await f.rows()).filter(row => row.status === 'pending').length, 2);
  await tick(f.db, { instant: when(6, 30), sender: f.sender, maxDeliveries: 1 });
  assert.equal(f.sent.length, 2);
});

test('soft runtime budget finishes an in-flight call and leaves the next question pending', options, async t => {
  const f = await fixture(t);
  const old = await f.db.one('SELECT * FROM users WHERE id=?', [f.uid]);
  await f.db.execute('INSERT INTO users(id,username,name,password_hash,role,phone,whatsapp_opt_in,work_days,created_at) VALUES(?,?,?,?,?,?,?,?,?)', [newId(), 'test2', 'Test İki', old.password_hash, 'employee', '+32470000002', 1, '[0,1,2,3,4]', nowIso()]);
  let calls = 0;
  const sender = async () => {
    calls++;
    await new Promise(resolve => setTimeout(resolve, 300));
    return `budget-test-${calls}`;
  };
  const result = await tick(f.db, { instant: when(6, 30), sender, maxDurationMs: 200 });
  assert.equal(result.budgetExceeded, true);
  assert.equal(calls, 1);
  assert.equal((await f.rows()).filter(row => row.status === 'accepted').length, 1);
  assert.equal((await f.rows()).filter(row => row.status === 'pending').length, 1);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  assert.equal(f.sent.length, 1);
});

test('webhook delivery events are idempotent and cannot regress read to sent or failed', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  const message = (await f.rows())[0].message_id;
  const statuses = [
    { id: message, state: 'read', timestamp: '123' },
    { id: message, state: 'read', timestamp: '123' },
    { id: message, state: 'sent', timestamp: '124' },
    { id: message, state: 'failed', timestamp: '125' },
  ];
  await applyStatuses(f.db, statuses);
  assert.equal((await f.rows())[0].status, 'read');
  assert.equal(Number((await f.db.one('SELECT COUNT(*) AS count FROM webhook_events')).count), 3);
});

test('a webhook arriving before the provider response survives message-id binding', options, async t => {
  const f = await fixture(t);
  let calls = 0;
  const sender = async () => {
    calls++;
    await applyStatuses(f.db, [{ id: 'early-message', state: 'delivered', timestamp: '123' }]);
    return 'early-message';
  };
  await tick(f.db, { instant: when(6, 30), sender });
  assert.equal(calls, 1);
  assert.equal((await f.rows())[0].status, 'delivered');
  await tick(f.db, { instant: when(6, 31), sender });
  assert.equal(calls, 1);
});

test('late sent event cannot erase a delivery failure but delivered evidence can resolve it', options, async t => {
  const f = await fixture(t);
  await tick(f.db, { instant: when(6, 30), sender: f.sender });
  const id = (await f.rows())[0].message_id;
  await applyStatuses(f.db, [{ id, state: 'failed', timestamp: '123' }]);
  await applyStatuses(f.db, [{ id, state: 'sent', timestamp: '122' }]);
  assert.equal((await f.rows())[0].status, 'failed');
  await applyStatuses(f.db, [{ id, state: 'delivered', timestamp: '124' }]);
  assert.equal((await f.rows())[0].status, 'delivered');
});


test('unapproved employee-language reminder waits for setup without a provider call',options,async t=>{
  const f=await fixture(t);
  Object.assign(f.config,{outboundEnabled:true,whatsappToken:'fake',whatsappPhoneId:'123456789',whatsappGraphVersion:'v27.0',
    whatsappTemplate:'adm_test',whatsappLanguage:'tr',publicUrl:'https://example.test'});
  await f.db.execute("UPDATE users SET preferred_language='ro' WHERE id=?",[f.uid]);
  const result=await tick(f.db,{instant:when(6, 30)});
  assert.equal(result.accepted,0);assert.equal(result.uncertain,0);
  assert.equal((await f.rows())[0].status,'waiting_setup');
  assert.equal((await f.rows())[0].message_id,null);
});


test('morning escalation waits until 09:05 and never sends an extra message', options, async t => {
  const f = await fixture(t);
  for (const [h,m] of [[6,29],[6,30],[7,0],[8,0],[9,4]]) await tick(f.db,{instant:when(h,m),sender:f.sender});
  assert.equal(f.sent.length,2);
  assert.equal((await listReminders(f.db)).alerts.length,0);
  await tick(f.db,{instant:when(9,5),sender:f.sender});
  await tick(f.db,{instant:when(9,6),sender:f.sender});
  assert.equal(f.sent.length,2);
  assert.equal((await listReminders(f.db)).alerts.length,1);
});

test('afternoon questions use 15:15 and 15:45, then owner alert at 16:15', options, async t => {
  const f = await fixture(t);
  await f.work();
  for (const [h,m] of [[15,14],[15,15],[15,44],[15,45],[16,14]]) await tick(f.db,{instant:when(h,m),sender:f.sender});
  assert.deepEqual(f.sent.map(x=>x.phase),['end','end']);
  assert.equal((await listReminders(f.db)).alerts.length,0);
  await tick(f.db,{instant:when(16,15),sender:f.sender});
  assert.equal(f.sent.length,2);
  assert.equal((await listReminders(f.db)).alerts.length,1);
});


test('saved schedule applies the next day and preserves the current day across multiple edits', options, async t=>{
  const f=await fixture(t), stamp=when(6,0).toISOString();
  const change={revision:0,useDefault:false,start:['06:45','07:15','09:15'],end:['15:30','16:00','16:30']};
  const save=(scope,payload)=>f.db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    return saveReminderSchedule(c,scope,payload,DAY,stamp);
  });
  await save('default',{...change,revision:1});
  await save(f.uid,{...change,start:['07:15','07:45','09:45']});
  await save(f.uid,{...change,revision:1,start:['07:30','08:00','09:45']});
  assert.equal((await effectiveReminderSchedule(f.db,f.uid,DAY)).start[0],'06:30');
  assert.equal((await effectiveReminderSchedule(f.db,f.uid,'2026-12-08')).start[0],'07:30');
  await tick(f.db,{instant:when(6,30),sender:f.sender});
  assert.equal(f.sent.length,1);
  await tick(f.db,{instant:when(7,29,'2026-12-08'),sender:f.sender});
  assert.equal(f.sent.length,1);
  await tick(f.db,{instant:when(7,30,'2026-12-08'),sender:f.sender});
  assert.equal(f.sent.length,2);
  await tick(f.db,{instant:when(7,30,'2026-12-08'),sender:f.sender});
  assert.equal(f.sent.length,2);
  await save(f.uid,{revision:2,useDefault:true});
  assert.equal((await effectiveReminderSchedule(f.db,f.uid,'2026-12-08')).start[0],'06:45');
});

test('default employee timing follows the synchronized shift and asks again after two hours',options,async t=>{
  const f=await fixture(t,false);
  await f.db.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?)',
    [f.uid,'Example worker',1000,nowIso()]);
  await publishWorkerDefaults(f.db,f.uid,{start:480,end:1020,pause:45},nowIso());
  const events=[];
  const sender=async (_user,phase,kind)=>{events.push([phase,kind]);return 'relative-'+events.length;};
  for(const [h,m] of [[7,30],[7,59],[8,0],[9,59],[10,0],[10,0],[16,30],[17,0],[19,0]])await tick(f.db,{instant:when(h,m),sender});
  assert.deepEqual(events,[['start','question'],['start','retry'],['end','question'],['end','retry']]);
  assert.equal((await listReminders(f.db)).alerts.length,0);
});

test('a queued question follows an amended shift without repeating an already sent question',options,async t=>{
  const f=await fixture(t,false);
  await f.db.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?)',
    [f.uid,'Example worker',1000,nowIso()]);
  await plan(f.db,when(7));
  await publishWorkerDefaults(f.db,f.uid,{start:480,end:1020,pause:45},nowIso());
  await deliver(f.db,{instant:when(7),sender:f.sender});
  assert.equal(f.sent.length,0);
  await tick(f.db,{instant:when(8),sender:f.sender});
  assert.equal(f.sent.length,1);
  await publishWorkerDefaults(f.db,f.uid,{start:510,end:1020,pause:45},nowIso());
  await tick(f.db,{instant:when(8,30),sender:f.sender});
  assert.equal(f.sent.length,1);
});

test('optional advance and owner alert honor answers, holidays and deduplication',options,async t=>{
  const f=await fixture(t,false);
  await saveReminderSchedule(f.db,f.uid,{revision:0,useDefault:false,timing:{
    advanceStartMinutes:30,advanceEndMinutes:30,retryMinutes:120,ownerAlertMinutes:30,
  }},'2026-12-06',nowIso());
  const events=[];
  const sender=async (_user,phase,kind)=>{events.push([phase,kind]);return 'opt-'+events.length;};
  await tick(f.db,{instant:when(6,30),sender});
  await f.work();
  for(const [h,m] of [[7,0],[9,0],[15,15],[15,45],[17,45],[18,14],[18,15],[18,15]])await tick(f.db,{instant:when(h,m),sender});
  assert.deepEqual(events,[['start','advance'],['end','advance'],['end','question'],['end','retry']]);
  assert.equal((await listReminders(f.db)).alerts.length,1);
  await tick(f.db,{instant:when(7,0,'2026-12-25'),sender});
  assert.equal(events.length,4);
});

test('the relative retry does not repeat an ambiguous primary delivery',options,async t=>{
  const f=await fixture(t,false);
  let attempts=0;
  const sender=async()=>{attempts++;throw new Error('test timeout');};
  await tick(f.db,{instant:when(7),sender});
  await tick(f.db,{instant:when(9),sender});
  assert.equal(attempts,1);
  assert.equal((await f.rows())[0].status,'uncertain');
});

test('already synchronized APK hours suppress both reminders',options,async t=>{
  const f=await fixture(t);
  await f.db.execute('INSERT INTO apk_work(source_id,user_id,project_id,work_date,`start`,`end`,break_minutes,rate_cents,updated_at) VALUES(?,?,?,?,?,?,?,?,?)',
    ['apk:synthetic',f.uid,f.pid,DAY,'07:00','15:45',45,1000,nowIso()]);
  await tick(f.db,{instant:when(6,30),sender:f.sender});
  await tick(f.db,{instant:when(15,15),sender:f.sender});
  assert.equal(f.sent.length,0);
  assert.deepEqual(await f.rows(),[]);
});

test('shared phone accounts do not receive private reminders',options,async t=>{
  const f=await fixture(t);
  const other=newId();
  await f.db.execute("INSERT INTO users(id,username,name,password_hash,role,phone,created_at) VALUES(?,?,?,?,'employee',?,?)",
    [other,'shared-test','Another test worker','fixture-no-login','+32470000001',nowIso()]);
  await tick(f.db,{instant:when(6,30),sender:f.sender});
  assert.deepEqual(f.sent,[]);
  assert.equal((await f.rows()).find(row=>row.user_id===f.uid).status,'no_consent');
  await f.db.execute('UPDATE users SET phone=? WHERE id=?',['',other]);
  await tick(f.db,{instant:when(6,30),sender:f.sender});
  assert.deepEqual(f.sent,[{user:f.uid,phase:'start'}]);
});
