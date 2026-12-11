import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createHash, createCipheriv, createDecipheriv, randomBytes, scryptSync } from 'node:crypto';
import { gzipSync, gunzipSync } from 'node:zlib';
import { backupDatabase, verifyBackup, restoreBackup, pruneBackups } from '../src/backup.mjs';
import { passwordValid, newId, nowIso } from '../src/auth.mjs';
import { SCHEMA_VERSION, TABLES } from '../src/schema.mjs';
import {encodeSnapshot,signatureHash} from '../src/period-signatures.mjs';
import { tick } from '../src/reminders.mjs';
import { main as manage } from '../manage.mjs';
import { hasTestDb, testDatabase } from './helpers.mjs';

const SECRET = 'Synthetic-backup-passphrase-2026!';
const PASSWORD = 'Test-only-password-123!';
const PHOTO = Buffer.from('synthetic-original-photo-bytes-1001');
const NORMALIZED = Buffer.from('synthetic-normalized-photo-bytes-1001');
const HASH = value => createHash('sha256').update(value).digest('hex');
const integration = (name, fn) => test(name, { skip: !hasTestDb }, fn);

async function seed(t) {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'adm-backup-test-'));
  t.after(() => fs.rm(dir, { recursive: true, force: true }));
  const { db, config } = await testDatabase(t, { backupDir: path.join(dir, 'private'), backupPassphrase: SECRET, backupKeep: 2 });
  const uid = await db.createAdmin('owner', 'Synthetic Owner', PASSWORD), pid = newId(), eid = newId(), rid = newId(), stamp = nowIso();
  await db.transaction(async c => {
    await c.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?', ['+32470000001', uid]);
    await c.execute('INSERT INTO projects(id,code,name,city) VALUES(?,?,?,?)', [pid, 'TEST', 'Synthetic Project', 'Test City']);
    await c.execute('INSERT INTO assignments(user_id,project_id) VALUES(?,?)', [uid, pid]);
    await c.execute('INSERT INTO entries(id,client_id,user_id,work_date,project_id,`start`,`end`,break_minutes,note,status,created_at,updated_at,approved_by,approved_at,imported_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)', [eid, 'synthetic-client-001', uid, '2026-12-06', pid, '07:00', '17:00', 30, 'Synthetic work note', 'imported', stamp, stamp, uid, stamp, stamp]);
    await c.execute('INSERT INTO receipts(id,user_id,project_id,amount_cents,receipt_date,category,ocr_text,needs_review,confirmed,status,filename,mime_type,created_at,updated_at,approved_by,imported_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)', [rid, uid, pid, 1617, '2026-12-03', 'Diğer', 'Synthetic saved OCR evidence', 0, 1, 'imported', rid + '.jpg', 'image/jpeg', stamp, stamp, uid, stamp]);
    for (const [kind, data] of [['original', PHOTO], ['normalized', NORMALIZED]]) await c.execute('INSERT INTO receipt_files(receipt_id,kind,mime_type,data,sha256) VALUES(?,?,?,?,?)', [rid, kind, 'image/jpeg', data, HASH(data)]);
    await c.execute('INSERT INTO entry_receipts(entry_id,receipt_id) VALUES(?,?)', [eid, rid]);
    await c.execute('INSERT INTO absences(user_id,work_date,created_at) VALUES(?,?,?)', [uid, '2026-12-05', stamp]);
    await c.execute('INSERT INTO snoozes(user_id,work_date,phase,until_at) VALUES(?,?,?,?)', [uid, '2026-12-06', 'start', '2026-12-06T08:00:00.000Z']);
    for (const [stage, status] of [[1, 'dispatching'], [2, 'accepted']]) await c.execute('INSERT INTO reminders(id,user_id,work_date,phase,stage,due_at,status,message_id,detail,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)', [newId(), uid, '2026-12-07', 'start', stage, '2026-12-07T06:00:00.000Z', status, status === 'accepted' ? 'synthetic-message-1' : null, 'Synthetic reminder', stamp, stamp]);
    await c.execute('INSERT INTO sessions(hash,user_id,expires_at) VALUES(?,?,?)', [HASH('synthetic-session'), uid, '2030-01-01T00:00:00.000Z']);
    await c.execute('INSERT INTO login_attempts(ip,created_at) VALUES(?,?)', ['127.0.0.1', stamp]);
    await c.execute('INSERT INTO webhook_events(event_id,message_id,state,provider_timestamp,received_at) VALUES(?,?,?,?,?)', ['synthetic-event', 'synthetic-message-1', 'sent', '123', stamp]);
    await db.audit(c, uid, 'synthetic_seed', eid, { safe: true });
  });
  return { db, config, dir, uid, pid, eid, rid };
}

function readSyntheticRecords(bytes) {
  const magic = Buffer.from('ADMTEAM-BACKUP-1\n'), newline = bytes.indexOf(10, magic.length);
  const header = JSON.parse(bytes.subarray(magic.length, newline).toString());
  const key = scryptSync(SECRET, Buffer.from(header.salt, 'base64'), 32, { N: 32768, r: 8, p: 1, maxmem: 128 * 1024 * 1024 });
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(header.iv, 'base64'));
  decipher.setAAD(bytes.subarray(0, newline + 1)); decipher.setAuthTag(bytes.subarray(-16));
  const compressed = Buffer.concat([decipher.update(bytes.subarray(newline + 1, -16)), decipher.final()]);
  return gunzipSync(compressed).toString('utf8').trimEnd().split('\n').map(s => JSON.parse(s));
}
function encryptSyntheticRecords(records) {
  const content = records.filter(r => r.type !== 'manifest');
  const version=content[0]?.schemaVersion;
  const archiveTables=TABLES.filter(t=>(version>=31||t!=='timewax_observations')&&(version>=30||t!=='timewax_pilot_snapshots')&&(version>=28||t!=='receipt_corrections')&&(version>=27||t!=='whatsapp_manager_summaries')&&(version>=22||t!=='whatsapp_weekly_missing')&&(version>=18||t!=='whatsapp_event_settings')&&(version>=16||t!=='whatsapp_delivery_window')&&(version>=15||t!=='whatsapp_template_drafts')&&(version>=14||t!=='staff_correction_requests')&&(version>=13||t!=='apk_worker_defaults')&&(version>=12||t!=='timewax_access')&&(version>=11||!['bestelling_mail_policies','bestelling_mail_alerts'].includes(t))&&(version>=10||t!=='signature_reminders')&&(version>=9||t!=='work_corrections')&&(version>=8||t!=='period_signatures')&&(version>=7||!['customer_workflows','workflow_notifications'].includes(t))&&(version>=6||t!=='whatsapp_work_requests')&&(version>=4||t!=='reminder_schedules'));
  const counts = Object.fromEntries(archiveTables.map(t => [t, 0]));
  const digest = createHash('sha256');
  for (const r of content) { digest.update(JSON.stringify(r) + '\n'); if (r.type === 'row' && Object.hasOwn(counts, r.table)) counts[r.table]++; }
  content.push({ type: 'manifest', counts, rowsSha256: digest.digest('hex') });
  const salt = randomBytes(16), iv = randomBytes(12);
  const header = Buffer.from('ADMTEAM-BACKUP-1\n' + JSON.stringify({ format: 'adm-team-encrypted-1', cipher: 'aes-256-gcm', kdf: 'scrypt-32768-8-1', salt: salt.toString('base64'), iv: iv.toString('base64') }) + '\n');
  const key = scryptSync(SECRET, salt, 32, { N: 32768, r: 8, p: 1, maxmem: 128 * 1024 * 1024 });
  const cipher = createCipheriv('aes-256-gcm', key, iv); cipher.setAAD(header);
  const compressed = gzipSync(content.map(r => JSON.stringify(r) + '\n').join(''));
  return Buffer.concat([header, cipher.update(compressed), cipher.final(), cipher.getAuthTag()]);
}

