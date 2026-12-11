import {validateWhatsAppEventSettings} from './whatsapp-event-settings.mjs';
import {validateWeeklyMissing} from './weekly-missing.mjs';
import {validateManagerSummary} from './manager-summary.mjs';
import {validateWindowRow} from './whatsapp-window.mjs';
import {validateTemplateDraft} from './whatsapp-template-library.mjs';
import {validateStaffCorrection} from './staff-corrections.mjs';
import {validateWorkRequest} from './whatsapp-work.mjs';
import {readPeriodSnapshot} from './period-signatures.mjs';
import {decodeCorrection} from './work-corrections.mjs';
import {decodeReceiptCorrection} from './receipt-corrections.mjs';
import {decodePilotSnapshot} from './timewax-pilot.mjs';
import {decodeObservationRow} from './timewax-observation-store.mjs';
import {validateAlertBackup} from './bestelling-alerts.mjs';
/** Encrypted, streaming backups. No plaintext temporary archive or production secrets in metadata. */
import { createCipheriv, createDecipheriv, createHash, randomBytes, scrypt as scryptCallback } from 'node:crypto';
import { promisify } from 'node:util';
import { createReadStream, createWriteStream } from 'node:fs';
import fs from 'node:fs/promises';
import path from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { createGzip, createGunzip } from 'node:zlib';
import { SCHEMA_VERSION, TABLES, WORK_NOTIFICATION_EVENTS, LEAVE_NOTIFICATION_EVENTS, LEAVE_REQUEST_NOTIFICATION, WORK_RECEIVED_NOTIFICATION, WEEKLY_MISSING_NOTIFICATION, CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION, MANAGER_MISSING_NOTIFICATION, MANAGER_SUMMARY_EVENTS, INVOICE_READY_NOTIFICATION } from './schema.mjs';
import {defaultsFromRow} from './worker-defaults.mjs';
import { DEFAULT_SCOPE, validateScheduleRow } from './reminder-settings.mjs';

