import { parseReceipt } from './ocr.mjs';

export class HttpError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}
export const fail = (status, message) => { throw new HttpError(status, message); };

const labels = { username: 'kullanıcı adı', password: 'şifre', name: 'ad', workDate: 'çalışma günü', start: 'başlangıç', end: 'bitiş', breakMinutes: 'mola', revision: 'kayıt sürümü', receiptDate: 'fiş tarihi', amount: 'tutar', projectId: 'proje', imageBase64: 'fotoğraf', workDays: 'çalışma günleri', phone: 'telefon', category: 'gider türü' };
const text = (min = 0, max = 200, extra = {}) => ({ type: 'string', min, max, ...extra });
const integer = (min, max, extra = {}) => ({ type: 'integer', min, max, ...extra });
const array = (max, extra = {}) => ({ type: 'array', max, ...extra });
const optional = descriptor => ({ ...descriptor, optional: true });
const id = text(1, 100);
const revision = integer(1, 2147483647);

export const schemas = {
  login: { username: text(0, 64, {codePoints:true}), password: text(0, 256, {codePoints:true}) },
  entry: { clientId: text(8, 100), workDate: text(10, 10), projectId: id, start: text(5, 5), end: text(0, 5, { default: null, nullable: true }), breakMinutes: integer(0, 720, { default: 0 }), note: text(0, 2000, { default: '' }), receiptIds: array(20, { default: [], items: id }), status: text(1, 20, { default: 'draft' }), revision: { ...revision, default: null, nullable: true } },
  mapWhatsAppWork: { revision, projectId: id },
  adminEntryCreate: { workerId: id, clientId: text(8,100), workDate: text(10,10), projectId: id, start: text(5,5), end: text(5,5), breakMinutes: integer(0,720), note: text(0,2000) },
  workCorrection: { revision, action:text(4,6), reason:text(0,500,{default:''}), workDate:optional(text(10,10)),projectId:optional(id),start:optional(text(5,5)),end:optional(text(5,5)),breakMinutes:optional(integer(0,720)),note:optional(text(0,2000)) },
  autoImportPrepare: { revision, workerId:id, workerName:text(1,100), projectKey:text(64,64) },
  adminEntryEdit: { revision, workDate: text(10,10), projectId: id, start: text(5,5), end: text(5,5), breakMinutes: integer(0,720), note: text(0,2000) },
  day: { workDate: text(10, 10) },
  snooze: { workDate: text(10, 10), phase: text(1, 10), minutes: integer(1, 120) },
  upload: { imageBase64: text(1, 12000000), mimeType: text(1, 100), fileName: text(0, 200, { default: 'receipt.jpg' }) },
  receipt: { revision, amount: { type: 'number' }, receiptDate: text(10, 10), projectId: id, category: text(1, 100) },
  project: { code: text(1, 80), name: text(1, 200), city: text(0, 100, { default: '' }) },
  user: { username: text(2, 64, {codePoints:true}), name: text(1, 100), password: text(8, 256, {codePoints:true}), role: text(1, 20, { default: 'employee' }), phone: text(0, 30, { default: '' }), projectIds: array(500, { default: [], items: id }), workDays: array(7, { default: [0, 1, 2, 3, 4], items: integer(0, 6) }) },
  userUpdate: { username: optional(text(2, 64, {codePoints:true})), preferredLanguage: optional(text(2, 8)), name: optional(text(1, 100)), password: optional(text(8, 256, {codePoints:true})), role: optional(text(1, 20)), active: optional({ type: 'boolean' }), phone: optional(text(0, 30)), workDays: optional(array(7, { items: integer(0, 6) })), whatsappOptIn: optional({ type: 'boolean' }), whatsappConsentPhone: optional(text(1,30)), projectIds: optional(array(500, { items: id })) },
  assignments: { workerId: id, projectIds: array(500, { items: id }) },
  reminderSchedule: { revision: integer(0,2147483646), useDefault: {type:'boolean'}, start: optional(array(3,{items:text(5,5)})), end: optional(array(3,{items:text(5,5)})),
    timing:optional({type:'object',schema:{advanceStartMinutes:integer(5,240,{nullable:true}),advanceEndMinutes:integer(5,240,{nullable:true}),
      retryMinutes:integer(5,240),ownerAlertMinutes:integer(5,240,{nullable:true}),
      mutedMessages:optional(array(4,{items:text(1,20)}))}}) },
  profile: { whatsappOptIn: optional({ type: 'boolean' }), preferredLanguage: optional(text(2, 8)) },
  leave: { clientId: text(8,100), startDate: text(10,10), endDate: text(10,10), kind: text(2,16), note: text(0,500,{default:''}), revision: {...revision,default:null,nullable:true} },
  signature: { projectId: id, weekStart: text(10,10), previewHash: text(64,64), signerName: text(2,100), imageBase64: text(100,300000), revision: {...revision,default:null,nullable:true} },
  periodSignature: {projectId:id,startDate:text(10,10),endDate:text(10,10),previewHash:text(64,64),signerName:text(2,100),imageBase64:text(100,300000),revision:{...revision,default:null,nullable:true}},
  signatureDelete: {revision},
  leaveDecision: {revision, decision: text(6,10), reason: text(0,500,{default:''})},
  leaveCancel: {revision},
  revision: { revision },
  rejection: { revision, reason: text(1, 500) },
  ack: { entryIds: array(1000, { default: [], items: id }), receiptIds: array(1000, { default: [], items: id }) },
  empty: {},
};