integration('encrypted archive verifies and restores IDs, money, manual evidence and exact photo bytes', async t => {
  const f = await seed(t), report = await backupDatabase(f.db);
  assert.equal(report.images, 2); assert.equal(report.counts.receipts, 1); assert.equal(report.counts.entries, 1);
  assert.equal((await fs.stat(report.path)).mode & 0o777, 0o600);
  const archive = await fs.readFile(report.path);
  assert.equal(archive.includes(Buffer.from('Synthetic saved OCR evidence')), false);
  assert.equal(archive.includes(PHOTO), false);
  const verified = await verifyBackup(report.path, SECRET); assert.equal(verified.rowsSha256, report.rowsSha256);
  const target = await testDatabase(t, { backupPassphrase: SECRET });
  const restored = await restoreBackup(target.db, report.path);
  assert.equal(restored.restored, true); assert.equal(restored.rowsSha256, report.rowsSha256);
  const entry = await target.db.one('SELECT * FROM entries WHERE id=?', [f.eid]);
  assert.equal(entry.client_id, 'synthetic-client-001'); assert.equal(entry.status, 'imported'); assert.ok(entry.imported_at);
  const receipt = await target.db.one('SELECT * FROM receipts WHERE id=?', [f.rid]);
  assert.equal(receipt.amount_cents, 1617); assert.equal(receipt.receipt_date, '2026-12-03'); assert.equal(receipt.ocr_text, 'Synthetic saved OCR evidence'); assert.equal(receipt.confirmed, 1);
  const images = await target.db.query('SELECT * FROM receipt_files WHERE receipt_id=? ORDER BY kind', [f.rid]);
  assert.deepEqual(images.find(i => i.kind === 'original').data, PHOTO); assert.deepEqual(images.find(i => i.kind === 'normalized').data, NORMALIZED);
  const restoredUser = await target.db.one('SELECT * FROM users WHERE id=?', [f.uid]);
  assert.equal(await passwordValid(PASSWORD, restoredUser.password_hash), true);
  for (const table of ['sessions','login_attempts','webhook_events']) assert.equal(Number((await target.db.one(`SELECT COUNT(*) AS count FROM ${table}`)).count), 0);
});

integration('wrong password, ciphertext/header modification and truncation fail verification before restore writes', async t => {
  const f = await seed(t), report = await backupDatabase(f.db), bytes = await fs.readFile(report.path);
  await assert.rejects(verifyBackup(report.path, 'Definitely-wrong-passphrase-123!'));
  const target = await testDatabase(t, { backupPassphrase: SECRET });
  const variants = [Buffer.from(bytes), bytes.subarray(0, bytes.length - 1), bytes.subarray(0, 40)];
  variants[0][variants[0].length - 35] ^= 0x40;
  for (let i = 0; i < variants.length; i++) {
    const file = path.join(f.dir, `bad-${i}.admbak`); await fs.writeFile(file, variants[i]);
    await assert.rejects(verifyBackup(file, SECRET)); await assert.rejects(restoreBackup(target.db, file));
    assert.equal(Number((await target.db.one('SELECT COUNT(*) AS count FROM users')).count), 0);
  }
});

integration('nonempty restore target and existing output file are never overwritten', async t => {
  const f = await seed(t), report = await backupDatabase(f.db);
  const before = await fs.readFile(report.path);
  await assert.rejects(backupDatabase(f.db, { outputPath: report.path }), /zaten var/);
  assert.deepEqual(await fs.readFile(report.path), before);
  await assert.rejects(restoreBackup(f.db, report.path), /boş bir veritabanına/);
  assert.equal((await f.db.one('SELECT amount_cents FROM receipts WHERE id=?', [f.rid])).amount_cents, 1617);
  const files = await fs.readdir(f.config.backupDir);
  assert.equal(files.some(file => file.endsWith('.tmp')), false);
});

integration('all restored active reminder states become uncertain and cannot resend the same stage', async t => {
  const f = await seed(t);
  for (const status of ['pending','waiting_setup','no_consent','dispatching']) {
    await f.db.execute('UPDATE reminders SET status=? WHERE stage=1', [status]);
    const report = await backupDatabase(f.db);
    const target = await testDatabase(t, { backupPassphrase: SECRET });
    const restored = await restoreBackup(target.db, report.path);
    assert.equal(restored.remindersMarkedUncertain, 1);
    const reminder = await target.db.one('SELECT * FROM reminders WHERE stage=1');
    assert.equal(reminder.status, 'uncertain'); assert.match(reminder.detail, /Otomatik tekrar gönderilmez/);
    const accepted = await target.db.one('SELECT * FROM reminders WHERE stage=2');
    assert.equal(accepted.status, 'accepted'); assert.equal(accepted.message_id, 'synthetic-message-1');
    let sends = 0;
    await tick(target.db, { instant: new Date('2026-12-07T06:01:00.000Z'), sender: async () => { sends++; return 'should-not-send'; } });
    assert.equal(sends, 0, status);
  }
});

integration('restore refuses active outbound configuration even when provider credentials are absent', async t => {
  const f = await seed(t), report = await backupDatabase(f.db);
  const target = await testDatabase(t, { backupPassphrase: SECRET, outboundEnabled: true });
  await assert.rejects(restoreBackup(target.db, report.path), /ADM_OUTBOUND_ENABLED=0/);
  assert.equal(Number((await target.db.one('SELECT COUNT(*) AS count FROM users')).count), 0);
});

integration('verified but relationally invalid archive rolls back all restored rows', async t => {
  const f = await seed(t), report = await backupDatabase(f.db);
  const records = readSyntheticRecords(await fs.readFile(report.path));
  records.find(r => r.type === 'row' && r.table === 'entries').values[4] = 'missing-project';
  const file = path.join(f.dir, 'invalid-fk.admbak'); await fs.writeFile(file, encryptSyntheticRecords(records));
  await verifyBackup(file, SECRET); // Structurally authentic; InnoDB enforces references during restoration.
  const target = await testDatabase(t, { backupPassphrase: SECRET });
  await assert.rejects(restoreBackup(target.db, file));
  for (const table of TABLES) assert.equal(Number((await target.db.one(`SELECT COUNT(*) AS count FROM \`${table}\``)).count), 0, table);
});