const derive = promisify(scryptCallback);
const MAGIC = Buffer.from('ADMTEAM-BACKUP-1\n');
const HEADER_MAX = 2048;
const TAG_BYTES = 16;
const MAX_LINE = 12_000_000;
const MAX_RECORDS = 1_000_000;
const MAX_PHOTO_BYTES = 8_000_000;
const GENERATED_NAME = /^adm-team-\d{8}T\d{9}Z-[a-f0-9]{12}\.admbak$/;
const FORMAT = 'adm-team-node-backup-1';
const COLUMNS = Object.freeze({
  users: ['id','username','name','password_hash','role','active','phone','whatsapp_opt_in','preferred_language','work_days','created_at'],
  projects: ['id','code','name','city','active'],
  assignments: ['user_id','project_id'],
  entries: ['id','client_id','user_id','work_date','project_id','start','end','break_minutes','note','status','revision','rejection_reason','created_at','updated_at','approved_by','approved_at','imported_at'],
  receipts: ['id','user_id','project_id','amount_cents','receipt_date','category','ocr_text','needs_review','confirmed','status','revision','filename','mime_type','created_at','updated_at','approved_by','imported_at'],
  receipt_files: ['receipt_id','kind','mime_type','data','sha256'],
  entry_receipts: ['entry_id','receipt_id'],
  absences: ['user_id','work_date','created_at'],
  snoozes: ['user_id','work_date','phase','until_at'],
  reminders: ['id','user_id','work_date','phase','stage','due_at','cycle','status','message_id','detail','resolved','created_at','updated_at'],
  audit: ['id','actor_id','action','entity_id','created_at','details'],
  apk_worker_links: ['user_id','source_worker','rate_cents','updated_at'],
  apk_project_links: ['source_key','project_id','customer_name','updated_at'],
  apk_work: ['source_id','user_id','project_id','work_date','start','end','break_minutes','rate_cents','updated_at','earned_cents'],
  leave_requests: ['id','client_id','user_id','start_date','end_date','kind','note','status','revision','source','decision_note','decided_by','decided_at','created_at','updated_at'],
  week_signatures: ['id','user_id','project_id','week_start','signer_name','signature_png','image_sha256','work_hash','revision','signed_at'],
  whatsapp_incoming: ['message_id','user_id','state','reply_text','created_at'],
  whatsapp_sessions: ['user_id','pending_kind','pending_json','expires_at'],
  reminder_schedules: ['scope_id','previous_json','schedule_json','effective_from','revision','updated_at'],
  whatsapp_work_requests: ['id','user_id','work_date','city','company','project_hint','start','end','break_minutes','status','revision','entry_id','decision_note','created_at','updated_at'],
  customer_workflows:['customer_key','customer_name','signature_required','signature_reminder','whatsapp_updates','updated_at'],
  workflow_notifications:['id','user_id','entry_id','entry_revision','event','recipient_hash','status','message_id','created_at','updated_at'],
  period_signatures:['id','user_id','project_id','start_date','end_date','signer_name','signature_png','image_sha256','snapshot_json','snapshot_sha256','revision','signed_at'],
  work_corrections:['id','entry_id','entry_revision','action','original_json','change_json','state','actor_id','created_at','updated_at'],
  receipt_corrections:['id','receipt_id','receipt_revision','action','original_json','change_json','state','actor_id','created_at','updated_at'],
  signature_reminders:['id','user_id','project_id','work_date','week_start','recipient_hash','status','message_id','created_at','updated_at'],
  bestelling_mail_policies:['user_id','customer_key','customer_name','updated_at'],
  bestelling_mail_alerts:['id','user_id','customer_key','content_sha256','sender_hash','recipient_hash','received_at','status','message_id','created_at','updated_at'],
  timewax_access:['user_id','source_hash','updated_at'],
  timewax_pilot_snapshots:['user_id','week_start','revision','rows_json','actor_id','created_at'],
  timewax_observations:['user_id','source_hash','observed_at','start_date','end_date','payload_json','content_sha256','received_at'],
  apk_worker_defaults:['user_id','start_min','pause_min','end_min','updated_at'],
  whatsapp_event_settings:['scope_id','disabled_json','bestelling_from','revision','updated_at'],
  whatsapp_delivery_window:['id','previous_start_min','previous_end_min','start_min','end_min','effective_from','revision','updated_at'],
  whatsapp_manager_summaries:['id','previous_enabled','previous_weekday','previous_clock','enabled','weekday','clock','effective_from','revision','updated_at'],
  whatsapp_weekly_missing:['id','previous_weekday','previous_clock','weekday','clock','effective_from','revision','updated_at'],
  whatsapp_template_drafts:['kind','locale','message','state','revision','updated_at'],
  staff_correction_requests:['id','user_id','target_type','target_id','target_revision','work_date','action','reason','state','decision_note','decided_by','created_at','updated_at'],
});
const PRIMARY_KEYS = Object.freeze({
  whatsapp_manager_summaries:['id'],
  receipt_corrections:['id'],
  timewax_pilot_snapshots:['user_id','week_start','revision'],
  timewax_observations:['user_id','source_hash','observed_at'],
  whatsapp_weekly_missing:['id'],
  users: ['id'], projects: ['id'], assignments: ['user_id','project_id'], entries: ['id'], receipts: ['id'],
  receipt_files: ['receipt_id','kind'], entry_receipts: ['entry_id','receipt_id'], absences: ['user_id','work_date'],
  snoozes: ['user_id','work_date','phase'], reminders: ['id'], audit: ['id'], apk_worker_links: ['user_id'], apk_project_links: ['source_key'], apk_work: ['source_id'],
  leave_requests: ['id'], week_signatures: ['id'], whatsapp_incoming: ['message_id'], whatsapp_sessions: ['user_id'], reminder_schedules: ['scope_id'], whatsapp_work_requests:['id'], customer_workflows:['customer_key'], workflow_notifications:['id'], period_signatures:['id'], work_corrections:['id'], signature_reminders:['id'], bestelling_mail_policies:['user_id','customer_key'], bestelling_mail_alerts:['id'], timewax_access:['user_id'], apk_worker_defaults:['user_id'], staff_correction_requests:['id'], whatsapp_template_drafts:['kind','locale'], whatsapp_delivery_window:['id'], whatsapp_event_settings:['scope_id'],
});

function bad(message = 'Yedek dosyası doğrulanamadı. Şifreyi ve dosyanın bütünlüğünü kontrol edin.') { throw new Error(message); }
function pass(value) {
  if (typeof value !== 'string' || value.length < 16 || value.length > 1024 || /^REPLACE_/i.test(value)) bad('Yedek şifresi en az 16, en fazla 1024 karakter olmalı; örnek şifre kullanılamaz.');
  return value;
}
function quote(value) { return '`' + value + '`'; } // Called only for the hard-coded whitelist above.
function line(value) { return Buffer.from(JSON.stringify(value) + '\n', 'utf8'); }
function validObject(value, keys) {
  return value && typeof value === 'object' && !Array.isArray(value) && Object.keys(value).length === keys.length && keys.every(k => Object.hasOwn(value, k));
}
function b64(value, bytes) {
  if (typeof value !== 'string' || !/^[A-Za-z0-9+/]*={0,2}$/.test(value) || value.length % 4) bad();
  const buffer = Buffer.from(value, 'base64');
  if (buffer.toString('base64') !== value || (bytes !== undefined && buffer.length !== bytes)) bad();
  return buffer;
}
async function keyFor(passphrase, salt) { return derive(pass(passphrase), salt, 32, { N: 32768, r: 8, p: 1, maxmem: 128 * 1024 * 1024 }); }

