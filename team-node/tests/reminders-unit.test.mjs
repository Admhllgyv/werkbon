import test from 'node:test';
import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import { currentStage, localParts, localTime, instantDate, reminderJson } from '../src/reminders.mjs';
import { DEFAULT_REMINDER_SCHEDULE, normalizeReminderSchedule, inSendingWindow } from '../src/reminder-schedule.mjs';
import { buildTemplate, sendWhatsApp, verifySignature, extractStatuses } from '../src/whatsapp.mjs';

const config = {
  whatsappReady: true, whatsappGraphVersion: 'v27.0', whatsappPhoneId: '123456789',
  whatsappTemplate: 'adm_team_reminder', whatsappLanguage: 'tr', publicUrl: 'https://ekip.example.test',
  whatsappToken: 'test-token-never-live',
};
const worker = { id: 'test-worker', name: 'Test Çalışan', phone: '+32470000001', whatsapp_opt_in: 1, active: 1 };

test('Amsterdam reminder times follow winter, summer and both DST transition days', () => {
  for (const [day, expected] of [['2026-12-07', '06:00'], ['2026-07-06', '05:00'], ['2026-03-29', '05:00'], ['2026-10-25', '06:00']]) {
    assert.equal(localTime(day, 7).toISOString(), `${day}T${expected}:00.000Z`);
    assert.deepEqual(localParts(localTime(day, 7)), { day, hour: 7, minute: 0, second: 0 });
  }
});

test('UTC host midnight is classified into the correct Amsterdam work day', () => {
  assert.equal(localParts(new Date('2026-07-05T22:30:00Z')).day, '2026-07-06');
  assert.equal(localParts(new Date('2026-12-06T22:30:00Z')).day, '2026-12-06');
});

test('all six local-clock boundaries select only the current question or alert', () => {
  const day = '2026-12-07';
  const cases = [
    ['start',6,29,null], ['start',6,30,1,6,30], ['start',6,59,1,6,30],
    ['start',7,0,2,7,0], ['start',9,4,2,7,0], ['start',9,5,3,9,5],
    ['start',18,30,3,9,5],
    ['end',15,14,null], ['end',15,15,1,15,15], ['end',15,44,1,15,15],
    ['end',15,45,2,15,45], ['end',16,14,2,15,45], ['end',16,15,3,16,15],
  ];
  for (const [phase,hour,minute,stage,dueHour,dueMinute] of cases) {
    const result = currentStage(day, phase, localTime(day, hour, minute));
    assert.deepEqual(result, stage === null ? null : {stage,dueAt:localTime(day,dueHour,dueMinute).toISOString()});
  }
});

test('schedule validates six clocks and keeps overrides independent of defaults', () => {
  const custom = {start:['06:45','07:15','09:30'],end:['15:00','16:00','17:00']};
  const day = '2026-12-07';
  assert.equal(currentStage(day,'start',localTime(day,6,44),null,custom),null);
  assert.equal(currentStage(day,'start',localTime(day,9,29),null,custom).stage,2);
  assert.equal(currentStage(day,'start',localTime(day,9,30),null,custom).stage,3);
  const copy = normalizeReminderSchedule();
  copy.start[0] = '06:45';
  assert.equal(DEFAULT_REMINDER_SCHEDULE.start[0], '06:30');
  for (const bad of [null,{}, {start:['6:30','07:00','09:05'],end:custom.end},
    {start:['06:30','06:30','09:05'],end:custom.end},
    {start:['05:59','07:00','09:05'],end:custom.end},
    {start:custom.start,end:['09:00','16:00','17:00']},
    {start:custom.start,end:['15:00','16:00','21:00']}]) assert.throws(()=>normalizeReminderSchedule(bad));
  assert.equal(inSendingWindow({hour:5,minute:59}),false);
  assert.equal(inSendingWindow({hour:6,minute:0}),true);
  assert.equal(inSendingWindow({hour:21,minute:0}),false);
});

test('snooze has a new thirty-minute stage baseline', () => {
  const day = '2026-12-07';
  const base = localTime(day, 9);
  assert.equal(currentStage(day, 'start', localTime(day, 8, 59), base), null);
  assert.equal(currentStage(day, 'start', localTime(day, 9), base).stage, 1);
  assert.equal(currentStage(day, 'start', localTime(day, 9, 30), base).stage, 2);
  assert.equal(currentStage(day, 'start', localTime(day, 10), base).stage, 3);
});

test('timezone-free timestamps and invalid dates cannot silently use the host timezone', () => {
  for (const input of ['2026-12-07T07:00:00', 'nonsense', 123, new Date('bad')]) assert.throws(() => instantDate(input));
  assert.throws(() => localTime('2026-02-31', 7));
  assert.throws(() => localTime('2026-12-07', 24));
  assert.throws(() => currentStage('2026-12-07', 'other', new Date()));
});