integration('table whitelist, duplicate keys, missing originals and incorrect image hashes are rejected', async t => {
  const f = await seed(t), report = await backupDatabase(f.db), original = readSyntheticRecords(await fs.readFile(report.path));
  const variants = [];
  let records = structuredClone(original); records.find(r => r.type === 'row').table = 'users; DROP TABLE users'; variants.push(records);
  records = structuredClone(original); records.splice(2, 0, structuredClone(records[1])); variants.push(records);
  records = structuredClone(original).filter(r => !(r.type === 'row' && r.table === 'receipt_files' && r.values[1] === 'original')); variants.push(records);
  records = structuredClone(original); records.find(r => r.type === 'row' && r.table === 'receipt_files').values[4] = '0'.repeat(64); variants.push(records);
  const target = await testDatabase(t, { backupPassphrase: SECRET });
  for (let i = 0; i < variants.length; i++) {
    const file = path.join(f.dir, `unsafe-${i}.admbak`); await fs.writeFile(file, encryptSyntheticRecords(variants[i]));
    await assert.rejects(verifyBackup(file, SECRET)); await assert.rejects(restoreBackup(target.db, file));
  }
  assert.equal(Number((await target.db.one('SELECT COUNT(*) AS count FROM users')).count), 0);
});

integration('source image corruption prevents publishing a supposedly healthy archive', async t => {
  const f = await seed(t);
  await f.db.execute("UPDATE receipt_files SET data=? WHERE kind='original'", [Buffer.from('corrupt')]);
  await assert.rejects(backupDatabase(f.db), /özeti uyuşmuyor/);
  assert.deepEqual(await fs.readdir(f.config.backupDir), []);
});

integration('retention keeps latest verified backups and never removes unrelated or damaged files', async t => {
  const f = await seed(t), first = await backupDatabase(f.db), second = await backupDatabase(f.db);
  const unrelated = path.join(f.config.backupDir, 'important-document.txt'); await fs.writeFile(unrelated, 'keep');
  const damaged = path.join(f.config.backupDir, 'adm-team-20000101T010000000Z-000000000000.admbak'); await fs.writeFile(damaged, 'corrupt');
  const third = await backupDatabase(f.db);
  assert.equal(third.removed, 1); await assert.rejects(fs.stat(first.path), { code: 'ENOENT' });
  assert.ok(await fs.stat(second.path)); assert.ok(await fs.stat(third.path));
  assert.equal(await fs.readFile(unrelated, 'utf8'), 'keep'); assert.equal(await fs.readFile(damaged, 'utf8'), 'corrupt');
  assert.equal(await pruneBackups(f.db), 0);
});

integration('backup passphrase placeholders and public/deployment directories are rejected', async t => {
  const f = await seed(t);
  await assert.rejects(backupDatabase(f.db, { passphrase: 'short' }), /şifresi/);
  await assert.rejects(backupDatabase(f.db, { passphrase: 'REPLACE_WITH_A_RANDOM_PRIVATE_BACKUP_SECRET' }), /örnek şifre/);
  for (const dir of ['public_html','htdocs','wwwroot','hbuilds']) await assert.rejects(backupDatabase(f.db, { outputPath: path.join(f.dir, dir, 'backup.admbak') }), /dışında/);
  await assert.rejects(backupDatabase(f.db, { outputPath: path.join(f.config.staticDir, 'backup.admbak') }), /dışında/);
  await assert.rejects(backupDatabase(f.db, { outputPath: path.join(f.config.root, 'backups', 'backup.admbak') }), /dışında/);
});

integration('InnoDB snapshot captures one consistent state while employees keep writing', async t => {
  const f = await seed(t), getConnection = f.db.pool.getConnection.bind(f.db.pool);
  let wrapped = false, changed = false;
  f.db.pool.getConnection = async () => {
    const conn = await getConnection();
    if (wrapped) return conn; wrapped = true;
    const execute = conn.execute.bind(conn), release = conn.release.bind(conn);
    conn.execute = async (sql, args) => {
      const result = await execute(sql, args);
      if (!changed && sql.includes('FROM `users`') && sql.includes('LIMIT 1')) {
        changed = true;
        await f.db.execute('UPDATE projects SET name=? WHERE id=?', ['Updated after snapshot', f.pid]);
      }
      return result;
    };
    conn.release = () => { conn.execute = execute; conn.release = release; release(); };
    return conn;
  };
  const report = await backupDatabase(f.db); assert.equal(changed, true);
  assert.equal((await f.db.one('SELECT name FROM projects WHERE id=?', [f.pid])).name, 'Updated after snapshot');
  const target = await testDatabase(t, { backupPassphrase: SECRET }); await restoreBackup(target.db, report.path);
  assert.equal((await target.db.one('SELECT name FROM projects WHERE id=?', [f.pid])).name, 'Synthetic Project');
});

integration('verify CLI works without a database connection and exposes only safe metadata', async t => {
  const f = await seed(t), report = await backupDatabase(f.db);
  const checked = await manage(['verify', report.path], { ADM_BACKUP_PASSPHRASE: SECRET });
  assert.equal(checked.action, 'verify'); assert.equal(checked.images, 2);
  const serialized = JSON.stringify(checked);
  assert.equal(serialized.includes(SECRET), false); assert.equal(serialized.includes(PASSWORD), false); assert.equal(serialized.includes('Synthetic Owner'), false);
});

integration('new unrecognized database columns cannot silently disappear from a backup', async t => {
  const f = await seed(t);
  await f.db.execute("ALTER TABLE projects ADD COLUMN future_field VARCHAR(100) NOT NULL DEFAULT ''");
  await f.db.execute('UPDATE projects SET future_field=? WHERE id=?', ['Must not be lost', f.pid]);
  await assert.rejects(backupDatabase(f.db), /Veritabanı alanları/);
  assert.deepEqual(await fs.readdir(f.config.backupDir), []);
});


integration('restore clears pending WhatsApp confirmations and never resends restored replies', async t => {
  const f=await seed(t), stamp=nowIso();
  await f.db.execute('INSERT INTO whatsapp_sessions(user_id,pending_kind,pending_json,expires_at) VALUES(?,?,?,?)',
    [f.uid,'leave','{"code":"123456"}','2030-01-01T00:00:00.000Z']);
  await f.db.execute('INSERT INTO whatsapp_incoming(message_id,user_id,state,reply_text,created_at) VALUES(?,?,?,?,?)',
    ['synthetic-inbound',f.uid,'pending','{"text":"old reply"}',stamp]);
  const report=await backupDatabase(f.db);
  const blocked=await testDatabase(t,{backupPassphrase:SECRET,whatsappAssistantEnabled:true});
  await assert.rejects(restoreBackup(blocked.db,report.path),/ADM_WHATSAPP_ASSISTANT_ENABLED=0/);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal(Number((await target.db.one('SELECT COUNT(*) AS n FROM whatsapp_sessions')).n),0);
  const row=await target.db.one('SELECT * FROM whatsapp_incoming WHERE message_id=?',['synthetic-inbound']);
  assert.equal(row.state,'uncertain');assert.equal(row.reply_text,'');
});