function under(candidate, directory) {
  if (!directory) return false;
  const relative = path.relative(path.resolve(directory), candidate);
  return relative === '' || (!relative.startsWith('..' + path.sep) && relative !== '..' && !path.isAbsolute(relative));
}
async function privateDestination(destination, config) {
  const directory = path.dirname(destination);
  if (under(destination, config.staticDir) || under(destination, config.root) || /(?:^|[\\/])(?:public_html|htdocs|wwwroot|hbuilds)(?:[\\/]|$)/i.test(destination)) bad('Yedek dizini web sitesinin ve uygulama dağıtım klasörünün dışında olmalı.');
  await fs.mkdir(directory, { recursive: true, mode: 0o700 });
  const actualDirectory = await fs.realpath(directory);
  const actualDestination = path.join(actualDirectory, path.basename(destination));
  const actualStatic = config.staticDir ? await fs.realpath(config.staticDir).catch(() => config.staticDir) : '';
  const actualRoot = config.root ? await fs.realpath(config.root).catch(() => config.root) : '';
  if (under(actualDestination, actualStatic) || under(actualDestination, actualRoot) || /(?:^|[\\/])(?:public_html|htdocs|wwwroot|hbuilds)(?:[\\/]|$)/i.test(actualDestination)) bad('Yedek dizini web sitesinin ve uygulama dağıtım klasörünün dışında olmalı.');
}