function validField(value, descriptor) {
  if (value === null && descriptor.nullable) return true;
  switch (descriptor.type) {
    case 'string': {
      if(typeof value !== 'string')return false;
      const length=descriptor.codePoints?[...value].length:value.length;
      return length >= descriptor.min && length <= descriptor.max;
    }
    case 'integer': return Number.isSafeInteger(value) && value >= descriptor.min && value <= descriptor.max;
    case 'number': return typeof value === 'number' && Number.isFinite(value);
    case 'boolean': return typeof value === 'boolean';
    case 'object': return !!value && typeof value === 'object' && !Array.isArray(value) &&
      Object.keys(value).every(key=>Object.hasOwn(descriptor.schema,key)) &&
      Object.entries(descriptor.schema).every(([key,field]) =>
        Object.hasOwn(value,key) ? validField(value[key],field) : field.optional===true);
    case 'array': return Array.isArray(value) && value.length <= descriptor.max && (!descriptor.items || value.every(v => validField(v, descriptor.items)));
    default: return false;
  }
}

export function body(input, schema) {
  if (!input || typeof input !== 'object' || Array.isArray(input)) fail(422, 'Eksik veya geçersiz form bilgisi.');
  const result = {}, errors = [];
  for (const key of Object.keys(input)) if (!Object.hasOwn(schema, key)) errors.push(key);
  for (const [key, descriptor] of Object.entries(schema)) {
    if (!Object.hasOwn(input, key) || (input[key] === null && descriptor.optional)) {
      if (Object.hasOwn(descriptor, 'default')) result[key] = structuredClone(descriptor.default);
      else if (!descriptor.optional) errors.push(key);
    } else if (validField(input[key], descriptor)) result[key] = input[key];
    else errors.push(key);
  }
  if (errors.length) fail(422, 'Eksik veya geçersiz bilgi: ' + [...new Set(errors.map(k => labels[k] || 'form alanları'))].slice(0, 4).join(', ') + '.');
  return result;
}