integration('schedule settings survive encrypted backup and old v3 archives still restore',async t=>{
  const f=await seed(t), start=['06:45','07:15','09:15'], end=['15:30','16:00','16:30'];
  const json=JSON.stringify({start,end});
  const timing=JSON.stringify({timing:{advanceStartMinutes:30,advanceEndMinutes:null,retryMinutes:120,ownerAlertMinutes:null,mutedMessages:['end_retry']}});
  await f.db.execute('INSERT INTO reminder_schedules(scope_id,previous_json,schedule_json,effective_from,revision,updated_at) VALUES(?,?,?,?,?,?)',
    [f.uid,null,json,'2026-12-08',1,nowIso()]);
  await f.db.execute('INSERT INTO reminder_schedules(scope_id,previous_json,schedule_json,effective_from,revision,updated_at) VALUES(?,?,?,?,?,?)',
    ['default',json,timing,'2026-12-09',2,nowIso()]);
  const report=await backupDatabase(f.db);
  assert.equal(report.counts.reminder_schedules,2);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal((await target.db.one('SELECT schedule_json FROM reminder_schedules WHERE scope_id=?',[f.uid])).schedule_json,json);
  const standard=await target.db.one('SELECT previous_json,schedule_json FROM reminder_schedules WHERE scope_id=?',['default']);
  assert.equal(standard.previous_json,json);
  assert.equal(standard.schedule_json,timing);
  const records=readSyntheticRecords(await fs.readFile(report.path)).filter(r=>r.table!=='reminder_schedules');
  records[0].schemaVersion=3;
  const legacy=path.join(f.dir,'legacy-v3.admbak');
  await fs.writeFile(legacy,encryptSyntheticRecords(records));
  const oldTarget=await testDatabase(t,{backupPassphrase:SECRET});
  const restored=await restoreBackup(oldTarget.db,legacy);
  assert.equal(restored.schemaVersion,3);
  assert.equal(Number((await oldTarget.db.one('SELECT COUNT(*) AS n FROM reminder_schedules')).n),0);
  assert.ok(await oldTarget.db.one('SELECT id FROM users WHERE id=?',[f.uid]));
});


integration('unmapped work requests survive backup without restoring chat authorization',async t=>{
  const f=await seed(t),id=newId(),stamp=nowIso();
  await f.db.execute("INSERT INTO whatsapp_work_requests(id,user_id,work_date,city,company,`start`,`end`,break_minutes,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,'submitted',?,?)",
    [id,f.uid,'2026-12-07','Synthetic City','Synthetic Company','07:00','15:45',45,stamp,stamp]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.whatsapp_work_requests,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  const row=await target.db.one('SELECT * FROM whatsapp_work_requests WHERE id=?',[id]);
  assert.equal(row.status,'submitted');assert.equal(row.company,'Synthetic Company');assert.equal(row.entry_id,null);
  assert.equal((await target.db.one('SELECT COUNT(*) AS n FROM entries')).n,1);
});

integration('v7 encrypted backup retains customer policy and prevents resending pending status messages; v6 still restores',async t=>{
  const f=await seed(t),stamp=nowIso(),id=HASH('synthetic-status'),key=HASH('Synthetic customer');
  await f.db.execute('INSERT INTO customer_workflows(customer_key,customer_name,signature_required,signature_reminder,whatsapp_updates,updated_at) VALUES(?,?,?,?,?,?)',[key,'Synthetic customer',1,1,1,stamp]);
  await f.db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,?,?,?,'pending',?,?)",[id,f.uid,f.eid,1,'approved',HASH('+32470000001'),stamp,stamp]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.customer_workflows,1);assert.equal(report.counts.workflow_notifications,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal((await target.db.one('SELECT signature_required FROM customer_workflows WHERE customer_key=?',[key])).signature_required,1);
  assert.equal((await target.db.one('SELECT status FROM workflow_notifications WHERE id=?',[id])).status,'uncertain');
  const records=readSyntheticRecords(await fs.readFile(report.path)).filter(r=>!['customer_workflows','workflow_notifications'].includes(r.table));
  records[0].schemaVersion=6;
  const legacy=path.join(f.dir,'legacy-v6.admbak');await fs.writeFile(legacy,encryptSyntheticRecords(records));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,legacy)).schemaVersion,6);
  assert.equal(Number((await old.db.one('SELECT COUNT(*) AS n FROM workflow_notifications')).n),0);
});


integration('v8 period signatures retain immutable snapshots and PNG bytes; v7 backups still restore',async t=>{
  const f=await seed(t),id=newId(),stamp=nowIso();
  const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl6N10AAAAASUVORK5CYII=','base64');
  const json=encodeSnapshot({workerId:f.uid,workerName:'Synthetic Owner',projectId:f.pid,projectCode:'TEST',projectName:'Synthetic Project',projectCity:'Test City',startDate:'2026-12-05',endDate:'2026-12-06',workRows:[{workDate:'2026-12-06',start:'07:00',end:'17:00',breakMinutes:30}]});
  await f.db.execute('INSERT INTO period_signatures(id,user_id,project_id,start_date,end_date,signer_name,signature_png,image_sha256,snapshot_json,snapshot_sha256,revision,signed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',
    [id,f.uid,f.pid,'2026-12-05','2026-12-06','Synthetic signer',png,HASH(png),json,signatureHash(json),1,stamp]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.period_signatures,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  const row=await target.db.one('SELECT * FROM period_signatures WHERE id=?',[id]);
  assert.equal(row.snapshot_json,json);assert.deepEqual(row.signature_png,png);
  const records=readSyntheticRecords(await fs.readFile(report.path));
  const corrupted=structuredClone(records);const signed=corrupted.find(r=>r.table==='period_signatures');
  signed.values[8]=signed.values[8].replace('Synthetic Owner','Wrong Owner');
  const badPath=path.join(f.dir,'bad-period.admbak');await fs.writeFile(badPath,encryptSyntheticRecords(corrupted));
  await assert.rejects(verifyBackup(badPath,SECRET),/bütünlüğü/);
  const legacyRecords=records.filter(r=>r.table!=='period_signatures');legacyRecords[0].schemaVersion=7;
  const legacy=path.join(f.dir,'legacy-v7.admbak');await fs.writeFile(legacy,encryptSyntheticRecords(legacyRecords));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,legacy)).schemaVersion,7);
  assert.equal(Number((await old.db.one('SELECT COUNT(*) AS n FROM period_signatures')).n),0);
});