function decodeRow(record, archiveVersion = SCHEMA_VERSION) {
  if (!validObject(record, ['type','table','values']) || record.type !== 'row' || !Object.hasOwn(COLUMNS, record.table) || !Array.isArray(record.values)) bad('Yedekte geçersiz kayıt veya tablo var.');
  const legacyWork=record.table==='apk_work'&&archiveVersion<33;
  const columns=legacyWork?COLUMNS.apk_work.slice(0,-1):COLUMNS[record.table];
  if (record.values.length !== columns.length) bad('Yedek kayıt alanları sürümle uyuşmuyor.');
  const row = {};
  for (let i = 0; i < columns.length; i++) {
    const value = record.values[i];
    if (value !== null && typeof value !== 'string' && !(typeof value === 'number' && Number.isSafeInteger(value))) bad('Yedekte geçersiz alan türü var.');
    if (typeof value === 'string' && value.length > MAX_LINE) bad();
    row[columns[i]] = value;
  }
  if(record.table==='apk_work'){
    if(legacyWork)row.earned_cents=null;
    if(row.earned_cents!==null&&(!Number.isSafeInteger(row.earned_cents)||row.earned_cents<0||row.earned_cents>240000000))
      bad('Yedekte APK çalışan kazancı geçersiz.');
  }
  for (const key of PRIMARY_KEYS[record.table]) {
    if (row[key] === null || row[key] === '' || !['string','number'].includes(typeof row[key])) bad('Yedek kayıt kimliği eksik.');
  }
  if(record.table==='timewax_observations'){
    if(archiveVersion<31)bad('Yedek sürümü Timewax gözlemlerini desteklemiyor.');
    try{decodeObservationRow(row);}catch{bad('Yedekte Timewax gözlem bütünlüğü geçersiz.');}
  }
  if(record.table==='timewax_pilot_snapshots'){
    if(archiveVersion<30)bad('Yedek sürümü Timewax pilot geçmişini desteklemiyor.');
    try{decodePilotSnapshot(row);}catch{bad('Yedekte Timewax pilot geçmişi geçersiz.');}
  }
  if(record.table==='timewax_access'&&(!/^[a-f0-9]{32}$/.test(row.user_id)||!/^[a-f0-9]{64}$/.test(row.source_hash)||typeof row.updated_at!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/.test(row.updated_at)||!Number.isFinite(Date.parse(row.updated_at))))bad('Yedekte Timewax erişimi geçersiz.');
  if(record.table==='whatsapp_event_settings'){
    try{validateWhatsAppEventSettings(row);}catch{bad('Yedekte WhatsApp bildirim ayarı geçersiz.');}
  }
  if(record.table==='whatsapp_delivery_window'){
    try{validateWindowRow(row);}catch{bad('Yedekte WhatsApp gönderim aralığı geçersiz.');}
  }
  if(record.table==='whatsapp_manager_summaries'){
    try{validateManagerSummary(row);}catch{bad('Yedekte firma özeti ayarı geçersiz.');}
  }
  if(record.table==='whatsapp_weekly_missing'){
    try{validateWeeklyMissing(row);}catch{bad('Yedekte haftalık hatırlatma ayarı geçersiz.');}
  }
  if(record.table==='whatsapp_template_drafts'){
    try{validateTemplateDraft(row);}catch{bad('Yedekte WhatsApp şablon taslağı geçersiz.');}
  }
  if(record.table==='staff_correction_requests'){
    try{validateStaffCorrection(row);}catch{bad('Yedekte çalışan düzeltme talebi geçersiz.');}
  }
  if(record.table==='apk_worker_defaults'){
    try{defaultsFromRow(row);}catch{bad('Yedekte çalışan varsayılan saatleri geçersiz.');}
    if(!/^[a-f0-9]{32}$/.test(row.user_id)||typeof row.updated_at!=='string'||!Number.isFinite(Date.parse(row.updated_at)))bad('Yedekte çalışan varsayılan saatleri geçersiz.');
  }
  if(record.table==='customer_workflows'){
    if(typeof row.customer_name!=='string'||!row.customer_name.trim()||row.customer_name.length>200||
      createHash('sha256').update(row.customer_name).digest('hex')!==row.customer_key||
      !['signature_required','signature_reminder','whatsapp_updates'].every(key=>[0,1].includes(row[key])))bad('Yedekte müşteri ayarı geçersiz.');
  }
  if(record.table==='workflow_notifications'){
    if(!/^[a-f0-9]{64}$/.test(row.id)||!/^[a-f0-9]{64}$/.test(row.recipient_hash)||
      !/^[a-f0-9]{32}$/.test(row.entry_id)||!Number.isInteger(row.entry_revision)||row.entry_revision<1||
      !(WORK_NOTIFICATION_EVENTS.includes(row.event)||(archiveVersion>=19&&LEAVE_NOTIFICATION_EVENTS.includes(row.event))||
        (archiveVersion>=20&&row.event===LEAVE_REQUEST_NOTIFICATION)||(archiveVersion>=21&&row.event===WORK_RECEIVED_NOTIFICATION)||
        (archiveVersion>=22&&row.event===WEEKLY_MISSING_NOTIFICATION)||(archiveVersion>=23&&row.event===CORRECTION_REQUEST_NOTIFICATION)||
        (archiveVersion>=24&&row.event===SIGNATURE_RECEIVED_NOTIFICATION)||(archiveVersion>=25&&row.event===MANAGER_WORK_NOTIFICATION)||
        (archiveVersion>=26&&row.event===MANAGER_MISSING_NOTIFICATION)||
        (archiveVersion>=27&&Object.values(MANAGER_SUMMARY_EVENTS).includes(row.event))||
        (archiveVersion>=32&&row.event===INVOICE_READY_NOTIFICATION))||
      !['pending','waiting_setup','dispatching','accepted','sent','delivered','read','failed','uncertain','cancelled','expired'].includes(row.status))bad('Yedekte durum bildirimi geçersiz.');
  }
  if (record.table === 'whatsapp_work_requests') {
    try { validateWorkRequest(row); } catch { bad('Yedekte WhatsApp çalışma kaydı geçersiz.'); }
  }
  if (record.table === 'reminder_schedules') {
    try { validateScheduleRow(row); } catch { bad('Yedekte hatırlatma ayarı geçersiz.'); }
  }
  if(['bestelling_mail_policies','bestelling_mail_alerts'].includes(record.table)&&!validateAlertBackup(record.table,row))bad('Yedekte Bestelling bildirim kaydı geçersiz.');
  if(record.table==='signature_reminders'){
    const date=v=>typeof v==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(v)&&Number.isFinite(Date.parse(v))&&new Date(v).toISOString().slice(0,10)===v;
    if(!/^[a-f0-9]{64}$/.test(row.id)||!/^[a-f0-9]{64}$/.test(row.recipient_hash)||
      !/^[a-f0-9]{32}$/.test(row.user_id)||!/^[a-f0-9]{32}$/.test(row.project_id)||
      !date(row.work_date)||!date(row.week_start)||new Date(row.week_start).getUTCDay()!==1||
      row.work_date<row.week_start||Date.parse(row.work_date)-Date.parse(row.week_start)>6*86400000||
      createHash('sha256').update(JSON.stringify(['signature-reminder-v1',row.user_id,row.project_id,row.work_date])).digest('hex')!==row.id||
      !['pending','waiting_setup','dispatching','accepted','sent','delivered','read','failed','uncertain','cancelled','expired'].includes(row.status))bad('Yedekte imza hatırlatması geçersiz.');
  }
  if(record.table==='receipt_corrections'){
    if(row.state==='abandoned'&&archiveVersion<29)bad('Yedek sürümü iptal edilmiş fiş düzeltmesini desteklemiyor.');
    try{decodeReceiptCorrection(row);}catch{bad('Yedekte fiş düzeltmesi geçersiz.');}
  }
  if(record.table==='receipts'&&row.status==='cancelled'&&archiveVersion<28)bad('Yedek sürümü iptal edilmiş fişi desteklemiyor.');
  if(record.table==='work_corrections'){
    try{decodeCorrection(row);}catch{bad('Yedekte çalışma düzeltmesi geçersiz.');}
  }
  if(record.table==='period_signatures'){
    try{readPeriodSnapshot(row);}catch{bad('Yedekte imza dönemi belgesinin bütünlüğü uyuşmuyor.');}
    if(typeof row.signer_name!=='string'||!row.signer_name.trim()||row.signer_name.length>100)bad('Yedekte imzalayan geçersiz.');
  }
  if (record.table === 'week_signatures'||record.table==='period_signatures') {
    if(typeof row.signature_png!=='string'||row.signature_png.length>300000)bad('Yedek imzası geçersiz.');
    row.signature_png=b64(row.signature_png);
    if(!row.signature_png.length||row.signature_png.length>150000|| !/^[a-f0-9]{64}$/.test(row.image_sha256)||createHash('sha256').update(row.signature_png).digest('hex')!==row.image_sha256)bad('Yedek imzasının özeti uyuşmuyor.');
  }
  if (record.table === 'receipt_files') {
    if (!['original','normalized'].includes(row.kind) || !['image/jpeg','image/png','image/webp'].includes(row.mime_type) || typeof row.sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(row.sha256)) bad('Yedek fiş fotoğrafı bilgisi geçersiz.');
    if (typeof row.data !== 'string' || row.data.length > Math.ceil(MAX_PHOTO_BYTES / 3) * 4) bad('Yedek fiş fotoğrafı çok büyük.');
    row.data = b64(row.data);
    if (!row.data.length || row.data.length > MAX_PHOTO_BYTES || createHash('sha256').update(row.data).digest('hex') !== row.sha256) bad('Yedek fiş fotoğrafının özeti uyuşmuyor.');
  }
  return row;
}