test('template gives a portal link, employee name and phase prompt only', () => {
  const payload = buildTemplate(config, worker, 'start');
  assert.equal(payload.messaging_product, 'whatsapp');
  assert.equal(payload.to, '32470000001');
  assert.equal(payload.type, 'template');
  assert.equal(payload.template.language.code, 'tr');
  assert.equal(payload.template.components[0].parameters[0].text, worker.name);
  assert.match(payload.template.components[0].parameters[1].text, /kaçta başladınız/);
  assert.equal(payload.template.components[0].parameters[2].text, config.publicUrl);
  assert.match(buildTemplate(config, worker, 'end').template.components[0].parameters[1].text, /Bitiş ve mola/);
});

test('template refuses unconfigured provider, invalid target and absent personal consent', () => {
  assert.throws(() => buildTemplate({ ...config, whatsappReady: false }, worker, 'start'));
  assert.throws(() => buildTemplate(config, { ...worker, whatsapp_opt_in: 0 }, 'start'));
  assert.throws(() => buildTemplate(config, { ...worker, active: 0 }, 'start'));
  assert.throws(() => buildTemplate(config, { ...worker, phone: '+32/evil' }, 'start'));
  assert.throws(() => buildTemplate({ ...config, whatsappPhoneId: '../other' }, worker, 'start'));
  assert.throws(() => buildTemplate({ ...config, whatsappGraphVersion: '../other' }, worker, 'start'));
  assert.throws(() => buildTemplate({ ...config, publicUrl: 'http://example.test' }, worker, 'start'));
});

test('provider call uses fixed Meta host, finite abort, no redirects and injected fake transport', async () => {
  const calls = [];
  const id = await sendWhatsApp(config, worker, 'end', { fetchImpl: async (url, options) => {
    calls.push({ url, options });
    return { ok: true, json: async () => ({ messages: [{ id: 'fake-message' }] }) };
  } });
  assert.equal(id, 'fake-message');
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, 'https://graph.facebook.com/v27.0/123456789/messages');
  assert.equal(calls[0].options.redirect, 'error');
  assert.equal(calls[0].options.signal instanceof AbortSignal, true);
  assert.equal(calls[0].options.headers.authorization, 'Bearer test-token-never-live');
  for (const response of [{ ok: false }, { ok: true, json: async () => ({ messages: [] }) }]) {
    await assert.rejects(sendWhatsApp(config, worker, 'start', { fetchImpl: async () => response }));
  }
});

test('webhook signature must cover the exact unmodified bytes', () => {
  const body = Buffer.from('{"entry":[]}');
  const signature = 'sha256=' + createHmac('sha256', 'test-secret').update(body).digest('hex');
  assert.equal(verifySignature(body, signature, 'test-secret'), true);
  assert.equal(verifySignature(Buffer.from('{ "entry":[] }'), signature, 'test-secret'), false);
  assert.equal(verifySignature(body, signature, ''), false);
  assert.equal(verifySignature(body, 'sha256=1', 'test-secret'), false);
  assert.equal(verifySignature(undefined, signature, 'test-secret'), false);
});

test('malformed provider shapes and inbound employee messages cannot turn into hours', () => {
  for (const body of [null, {}, { entry: 'bad' }, { entry: [null, { changes: 'bad' }, { changes: [null, { value: { statuses: 'bad' } }] }] }]) assert.deepEqual(extractStatuses(body), []);
  assert.deepEqual(extractStatuses({ entry: [{ changes: [{ value: { messages: [{ text: { body: '07:00 başladım' } }] } }] }] }), []);
  const payload = { entry: [{ changes: [{ value: { statuses: [{ id: 'message', status: 'read', timestamp: '12345' }, { id: 'ignored', status: 'invented' }, { id: '', status: 'sent' }] } }] }] };
  assert.deepEqual(extractStatuses(payload), [{ id: 'message', state: 'read', timestamp: '12345' }]);
});

test('delivery failures are not mislabeled as missing hours in the owner panel', () => {
  for (const status of ['failed', 'uncertain']) {
    const row = reminderJson({ id: 'r', user_id: 'u', name: 'Test', phone: '', status, phase: 'start', resolved: 0 });
    assert.match(row.message, /WhatsApp/);
    assert.doesNotMatch(row.message, /saati eksik/);
  }
});


test('reminders follow the employee language and never use unconfigured translation',()=>{
  const romanian={...worker,preferred_language:'ro'};
  assert.throws(()=>buildTemplate(config,romanian,'start'),/onaylı WhatsApp şablonu/);
  const local={...config,whatsappLocaleTemplates:{ro:{name:'adm_team_ro',language:'ro'},nl:{name:'adm_team_nl',language:'nl'}}};
  const start=buildTemplate(local,romanian,'start');
  assert.equal(start.template.name,'adm_team_ro');
  assert.equal(start.template.language.code,'ro');
  assert.match(start.template.components[0].parameters[1].text,/La ce oră/);
  assert.match(buildTemplate(local,{...worker,preferred_language:'nl'},'end').template.components[0].parameters[1].text,/Bent u klaar/);
  assert.equal(buildTemplate(local,worker,'start').template.language.code,'tr');
  assert.throws(()=>buildTemplate({...local,whatsappLocaleTemplates:{ro:{name:'adm_team_ro',language:'tr'}}},romanian,'start'));
});