integration('v9 correction journal survives encrypted backup and v8 archives stay restorable',async t=>{
  const f=await seed(t),id=newId(),stamp=nowIso();
  const original={id:f.eid,workerId:f.uid,projectId:f.pid,workDate:'2026-12-06',start:'07:00',end:'17:00',breakMinutes:30,note:'Synthetic work note',revision:1};
  const change={action:'reject',revision:1,reason:'Synthetic return'};
  await f.db.execute('INSERT INTO work_corrections(id,entry_id,entry_revision,action,original_json,change_json,state,actor_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',
    [id,f.eid,1,'reject',JSON.stringify(original),JSON.stringify(change),'prepared',f.uid,stamp,stamp]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.work_corrections,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  const row=await target.db.one('SELECT * FROM work_corrections WHERE id=?',[id]);
  assert.equal(row.state,'prepared');assert.deepEqual(JSON.parse(row.original_json),original);
  const records=readSyntheticRecords(await fs.readFile(report.path));
  const corrupted=structuredClone(records);const badRow=corrupted.find(r=>r.table==='work_corrections');
  badRow.values[4]=badRow.values[4].replace(f.eid,'wrong-id');
  const badPath=path.join(f.dir,'bad-correction.admbak');await fs.writeFile(badPath,encryptSyntheticRecords(corrupted));
  await assert.rejects(verifyBackup(badPath,SECRET),/düzeltmesi/);
  const oldRecords=records.filter(r=>r.table!=='work_corrections');oldRecords[0].schemaVersion=8;
  const legacy=path.join(f.dir,'v8.admbak');await fs.writeFile(legacy,encryptSyntheticRecords(oldRecords));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,legacy)).schemaVersion,8);
  assert.equal(Number((await old.db.one('SELECT COUNT(*) AS n FROM work_corrections')).n),0);
});


integration('v10 signature reminder keys survive encrypted restore without retry; v9 archives supported',async t=>{
  const f=await seed(t),day='2026-12-11',week='2026-12-07',stamp=nowIso();
  const id=HASH(JSON.stringify(['signature-reminder-v1',f.uid,f.pid,day]));
  await f.db.execute('INSERT INTO signature_reminders(id,user_id,project_id,work_date,week_start,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)',
    [id,f.uid,f.pid,day,week,HASH('+32470000001'),'pending',stamp,stamp]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.signature_reminders,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal((await target.db.one('SELECT status FROM signature_reminders WHERE id=?',[id])).status,'uncertain');
  const records=readSyntheticRecords(await fs.readFile(report.path));
  const legacyRecords=records.filter(r=>r.table!=='signature_reminders');legacyRecords[0].schemaVersion=9;
  const old=path.join(f.dir,'v9.admbak');await fs.writeFile(old,encryptSyntheticRecords(legacyRecords));
  const legacy=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(legacy.db,old)).schemaVersion,9);
});


integration('v11 bestelling policy and alert journal restore without replay; v10 archives remain readable',async t=>{
  const f=await seed(t),stamp='2026-12-07T10:00:00.000Z',customer='Synthetic BE';
  const key=HASH(customer),id=HASH('synthetic-alert');
  await f.db.execute('INSERT INTO bestelling_mail_policies(user_id,customer_key,customer_name,updated_at) VALUES(?,?,?,?)',[f.uid,key,customer,stamp]);
  await f.db.execute('INSERT INTO bestelling_mail_alerts(id,user_id,customer_key,content_sha256,sender_hash,recipient_hash,received_at,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',[id,f.uid,key,HASH('synthetic-pdf'),HASH('orders@example.test'),HASH('+32470000001'),stamp,'pending',stamp,stamp]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.bestelling_mail_alerts,1);assert.equal(report.counts.bestelling_mail_policies,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal((await target.db.one('SELECT status FROM bestelling_mail_alerts WHERE id=?',[id])).status,'uncertain');
  assert.equal((await target.db.one('SELECT customer_name FROM bestelling_mail_policies WHERE user_id=?',[f.uid])).customer_name,customer);
  const records=readSyntheticRecords(await fs.readFile(report.path));
  const corrupted=structuredClone(records);const badRow=corrupted.find(r=>r.table==='bestelling_mail_alerts');badRow.values[3]='invalid-digest';
  const invalid=path.join(f.dir,'bad-alert.admbak');await fs.writeFile(invalid,encryptSyntheticRecords(corrupted));
  await assert.rejects(verifyBackup(invalid,SECRET),/Bestelling bildirim kaydı/);
  const oldRecords=records.filter(r=>!['bestelling_mail_policies','bestelling_mail_alerts'].includes(r.table));oldRecords[0].schemaVersion=10;
  const oldPath=path.join(f.dir,'v10.admbak');await fs.writeFile(oldPath,encryptSyntheticRecords(oldRecords));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,oldPath)).schemaVersion,10);
  assert.equal(Number((await old.db.one('SELECT COUNT(*) AS n FROM bestelling_mail_alerts')).n),0);
});


integration('v12 Timewax grants survive encrypted restore; v11 backups have no implicit grants',async t=>{
  const f=await seed(t);
  await f.db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?)',[f.uid,HASH('synthetic source'),nowIso()]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.timewax_access,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.equal((await target.db.one('SELECT source_hash FROM timewax_access WHERE user_id=?',[f.uid])).source_hash,HASH('synthetic source'));
  const rows=readSyntheticRecords(await fs.readFile(report.path)).filter(r=>r.table!=='timewax_access');rows[0].schemaVersion=11;
  const old=path.join(f.dir,'v11.admbak');await fs.writeFile(old,encryptSyntheticRecords(rows));
  const legacy=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(legacy.db,old)).schemaVersion,11);
  assert.equal(Number((await legacy.db.one('SELECT COUNT(*) AS n FROM timewax_access')).n),0);
});


integration('v13 personal work defaults are restored; v12 backup has no implicit preference',async t=>{
  const f=await seed(t);
  await f.db.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE rate_cents=VALUES(rate_cents)',[f.uid,'Synthetic worker',2000,nowIso()]);
  await f.db.execute('INSERT INTO apk_worker_defaults(user_id,start_min,pause_min,end_min,updated_at) VALUES(?,?,?,?,?)',[f.uid,390,50,960,nowIso()]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.apk_worker_defaults,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  const row=await target.db.one('SELECT start_min,pause_min,end_min FROM apk_worker_defaults WHERE user_id=?',[f.uid]);
  assert.deepEqual([Number(row.start_min),Number(row.pause_min),Number(row.end_min)],[390,50,960]);
  const records=readSyntheticRecords(await fs.readFile(report.path));
  const corrupted=structuredClone(records);corrupted.find(r=>r.table==='apk_worker_defaults').values[3]=400;
  const invalid=path.join(f.dir,'bad-defaults.admbak');await fs.writeFile(invalid,encryptSyntheticRecords(corrupted));
  await assert.rejects(verifyBackup(invalid,SECRET),/varsayılan saatleri geçersiz/);
  const oldRecords=records.filter(r=>r.table!=='apk_worker_defaults');oldRecords[0].schemaVersion=12;
  const oldPath=path.join(f.dir,'v12.admbak');await fs.writeFile(oldPath,encryptSyntheticRecords(oldRecords));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,oldPath)).schemaVersion,12);
  assert.equal(Number((await old.db.one('SELECT COUNT(*) AS n FROM apk_worker_defaults')).n),0);
});