async function assertSchemaShape(query) {
  for (const table of TABLES) {
    if (!Object.hasOwn(COLUMNS, table)) bad('Yeni veritabanı sürümü için yedekleme güncellenmeli.');
    const actual = await query('SELECT COLUMN_NAME AS column_name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? ORDER BY ORDINAL_POSITION', [table]);
    if (JSON.stringify(actual.map(row => row.column_name).sort()) !== JSON.stringify([...COLUMNS[table]].sort())) bad('Veritabanı alanları yedek sürümüyle uyuşmuyor. Veri atlanmaması için yedekleme güncellenmeli.');
  }
}

async function* snapshotRecords(db) {
  // A consistent InnoDB read snapshot does not block employees while the archive is streamed.
  const conn = await db.pool.getConnection();
  const digest = createHash('sha256'), counts = Object.fromEntries(TABLES.map(t => [t, 0]));
  const metadata = { type: 'metadata', format: FORMAT, schemaVersion: SCHEMA_VERSION, createdAt: new Date().toISOString() };
  let success = false;
  try {
    await assertSchemaShape(async (sql, args) => (await conn.execute(sql, args))[0]);
    await conn.query('SET TRANSACTION ISOLATION LEVEL REPEATABLE READ');
    await conn.query('START TRANSACTION WITH CONSISTENT SNAPSHOT');
    const metaLine = line(metadata); digest.update(metaLine); yield metaLine;
    for (const table of TABLES) {
      if (!Object.hasOwn(COLUMNS, table)) bad('Yeni veritabanı sürümü için yedekleme güncellenmeli.');
      const columns = COLUMNS[table], primary = PRIMARY_KEYS[table];
      let after = null;
      for (;;) {
        const where = after ? ` WHERE (${primary.map(quote).join(',')})>(${primary.map(() => '?').join(',')})` : '';
        const [rows] = await conn.execute(`SELECT ${columns.map(quote).join(',')} FROM ${quote(table)}${where} ORDER BY ${primary.map(quote).join(',')} LIMIT 1`, after || []);
        if (!rows.length) break;
        const row = rows[0];
        after = primary.map(key => row[key]);
        const values = columns.map(key => (table === 'receipt_files' && key === 'data') || (['week_signatures','period_signatures'].includes(table) && key === 'signature_png') ? row[key].toString('base64') : row[key]);
        const record = { type: 'row', table, values };
        decodeRow(record); // Refuse to preserve an already-corrupted image as a valid backup.
        const encoded = line(record);
        if (encoded.length > MAX_LINE) bad('Yedek kaydı izin verilen boyutu aşıyor.');
        digest.update(encoded); counts[table]++; yield encoded;
      }
    }
    yield line({ type: 'manifest', counts, rowsSha256: digest.digest('hex') });
    await conn.commit(); success = true;
  } finally {
    if (!success) { try { await conn.rollback(); } catch {} }
    conn.release();
  }
}