export function validDate(value) {
  if (typeof value !== 'string' || !/^20\d{2}-\d{2}-\d{2}$|^2100-\d{2}-\d{2}$/.test(value)) fail(422, 'Gün YYYY-MM-DD biçiminde geçerli bir tarih olmalı.');
  const parsed = new Date(value + 'T00:00:00.000Z');
  if (!Number.isFinite(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== value) fail(422, 'Gün YYYY-MM-DD biçiminde geçerli bir tarih olmalı.');
  return value;
}
export function minute(value) {
  if (typeof value !== 'string' || !/^\d{2}:\d{2}$/.test(value)) fail(422, 'Saat HH:mm biçiminde olmalı.');
  const [h, m] = value.split(':').map(Number);
  if (h > 23 || m > 59) fail(422, 'Saat geçersiz.');
  return h * 60 + m;
}
export function requirePhone(value) {
  value = value.trim();
  if (value && !/^\+[1-9]\d{7,14}$/.test(value)) fail(422, 'Telefon ülke koduyla +32… veya +31… biçiminde olmalı.');
  return value;
}
export function requireDays(value) {
  if (value.some(x => !Number.isInteger(x) || x < 0 || x > 6) || value.length !== new Set(value).size) fail(422, 'Çalışma günleri 0 (Pazartesi) ile 6 (Pazar) arasında farklı sayılar olmalı.');
  return JSON.stringify([...value].sort());
}
export function nonBlank(value) {
  const trimmed = value.trim();
  if (!trimmed) fail(422, 'Gerekli alan yalnızca boşluk içeremez.');
  return trimmed;
}
export function amountCents(value) {
  // Decode decimal digits, never round away a third decimal from user input.
  if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0 || value > 1000000 || !/^\d+(?:\.\d{1,2})?$/.test(String(value))) fail(422, 'Tutar pozitif ve en fazla iki ondalık basamaklı olmalı.');
  const [whole, fraction = ''] = String(value).split('.');
  return Number(whole) * 100 + Number(fraction.padEnd(2, '0'));
}
export function boolQuery(value, fallback = false) {
  if (value === undefined) return fallback;
  if (['true', '1'].includes(value)) return true;
  if (['false', '0'].includes(value)) return false;
  fail(422, 'Sorgu seçeneği geçersiz.');
}
export function todayAmsterdam(instant = new Date()) {
  const parts = Object.fromEntries(new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Amsterdam', year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(instant).map(x => [x.type, x.value]));
  return `${parts.year}-${parts.month}-${parts.day}`;
}

function jsonDays(value) { return typeof value === 'string' ? JSON.parse(value) : value; }
export async function userJson(c, u) {
  return { id: u.id, username: u.username, name: u.name, role: u.role, active: !!u.active, preferredLanguage: u.preferred_language || 'tr', phone: u.phone, whatsappOptIn: !!u.whatsapp_opt_in, workDays: jsonDays(u.work_days), projectIds: (await c.query('SELECT project_id FROM assignments WHERE user_id=? ORDER BY project_id', [u.id])).map(r => r.project_id) };
}
// System transfer reservation, not human approval.
export function automaticImport(row) {
  return ['approved','imported'].includes(row.status)&&row.approved_by==null&&!!row.approved_at;
}
export async function entryJson(c, row) {
  const user = await c.one('SELECT name FROM users WHERE id=?', [row.user_id]);
  const project = await c.one('SELECT * FROM projects WHERE id=?', [row.project_id]);
  return { id: row.id, clientId: row.client_id, workerId: row.user_id, workerName: user.name, workDate: row.work_date, projectId: row.project_id, projectCode: project.code, projectName: project.name, projectCity: project.city, start: row.start, end: row.end, breakMinutes: row.break_minutes, note: row.note, status: row.status, automaticImport: automaticImport(row), revision: row.revision, rejectionReason: row.rejection_reason, createdAt: row.created_at, updatedAt: row.updated_at, approvedAt: row.approved_at, importedAt: row.imported_at, receiptIds: (await c.query('SELECT receipt_id FROM entry_receipts WHERE entry_id=? ORDER BY receipt_id', [row.id])).map(r => r.receipt_id) };
}
export async function receiptJson(c, row) {
  const user = await c.one('SELECT name FROM users WHERE id=?', [row.user_id]);
  const project = row.project_id ? await c.one('SELECT * FROM projects WHERE id=?', [row.project_id]) : null;
  // Classification is evidence, not permission to overwrite saved/manual fields.
  const evidence = parseReceipt(row.ocr_text || '');
  const bank = !!evidence.bankTransaction;
  return { id: row.id, workerId: row.user_id, workerName: user.name, amount: row.amount_cents === null ? null : row.amount_cents / 100, receiptDate: row.receipt_date, projectId: row.project_id, projectCode: project?.code || '', projectName: project?.name || '', projectCity: project?.city || '', category: row.category, ocrText: row.ocr_text, needsReview: !!row.needs_review, confirmed: !!row.confirmed, bankTransaction: bank, bankPending: !!evidence.bankPending, bankIncoming: !!evidence.bankIncoming, warnings: bank ? (evidence.warnings || []) : [], status: row.status, revision: row.revision, mimeType: row.mime_type, createdAt: row.created_at, updatedAt: row.updated_at };
}
export async function employeeProjectAllowed(c,workerId,projectId) {
  const grant=await c.one("SELECT 1 FROM assignments a LEFT JOIN apk_project_links granted ON granted.project_id=a.project_id LEFT JOIN apk_project_links target ON target.project_id=? WHERE a.user_id=? AND (a.project_id=? OR (granted.customer_name<>'' AND BINARY granted.customer_name=BINARY target.customer_name)) LIMIT 1",[projectId,workerId,projectId]);
  return !!grant;
}
export async function allowedProject(c, user, projectId, workerId = user.id) {
  const project = await c.one('SELECT * FROM projects WHERE id=? AND active=1', [projectId]);
  if (!project) fail(422, 'Proje bulunamadı.');
  // Existing assignment anchors grant the exact customer, including future APK projects.
  // No automatic inference from the employee's name or recent history.
  if(user.role!=='admin'&&!await employeeProjectAllowed(c,workerId,projectId))fail(403,'Bu müşteri veya proje hesabınıza tanımlı değil.');
  return project;
}
export async function owned(c, table, id, user) {
  if (!['entries', 'receipts'].includes(table)) throw new Error('Invalid internal table');
  const row = await c.one(`SELECT * FROM ${table} WHERE id=?`, [id]);
  if (!row || (row.user_id !== user.id && user.role !== 'admin')) fail(404, 'Kayıt bulunamadı.');
  return row;
}
export async function assign(c, userId, projectIds) {
  const unique = [...new Set(projectIds)];
  for (const pid of unique) if (!await c.one('SELECT 1 FROM projects WHERE id=? AND active=1', [pid])) fail(422, 'Atanacak proje bulunamadı.');
  await c.execute('DELETE FROM assignments WHERE user_id=?', [userId]);
  for (const pid of unique) await c.execute('INSERT INTO assignments(user_id,project_id) VALUES(?,?)', [userId, pid]);
}
export async function mapRows(c, sql, args, convert) {
  const rows = await c.query(sql, args);
  const result = [];
  for (const row of rows) result.push(await convert(c, row));
  return result;
}