integration('v14 correction requests preserve their review and v13 still restores',async t=>{
  const f=await seed(t),id=newId(),stamp=nowIso();
  await f.db.execute(`INSERT INTO staff_correction_requests(id,user_id,target_type,target_id,target_revision,work_date,
    action,reason,state,decision_note,decided_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)`,
    [id,f.uid,'receipt',f.rid,1,'2026-12-03','edit','Check image','reviewed','Checked',f.uid,stamp,stamp]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.equal((await target.db.one('SELECT decision_note FROM staff_correction_requests WHERE id=?',[id])).decision_note,'Checked');
  const v13=readSyntheticRecords(await fs.readFile(report.path)).filter(row=>row.table!=='staff_correction_requests');
  v13[0].schemaVersion=13;
  const legacy=path.join(f.dir,'v13.admbak');await fs.writeFile(legacy,encryptSyntheticRecords(v13));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,legacy)).schemaVersion,13);
  assert.equal((await old.db.one('SELECT COUNT(*) AS n FROM staff_correction_requests')).n,0);
});

integration('template drafts survive encrypted restore and schema 14 keeps an empty library', async t => {
  const f = await seed(t);
  await f.db.execute('INSERT INTO whatsapp_template_drafts(kind,locale,message,state,revision,updated_at) VALUES(?,?,?,?,?,?)',
    ['end_question', 'nl', 'Hallo @isim', 'pending_review', 3, nowIso()]);
  const report = await backupDatabase(f.db);
  const target = await testDatabase(t, {backupPassphrase: SECRET});
  assert.equal((await restoreBackup(target.db, report.path)).schemaVersion, SCHEMA_VERSION);
  const restored = await target.db.one('SELECT * FROM whatsapp_template_drafts');
  assert.deepEqual([restored.locale, restored.message, restored.state, restored.revision], ['nl', 'Hallo @isim', 'pending_review', 3]);
  const rows = readSyntheticRecords(await fs.readFile(report.path));
  const invalid = structuredClone(rows);
  invalid.find(row => row.table === 'whatsapp_template_drafts').values[2] = 'Hallo @unknown';
  const badPath = path.join(f.dir, 'invalid-template.admbak');
  await fs.writeFile(badPath, encryptSyntheticRecords(invalid));
  await assert.rejects(verifyBackup(badPath, SECRET), /şablon taslağı geçersiz/);
  const v14 = rows.filter(row => row.table !== 'whatsapp_template_drafts');
  v14[0].schemaVersion = 14;
  const oldPath = path.join(f.dir, 'v14.admbak');
  await fs.writeFile(oldPath, encryptSyntheticRecords(v14));
  const old = await testDatabase(t, {backupPassphrase: SECRET});
  assert.equal((await restoreBackup(old.db, oldPath)).schemaVersion, 14);
  assert.equal(Number((await old.db.one('SELECT COUNT(*) AS n FROM whatsapp_template_drafts')).n), 0);
});

integration('company WhatsApp window survives backup and prior archives use default hours', async t => {
  const f=await seed(t);
  await f.db.execute("INSERT INTO whatsapp_delivery_window VALUES('company',360,1260,390,1170,'2026-12-09',1,?)",[nowIso()]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.deepEqual(await target.db.one('SELECT start_min,end_min FROM whatsapp_delivery_window'),{start_min:390,end_min:1170});
  const rows=readSyntheticRecords(await fs.readFile(report.path));
  const invalid=structuredClone(rows);invalid.find(row=>row.table==='whatsapp_delivery_window').values[4]=380;
  const badPath=path.join(f.dir,'invalid-window.admbak');await fs.writeFile(badPath,encryptSyntheticRecords(invalid));
  await assert.rejects(verifyBackup(badPath,SECRET),/gönderim aralığı geçersiz/);
  const v15=rows.filter(row=>row.table!=='whatsapp_delivery_window');v15[0].schemaVersion=15;
  const oldPath=path.join(f.dir,'v15.admbak');await fs.writeFile(oldPath,encryptSyntheticRecords(v15));
  const old=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(old.db,oldPath)).schemaVersion,15);
  assert.equal(await old.db.one('SELECT id FROM whatsapp_delivery_window'),null);
});

integration('workflow switches survive encrypted restore and schema 17 archives keep their defaults', async t=>{
  const f=await seed(t),stamp='2026-12-09T12:00:00.000Z';
  await f.db.execute('INSERT INTO whatsapp_event_settings VALUES(?,?,?,?,?)',
    ['company','[]',stamp,2,stamp]);
  await f.db.execute('INSERT INTO whatsapp_event_settings VALUES(?,?,?,?,?)',
    [f.uid,'["work_approved"]',null,1,stamp]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  const company=await target.db.one("SELECT bestelling_from FROM whatsapp_event_settings WHERE scope_id='company'");
  assert.equal(company.bestelling_from,stamp);
  assert.equal((await target.db.one('SELECT disabled_json FROM whatsapp_event_settings WHERE scope_id=?',[f.uid])).disabled_json,'["work_approved"]');
  const rows=readSyntheticRecords(await fs.readFile(report.path));
  const invalid=structuredClone(rows);invalid.find(row=>row.table==='whatsapp_event_settings'&&row.values[0]===f.uid).values[1]='["bestelling_received"]';
  const badPath=path.join(f.dir,'invalid-workflow-switch.admbak');await fs.writeFile(badPath,encryptSyntheticRecords(invalid));
  await assert.rejects(verifyBackup(badPath,SECRET),/WhatsApp bildirim ayarı geçersiz/);
  const older=rows.filter(row=>row.table!=='whatsapp_event_settings');older[0].schemaVersion=17;
  const olderPath=path.join(f.dir,'v17.admbak');await fs.writeFile(olderPath,encryptSyntheticRecords(older));
  const restored=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(restored.db,olderPath)).schemaVersion,17);
  assert.equal(Number((await restored.db.one('SELECT COUNT(*) AS n FROM whatsapp_event_settings')).n),0);
});

integration('schema 19 restores pending leave notifications without replay, and schema 18 archives stay readable',async t=>{
  const f=await seed(t),id=newId(),stamp=nowIso();
  await f.db.execute("INSERT INTO leave_requests(id,client_id,user_id,start_date,end_date,kind,status,created_at,updated_at) VALUES(?,?,?,'2026-12-10','2026-12-10','leave','approved',?,?)",
    [id,'synthetic-leave-v19',f.uid,stamp,stamp]);
  await f.db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,1,'leave_approved',?,'pending',?,?)",
    [HASH(id),f.uid,id,HASH('+32470000001'),stamp,stamp]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.deepEqual(await target.db.one('SELECT status,event FROM workflow_notifications WHERE entry_id=?',[id]),{status:'uncertain',event:'leave_approved'});
  const rows=readSyntheticRecords(await fs.readFile(report.path));rows[0].schemaVersion=18;
  const legacy=path.join(f.dir,'v18-leave.admbak');
  await fs.writeFile(legacy,encryptSyntheticRecords(rows));
  await assert.rejects(verifyBackup(legacy,SECRET),/durum bildirimi geçersiz/);
  const older=rows.filter(row=>row.table!=='workflow_notifications');
  const olderPath=path.join(f.dir,'v18.admbak');await fs.writeFile(olderPath,encryptSyntheticRecords(older));
  const restored=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(restored.db,olderPath)).schemaVersion,18);
  assert.equal((await restored.db.one('SELECT status FROM leave_requests WHERE id=?',[id])).status,'approved');
  assert.equal(await restored.db.one('SELECT id FROM workflow_notifications WHERE entry_id=?',[id]),null);
});