async function readEnvelope(archivePath, passphrase) {
  const handle = await fs.open(archivePath, 'r');
  try {
    const stat = await handle.stat();
    if (!stat.isFile() || stat.size < MAGIC.length + 10 + TAG_BYTES) bad();
    const prefix = Buffer.alloc(Math.min(HEADER_MAX, stat.size));
    const { bytesRead } = await handle.read(prefix, 0, prefix.length, 0);
    if (!prefix.subarray(0, MAGIC.length).equals(MAGIC)) bad('Bu dosya ADM Ekip yedeği değil.');
    const newline = prefix.indexOf(10, MAGIC.length);
    if (newline < MAGIC.length || newline >= bytesRead) bad();
    const aad = prefix.subarray(0, newline + 1);
    let header; try { header = JSON.parse(prefix.subarray(MAGIC.length, newline).toString('utf8')); } catch { bad(); }
    if (!validObject(header, ['format','cipher','kdf','salt','iv']) || header.format !== 'adm-team-encrypted-1' || header.cipher !== 'aes-256-gcm' || header.kdf !== 'scrypt-32768-8-1') bad();
    const salt = b64(header.salt, 16), iv = b64(header.iv, 12);
    const tag = Buffer.alloc(TAG_BYTES);
    const readTag = await handle.read(tag, 0, TAG_BYTES, stat.size - TAG_BYTES);
    if (readTag.bytesRead !== TAG_BYTES || stat.size - TAG_BYTES <= aad.length) bad();
    const key = await keyFor(passphrase, salt);
    const decipher = createDecipheriv('aes-256-gcm', key, iv);
    key.fill(0);
    decipher.setAAD(aad); decipher.setAuthTag(tag);
    // Keep an open file descriptor so path replacement cannot switch this pass to another file.
    const stream = handle.createReadStream({ start: aad.length, end: stat.size - TAG_BYTES - 1, autoClose: false });
    return { handle, stream, decipher };
  } catch (error) { await handle.close(); throw error; }
}

async function* boundedLines(stream) {
  let pieces = [], length = 0;
  for await (const chunk of stream) {
    let offset = 0;
    while (offset < chunk.length) {
      const next = chunk.indexOf(10, offset);
      const end = next < 0 ? chunk.length : next + 1;
      const piece = chunk.subarray(offset, end);
      pieces.push(piece); length += piece.length;
      if (length > MAX_LINE) bad('Yedek kaydı izin verilen boyutu aşıyor.');
      if (next >= 0) {
        const buffer = pieces.length === 1 ? pieces[0] : Buffer.concat(pieces, length);
        pieces = []; length = 0;
        yield buffer;
      }
      offset = end;
    }
  }
  if (length) bad('Yedek dosyası yarım kalmış.');
}

async function scanArchive(archivePath, passphrase, onRow = null) {
  const envelope = await readEnvelope(archivePath, passphrase);
  const gunzip = createGunzip();
  const pending = pipeline(envelope.stream, envelope.decipher, gunzip);
  // Attach immediately: decoding or schema validation can stop consumption before pipeline rejects.
  pending.catch(() => {});
  let metadata = null, manifest = null, total = 0, tableIndex = -1, archiveTables = TABLES;
  const counts = Object.fromEntries(TABLES.map(t => [t, 0])), digest = createHash('sha256');
  const primarySeen = new Set(), receipts = new Map();
  try {
    for await (const bytes of boundedLines(gunzip)) {
      let record;
      try { record = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes)); } catch { bad('Yedek kaydı okunamadı.'); }
      if (!metadata) {
        if (!validObject(record, ['type','format','schemaVersion','createdAt']) || record.type !== 'metadata' || record.format !== FORMAT || !Number.isInteger(record.schemaVersion) || record.schemaVersion<3 || record.schemaVersion>SCHEMA_VERSION || typeof record.createdAt !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/.test(record.createdAt) || !Number.isFinite(Date.parse(record.createdAt))) bad('Yedek sürümü veya başlığı geçersiz.');
        metadata = record;
        archiveTables = TABLES.filter(table=>(record.schemaVersion>=31||table!=='timewax_observations')&&(record.schemaVersion>=30||table!=='timewax_pilot_snapshots')&&(record.schemaVersion>=28||table!=='receipt_corrections')&&(record.schemaVersion>=27||table!=='whatsapp_manager_summaries')&&(record.schemaVersion>=22||table!=='whatsapp_weekly_missing')&&(record.schemaVersion>=18||table!=='whatsapp_event_settings')&&(record.schemaVersion>=16||table!=='whatsapp_delivery_window')&&(record.schemaVersion>=15||table!=='whatsapp_template_drafts')&&(record.schemaVersion>=14||table!=='staff_correction_requests')&&(record.schemaVersion>=13||table!=='apk_worker_defaults')&&(record.schemaVersion>=12||table!=='timewax_access')&&(record.schemaVersion>=11||!['bestelling_mail_policies','bestelling_mail_alerts'].includes(table))&&(record.schemaVersion>=10||table!=='signature_reminders')&&(record.schemaVersion>=9||table!=='work_corrections')&&(record.schemaVersion>=8||table!=='period_signatures')&&(record.schemaVersion>=7||!['customer_workflows','workflow_notifications'].includes(table))&&(record.schemaVersion>=6||table!=='whatsapp_work_requests')&&(record.schemaVersion>=4||table!=='reminder_schedules'));
        digest.update(bytes); continue;
      }
      if (manifest) bad('Yedek bitiş kaydından sonra beklenmeyen veri var.');
      if (record?.type === 'manifest') {
        if (!validObject(record, ['type','counts','rowsSha256']) || !validObject(record.counts, archiveTables) || typeof record.rowsSha256 !== 'string' || !/^[a-f0-9]{64}$/.test(record.rowsSha256)) bad('Yedek kontrol kaydı geçersiz.');
        for (const table of archiveTables) if (!Number.isSafeInteger(record.counts[table]) || record.counts[table] !== counts[table]) bad('Yedek kayıt sayısı uyuşmuyor.');
        if (digest.digest('hex') !== record.rowsSha256) bad('Yedek kayıt özeti uyuşmuyor.');
        for (const kinds of receipts.values()) if (kinds !== 3) bad('Yedekte fiş fotoğrafı veya orijinali eksik.');
        manifest = record; continue;
      }
      const row = decodeRow(record,metadata.schemaVersion), currentIndex = archiveTables.indexOf(record.table);
      if (currentIndex < 0) bad('Yedek tablosu arşiv sürümüne ait değil.');
      if (currentIndex < tableIndex) bad('Yedek tablo sırası geçersiz.');
      if (currentIndex !== tableIndex) { primarySeen.clear(); tableIndex = currentIndex; }
      const pk = JSON.stringify(PRIMARY_KEYS[record.table].map(key => row[key]));
      if (primarySeen.has(pk)) bad('Yedekte yinelenen kayıt kimliği var.');
      primarySeen.add(pk);
      if (++total > MAX_RECORDS) bad('Yedek kayıt sayısı sınırı aşıldı.');
      if (record.table === 'receipts') receipts.set(row.id, 0);
      if (record.table === 'receipt_files') {
        if (!receipts.has(row.receipt_id)) bad('Yedek fotoğrafının fiş kaydı eksik.');
        receipts.set(row.receipt_id, receipts.get(row.receipt_id) | (row.kind === 'original' ? 1 : 2));
      }
      digest.update(bytes); counts[record.table]++;
      if (onRow) await onRow(record.table, row);
    }
    await pending; // This validates the AES-GCM tag, including archives whose plaintext looked valid.
    if (!metadata || !manifest) bad('Yedek dosyası eksik veya yarım kalmış.');
    return { format: FORMAT, schemaVersion: metadata.schemaVersion, createdAt: metadata.createdAt, counts, rowsSha256: manifest.rowsSha256, totalRows: total, images: counts.receipt_files };
  } finally {
    gunzip.destroy(); envelope.stream.destroy(); envelope.decipher.destroy();
    await pending.catch(() => {});
    await envelope.handle.close();
  }
}

export async function verifyBackup(archivePath, passphrase) {
  pass(passphrase);
  try { return await scanArchive(path.resolve(archivePath), passphrase); }
  catch (error) {
    if (error.code === 'ENOENT') bad('Yedek dosyası bulunamadı.');
    if (error.code === 'ERR_OSSL_BAD_DECRYPT' || /authenticate data|invalid distance|incorrect header|unexpected end|invalid block|invalid code|incorrect data check|unknown compression/i.test(error.message || '')) bad();
    throw error;
  }
}

export async function backupDatabase(db, { outputPath, passphrase = db.config.backupPassphrase, retain = true } = {}) {
  pass(passphrase);
  if (!outputPath && !db.config.backupDir) bad('ADM_BACKUP_DIR tanımlanmalı veya çıktı yolu verilmelidir.');
  const generated = `adm-team-${new Date().toISOString().replaceAll('-', '').replaceAll(':', '').replace('.', '')}-${randomBytes(6).toString('hex')}.admbak`;
  const destination = path.resolve(outputPath || path.join(db.config.backupDir, generated));
  const directory = path.dirname(destination);
  await privateDestination(destination, db.config);
  const temporary = path.join(directory, '.' + path.basename(destination) + '.' + randomBytes(8).toString('hex') + '.tmp');
  const salt = randomBytes(16), iv = randomBytes(12);
  const header = Buffer.concat([MAGIC, line({ format: 'adm-team-encrypted-1', cipher: 'aes-256-gcm', kdf: 'scrypt-32768-8-1', salt: salt.toString('base64'), iv: iv.toString('base64') })]);
  const key = await keyFor(passphrase, salt), cipher = createCipheriv('aes-256-gcm', key, iv);
  key.fill(0); cipher.setAAD(header);
  let published = false;
  try {
    await fs.writeFile(temporary, header, { flag: 'wx', mode: 0o600 });
    await pipeline(Readable.from(snapshotRecords(db)), createGzip({ level: 6 }), cipher, createWriteStream(temporary, { flags: 'a', mode: 0o600 }));
    await fs.appendFile(temporary, cipher.getAuthTag());
    const handle = await fs.open(temporary, 'r'); try { await handle.sync(); } finally { await handle.close(); }
    const report = await verifyBackup(temporary, passphrase);
    // Atomic no-overwrite publication. Same-directory hard-link avoids POSIX rename replacing an existing backup.
    await fs.link(temporary, destination); published = true;
    await fs.unlink(temporary);
    const folderHandle = await fs.open(directory, 'r'); try { await folderHandle.sync(); } finally { await folderHandle.close(); }
    let removed = 0;
    if (retain && !outputPath) removed = await pruneBackups(db, { passphrase, protectedPath: destination });
    return { ...report, path: destination, bytes: (await fs.stat(destination)).size, removed };
  } catch (error) {
    if (error.code === 'EEXIST') bad('Bu yedek dosyası zaten var; üzerine yazılmadı.');
    // If retention fails the verified archive remains published and is never deleted as cleanup.
    if (published) error.backupPath = destination;
    throw error;
  } finally { await fs.unlink(temporary).catch(() => {}); }
}