integration('new manager alerts restore as uncertain and cannot appear in a schema 19 archive',async t=>{
  const f=await seed(t),id=newId(),stamp=nowIso();
  await f.db.execute("INSERT INTO leave_requests(id,client_id,user_id,start_date,end_date,kind,status,created_at,updated_at) VALUES(?,?,?,'2026-12-10','2026-12-10','leave','submitted',?,?)",
    [id,'synthetic-manager-leave',f.uid,stamp,stamp]);
  await f.db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,1,'leave_requested',?,'pending',?,?)",
    [HASH(id),f.uid,id,HASH('+32470000009'),stamp,stamp]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.equal((await target.db.one('SELECT status FROM workflow_notifications WHERE entry_id=?',[id])).status,'uncertain');
  const rows=readSyntheticRecords(await fs.readFile(report.path));rows[0].schemaVersion=19;
  const invalid=path.join(f.dir,'v19-with-manager-alert.admbak');
  await fs.writeFile(invalid,encryptSyntheticRecords(rows));
  await assert.rejects(verifyBackup(invalid,SECRET),/durum bildirimi geçersiz/);
  const older=path.join(f.dir,'v19-no-manager-alert.admbak');
  await fs.writeFile(older,encryptSyntheticRecords(rows.filter(row=>row.table!=='workflow_notifications')));
  const restored=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(restored.db,older)).schemaVersion,19);
  assert.equal((await restored.db.one('SELECT status FROM leave_requests WHERE id=?',[id])).status,'submitted');
});

integration('work received messages restore as uncertain and schema 20 keeps its earlier notification journal',async t=>{
  const f=await seed(t),stamp=nowIso();
  const insert=(event,status)=>f.db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,1,?,?,?,?,?)",
    [HASH(event),f.uid,f.eid,event,HASH('+32470000001'),status,stamp,stamp]);
  await insert('received','pending');
  await insert('approved','delivered');
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.equal((await target.db.one("SELECT status FROM workflow_notifications WHERE event='received'")).status,'uncertain');
  const rows=readSyntheticRecords(await fs.readFile(report.path));
  rows[0].schemaVersion=20;
  const older=path.join(f.dir,'v20.admbak');
  await fs.writeFile(older,encryptSyntheticRecords(rows));
  await assert.rejects(verifyBackup(older,SECRET),/durum bildirimi geçersiz/);
  await fs.writeFile(older,encryptSyntheticRecords(rows.filter(row=>row.table!=='workflow_notifications'||row.values[0]!==HASH('received'))));
  const restored=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(restored.db,older)).schemaVersion,20);
  assert.deepEqual(await restored.db.query('SELECT event,status FROM workflow_notifications'),[{event:'approved',status:'delivered'}]);
});

integration('the weekly reminder schedule is restored and schema 21 backups have no stored schedule',async t=>{
  const f=await seed(t),stamp=nowIso();
  await f.db.execute("INSERT INTO whatsapp_weekly_missing VALUES('company',5,'17:45',4,'18:20','2026-12-09',1,?)",[stamp]);
  await f.db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,1,'weekly_missing',?,'pending',?,?)",[HASH(f.uid),f.uid,f.eid,HASH('+32470000001'),stamp,stamp]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.deepEqual(await target.db.one('SELECT weekday,clock FROM whatsapp_weekly_missing'),{weekday:4,clock:'18:20'});
  assert.equal((await target.db.one("SELECT status FROM workflow_notifications WHERE event='weekly_missing'")).status,'uncertain');
  const rows=readSyntheticRecords(await fs.readFile(report.path));
  rows[0].schemaVersion=21;
  const older=path.join(f.dir,'v21.admbak');
  await fs.writeFile(older,encryptSyntheticRecords(rows));
  await assert.rejects(verifyBackup(older,SECRET),/durum bildirimi geçersiz/);
  await fs.writeFile(older,encryptSyntheticRecords(rows.filter(row=>!['whatsapp_weekly_missing','workflow_notifications'].includes(row.table))));
  const restored=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(restored.db,older)).schemaVersion,21);
  assert.equal(await restored.db.one('SELECT id FROM whatsapp_weekly_missing'),null);
});

integration('manager summary schedules restore without replay and schema 26 backups retain their prior journal',async t=>{
  const f=await seed(t),stamp='2026-12-11T18:00:00.000Z';
  await f.db.execute("INSERT INTO whatsapp_manager_summaries VALUES('weekly',0,5,'19:00',1,5,'19:00','2026-12-11',1,?)",[stamp]);
  for(const [event,status] of [['manager_weekly','dispatching'],['missing_work','delivered']]){
    await f.db.execute('INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,1,?,?,?,?,?)',
      [HASH(event),f.uid,f.eid,event,HASH('+32470000001'),status,stamp,stamp]);
  }
  const report=await backupDatabase(f.db);
  const restored=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(restored.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.deepEqual(await restored.db.one('SELECT enabled,weekday,clock FROM whatsapp_manager_summaries'),{enabled:1,weekday:5,clock:'19:00'});
  assert.equal((await restored.db.one("SELECT status FROM workflow_notifications WHERE event='manager_weekly'")).status,'uncertain');
  const previous=path.join(f.dir,'v26.admbak');
  const rows=readSyntheticRecords(await fs.readFile(report.path));
  rows[0].schemaVersion=26;
  await fs.writeFile(previous,encryptSyntheticRecords(rows.filter(row=>row.table!=='whatsapp_manager_summaries'&&
    (row.table!=='workflow_notifications'||row.values[0]!==HASH('manager_weekly')))));
  const upgraded=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(upgraded.db,previous)).schemaVersion,26);
  assert.equal(await upgraded.db.one('SELECT id FROM whatsapp_manager_summaries'),null);
  assert.equal((await upgraded.db.one("SELECT status FROM workflow_notifications WHERE event='missing_work'")).status,'delivered');
});


integration('receipt correction journal and cancelled evidence survive encrypted restore',async t=>{
  const f=await seed(t);
  const {prepareReceiptCorrection,completeReceiptCorrection}=await import('../src/receipt-corrections.mjs');
  const admin={id:f.uid};
  const op=await f.db.transaction(async c=>{
    await c.execute('DELETE FROM entry_receipts WHERE receipt_id=?',[f.rid]);
    const row=await c.one('SELECT * FROM receipts WHERE id=?',[f.rid]);
    return prepareReceiptCorrection(c,f.db,admin,row,{revision:1,action:'cancel',photoSha256:HASH(NORMALIZED),reason:'Synthetic test'});
  });
  const prepared=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,prepared.path)).schemaVersion,SCHEMA_VERSION);
  const result=await target.db.transaction(c=>completeReceiptCorrection(c,target.db,admin,op.id,1));
  assert.equal(result.receipt.status,'cancelled');
  const completed=await target.db.one('SELECT state FROM receipt_corrections WHERE id=?',[op.id]);
  assert.equal(completed.state,'completed');
  assert.deepEqual((await target.db.one("SELECT data FROM receipt_files WHERE receipt_id=? AND kind='original'",[f.rid])).data,PHOTO);
});