export async function pruneBackups(db, { passphrase = db.config.backupPassphrase, protectedPath = null } = {}) {
  if (!db.config.backupDir) return 0;
  const directory = path.resolve(db.config.backupDir), keep = db.config.backupKeep;
  await privateDestination(path.join(directory, 'retention-check.admbak'), db.config);
  if (!Number.isSafeInteger(keep) || keep < 2 || keep > 365) bad('Yedek saklama sayısı 2–365 aralığında olmalı.');
  const candidates = [];
  for (const entry of await fs.readdir(directory, { withFileTypes: true })) {
    if (!entry.isFile() || !GENERATED_NAME.test(entry.name)) continue;
    const candidate = path.join(directory, entry.name);
    // Never delete an unrelated, truncated, unreadable or differently encrypted file.
    try { await verifyBackup(candidate, passphrase); candidates.push(candidate); } catch {}
  }
  candidates.sort().reverse();
  const survivors = new Set(candidates.slice(0, keep));
  if (protectedPath) survivors.add(path.resolve(protectedPath));
  let removed = 0;
  for (const candidate of candidates) if (!survivors.has(candidate)) { await fs.unlink(candidate); removed++; }
  return removed;
}

export async function restoreBackup(db, archivePath, { passphrase = db.config.backupPassphrase } = {}) {
  if (db.config.outboundEnabled !== false) bad('Geri yüklemeden önce ADM_OUTBOUND_ENABLED=0 yapın ve hatırlatma zamanlamasını durdurun.');
  if (db.config.whatsappAssistantEnabled) bad('Geri yüklemeden önce ADM_WHATSAPP_ASSISTANT_ENABLED=0 yapın.');
  const archive = path.resolve(archivePath);
  const checked = await verifyBackup(archive, passphrase); // No writes before the complete envelope/tag is verified.
  return db.transaction(async c => {
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    await assertSchemaShape((sql, args) => c.query(sql, args));
    for (const table of TABLES) if (await c.one(`SELECT 1 FROM ${quote(table)} LIMIT 1`)) bad('Geri yükleme yalnızca boş bir veritabanına yapılabilir. Mevcut kayıtların üzerine yazılmadı.');
    let remindersMarkedUncertain = 0;
    const restored = await scanArchive(archive, passphrase, async (table, row) => {
      // Even a pending snapshot record may have been sent after the snapshot was taken.
      // Resuming a restored pending queue would risk a second message for the same stage.
      if (table === 'reminders' && ['pending','waiting_setup','no_consent','dispatching'].includes(row.status)) {
        row.status = 'uncertain'; row.detail = 'Yedekten geri yüklendi: önceki gönderimin sonucu belirsiz. Otomatik tekrar gönderilmez.';
        row.updated_at = new Date().toISOString();
        remindersMarkedUncertain++;
      }
      // Restored chat confirmations must not authorize old proposals.
      // Keep message dedupe keys, but never resend an old reply or restore its body.
      if (['workflow_notifications','signature_reminders','bestelling_mail_alerts'].includes(table) && ['pending','waiting_setup','dispatching'].includes(row.status)) {
        row.status='uncertain';row.updated_at=new Date().toISOString();
      }
      if (table === 'whatsapp_sessions') return;
      if (table === 'whatsapp_incoming') {
        if (['pending','sending'].includes(row.state)) row.state = 'uncertain';
        row.reply_text = '';
      }
      if (table==='reminder_schedules' && row.scope_id!==DEFAULT_SCOPE && !await c.one('SELECT id FROM users WHERE id=?',[row.scope_id])) bad('Yedekte hatırlatma çalışanı bulunamadı.');
      const columns = COLUMNS[table];
      await c.execute(`INSERT INTO ${quote(table)}(${columns.map(quote).join(',')}) VALUES(${columns.map(() => '?').join(',')})`, columns.map(key => row[key]));
    });
    if (checked.rowsSha256 !== restored.rowsSha256 || checked.createdAt !== restored.createdAt) bad('Yedek dosyası doğrulama sırasında değişti. Geri yükleme iptal edildi.');
    // Sessions and login/Webhook transient state are intentionally never restored.
    await c.execute('DELETE FROM sessions');
    await c.execute('DELETE FROM login_attempts');
    await c.execute('DELETE FROM webhook_events');
    return { ...restored, restored: true, remindersMarkedUncertain };
  });
}