integration('abandoned receipt correction stays fenced after encrypted backup restore',async t=>{
  const f=await seed(t);
  const {abandonReceiptCorrection,prepareReceiptCorrection}=await import('../src/receipt-corrections.mjs');
  const admin={id:f.uid},payload={revision:1,action:'cancel',photoSha256:HASH(NORMALIZED),reason:'Synthetic rejected request'};
  const saved=await f.db.transaction(async c=>{
    const row=await c.one('SELECT * FROM receipts WHERE id=?',[f.rid]);
    return abandonReceiptCorrection(c,f.db,admin,row,payload);
  });
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  const closed=await target.db.one('SELECT state FROM receipt_corrections WHERE id=?',[saved.correction.id]);
  assert.equal(closed.state,'abandoned');
  const row=await target.db.one('SELECT * FROM receipts WHERE id=?',[f.rid]);
  assert.equal(row.revision,2);assert.equal(row.amount_cents,1617);assert.equal(row.status,'imported');
  await assert.rejects(target.db.transaction(c=>prepareReceiptCorrection(c,target.db,admin,row,payload)));
  assert.deepEqual((await target.db.one("SELECT data FROM receipt_files WHERE receipt_id=? AND kind='original'",[f.rid])).data,PHOTO);
  assert.ok(await target.db.one('SELECT 1 FROM entry_receipts WHERE receipt_id=?',[f.rid]));
  const older=path.join(f.dir,'v28-abandoned.admbak'),records=readSyntheticRecords(await fs.readFile(report.path));
  records[0].schemaVersion=28;
  await fs.writeFile(older,encryptSyntheticRecords(records));
  await assert.rejects(verifyBackup(older,SECRET),/fiş düzeltmesini desteklemiyor/);
});

integration('reviewed browser pilot snapshots retain exact revisions in encrypted backups; old archives have no pilot data',async t=>{
  const f=await seed(t);
  const rows=JSON.stringify([{date:'2026-12-07',code:'E123456',title:'Synthetic site'}]);
  await f.db.execute('INSERT INTO timewax_pilot_snapshots(user_id,week_start,revision,rows_json,actor_id,created_at) VALUES(?,?,?,?,?,?)',[f.uid,'2026-12-07',1,rows,f.uid,nowIso()]);
  const report=await backupDatabase(f.db);assert.equal(report.counts.timewax_pilot_snapshots,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal((await target.db.one('SELECT rows_json FROM timewax_pilot_snapshots WHERE user_id=?',[f.uid])).rows_json,rows);
  const legacyRows=readSyntheticRecords(await fs.readFile(report.path)).filter(r=>r.table!=='timewax_pilot_snapshots');legacyRows[0].schemaVersion=29;
  const old=path.join(f.dir,'v29-timewax.admbak');await fs.writeFile(old,encryptSyntheticRecords(legacyRows));
  const legacy=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(legacy.db,old)).schemaVersion,29);
  assert.equal(Number((await legacy.db.one('SELECT COUNT(*) AS n FROM timewax_pilot_snapshots')).n),0);
});

integration('partial Timewax observations survive encrypted backup and old v30 archives stay readable',async t=>{
  const f=await seed(t);
  const {saveObservation,decodeObservationRow}=await import('../src/timewax-observation-store.mjs');
  const scope={userId:f.uid,sourceHash:HASH('synthetic-observation-scope')};
  const now=Date.parse('2026-01-05T12:05:00.000Z');
  const input={version:1,complete:false,start:'2026-01-05',end:'2026-01-11',
    observedAt:'2026-01-05T12:00:00.000Z',ambiguous:0,skipped:0,
    rows:[{date:'2026-01-05',code:'E000001',title:'Synthetic site'}],
    uncoded:[{date:'2026-01-06',title:'Synthetic service'}]};
  await f.db.execute('INSERT INTO timewax_access(user_id,source_hash,updated_at) VALUES(?,?,?)',[f.uid,scope.sourceHash,nowIso()]);
  await saveObservation(f.db,scope,input,now);
  const original=await f.db.one('SELECT * FROM timewax_observations');
  const report=await backupDatabase(f.db);assert.equal(report.counts.timewax_observations,1);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(target.db,report.path)).schemaVersion,SCHEMA_VERSION);
  assert.deepEqual(await target.db.one('SELECT * FROM timewax_observations'),original);
  assert.deepEqual(decodeObservationRow(original).observation,input);
  const records=readSyntheticRecords(await fs.readFile(report.path));
  const corrupted=structuredClone(records);
  corrupted.find(r=>r.table==='timewax_observations').values[6]='f'.repeat(64);
  const invalid=path.join(f.dir,'corrupt-observation.admbak');
  await fs.writeFile(invalid,encryptSyntheticRecords(corrupted));
  await assert.rejects(verifyBackup(invalid,SECRET),/Timewax gözlem bütünlüğü/);
  const legacy=records.filter(r=>r.table!=='timewax_observations');legacy[0].schemaVersion=30;
  const old=path.join(f.dir,'v30-observation.admbak');
  await fs.writeFile(old,encryptSyntheticRecords(legacy));
  const oldTarget=await testDatabase(t,{backupPassphrase:SECRET});
  assert.equal((await restoreBackup(oldTarget.db,old)).schemaVersion,30);
  assert.equal(Number((await oldTarget.db.one('SELECT COUNT(*) AS n FROM timewax_observations')).n),0);
  assert.equal((await oldTarget.db.one('SELECT status FROM entries WHERE id=?',[f.eid])).status,'imported');
});

integration('APK earnings survive encrypted restore and schema 32 work remains readable',async t=>{
  const f=await seed(t),source='a'.repeat(64);
  await f.db.execute('INSERT INTO apk_work(source_id,user_id,project_id,work_date,`start`,`end`,break_minutes,rate_cents,updated_at,earned_cents) VALUES(?,?,?,?,?,?,?,?,?,?)',
    [source,f.uid,f.pid,'2026-12-06','07:00','16:00',60,2000,nowIso(),15995]);
  const report=await backupDatabase(f.db);
  const target=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(target.db,report.path);
  assert.equal((await target.db.one('SELECT earned_cents FROM apk_work WHERE source_id=?',[source])).earned_cents,15995);
  const old=readSyntheticRecords(await fs.readFile(report.path));
  old[0].schemaVersion=32;
  old.find(row=>row.table==='apk_work').values.pop();
  const oldPath=path.join(f.dir,'apk-earnings-legacy.admbak');
  await fs.writeFile(oldPath,encryptSyntheticRecords(old));
  const legacy=await testDatabase(t,{backupPassphrase:SECRET});
  await restoreBackup(legacy.db,oldPath);
  const historic=await legacy.db.one('SELECT rate_cents,earned_cents FROM apk_work WHERE source_id=?',[source]);
  assert.equal(historic.rate_cents,2000);
  assert.equal(historic.earned_cents,null);
});
