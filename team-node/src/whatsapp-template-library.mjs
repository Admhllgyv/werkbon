import {fail} from './api-support.mjs';
import {reminderTemplate} from './whatsapp.mjs';
import {workflowTemplate,workReceivedTemplate,weeklyMissingTemplate,leaveDecisionTemplate,leaveRequestTemplate,correctionRequestTemplate,signatureReceivedTemplate,managerWorkTemplate,managerMissingTemplate,managerSummaryTemplate} from './workflow-notifications.mjs';
import {signatureTemplate} from './signature-reminders.mjs';
import {bestellingTemplate} from './bestelling-alerts.mjs';

const locales = ['tr', 'nl', 'ro', 'en', 'fr', 'de', 'bg'];
const variables = {
  reminder: ['isim', 'mesaj', 'portal'],
  workflow: ['kayit', 'durum', 'portal'],
  workReceived: ['tarih', 'portal'],
  weeklyMissing: ['tarih', 'portal'],
  leave: ['tarih', 'durum', 'portal'],
  leaveRequest: ['mesaj', 'portal'],
  correctionRequest: ['mesaj', 'portal'],
  signatureReceived: ['mesaj', 'portal'],
  managerWork: ['mesaj', 'portal'],
  managerMissing: ['mesaj', 'portal'],
  managerDaily: ['tarih', 'portal'],
  managerWeekly: ['tarih', 'portal'],
  signature: ['proje', 'tarih', 'portal'],
  bestelling: ['musteri', 'tarih'],
};
const kinds = {
  start_advance: 'reminder', start_question: 'reminder', start_retry: 'reminder',
  end_advance: 'reminder', end_question: 'reminder', end_retry: 'reminder',
  work_approved: 'workflow', work_returned: 'workflow', work_cancelled: 'workflow',
  work_received: 'workReceived',
  weekly_missing: 'weeklyMissing',
  signature_missing: 'signature', bestelling_received: 'bestelling',
  leave_decision: 'leave',
  leave_requested: 'leaveRequest',
  correction_req: 'correctionRequest',
  signature_added: 'signatureReceived',
  work_submitted: 'managerWork',
  missing_work: 'managerMissing',
  manager_daily: 'managerDaily',
  manager_weekly: 'managerWeekly',
};
const configuredTemplates = {
  reminder: reminderTemplate, workflow: workflowTemplate, workReceived: workReceivedTemplate, weeklyMissing: weeklyMissingTemplate,
  leave: leaveDecisionTemplate, leaveRequest: leaveRequestTemplate, correctionRequest: correctionRequestTemplate,
  signatureReceived: signatureReceivedTemplate, managerWork: managerWorkTemplate, managerMissing: managerMissingTemplate,
  managerDaily: (config,user)=>managerSummaryTemplate(config,user,'daily'),
  managerWeekly: (config,user)=>managerSummaryTemplate(config,user,'weekly'),
  signature: signatureTemplate, bestelling: (config, user) => bestellingTemplate(config, user.preferred_language),
};
const samples = {
  isim: 'ADM', mesaj: '07:00', portal: 'https://example.invalid',
  kayit: '2026-12-07 · TEST-01', durum: '✓', proje: 'TEST-01',
  tarih: '2026-12-07', musteri: 'TEST',
};
const identifier = key => Object.hasOwn(kinds, key);
const variablePattern = /(?<![\p{L}\p{N}_.+-])@([\p{L}\p{N}_]+)/gu;
const validDraft = (kind, message, state) =>
  typeof message === 'string' && message === message.trim() && message.length <= 1024 &&
  !/[\x00-\x09\x0b-\x1f\x7f]/.test(message) &&
  ['draft', 'pending_review'].includes(state) && (message.length > 0 || state === 'draft') &&
  [...message.matchAll(variablePattern)].every(match => variables[kinds[kind]].includes(match[1]));

export const templateDraftSchema = {
  revision: {type: 'integer', min: 0, max: 2147483646},
  message: {type: 'string', min: 0, max: 1024},
  state: {type: 'string', min: 5, max: 14},
};

export function validateTemplateDraft(row) {
  if (!identifier(row.kind) || !locales.includes(row.locale) ||
      !Number.isInteger(row.revision) || row.revision < 1 || row.revision > 2147483647 ||
      !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/.test(row.updated_at) ||
      !Number.isFinite(Date.parse(row.updated_at)) || !validDraft(row.kind, row.message, row.state)) {
    throw new TypeError('WhatsApp şablon taslağı geçersiz.');
  }
}

export async function listTemplateDrafts(c, config, locale) {
  if (!locales.includes(locale)) fail(404, 'Şablon dili bulunamadı.');
  const rows = await c.query('SELECT * FROM whatsapp_template_drafts WHERE locale=?', [locale]);
  const byKind = new Map(rows.map(row => [row.kind, row]));
  const configured = Object.fromEntries(Object.entries(configuredTemplates).map(([group, get]) =>
    [group, get(config, {preferred_language: locale})]));
  return {locale, templates: Object.entries(kinds).map(([kind, group]) => {
    const row = byKind.get(kind), template = configured[group];
    return {
      kind, revision: row?.revision ?? 0, message: row?.message ?? '', state: row?.state ?? 'draft',
      variables: Object.fromEntries(variables[group].map(name => [name, samples[name]])),
      configured: template ? {name: template.name, language: template.language} : null,
    };
  })};
}

export async function saveTemplateDraft(c, db, admin, kind, locale, payload, stamp) {
  if (!identifier(kind) || !locales.includes(locale)) fail(404, 'Şablon bulunamadı.');
  const message = payload.message.replace(/\r\n/g, '\n').trim();
  if (!validDraft(kind, message, payload.state)) fail(422, 'Metni, onay durumunu ve kullanılabilir alanları kontrol edin.');
  const current = await c.one('SELECT revision FROM whatsapp_template_drafts WHERE kind=? AND locale=?', [kind, locale]);
  if ((current?.revision ?? 0) !== payload.revision) fail(409, 'Şablon değişti. Listeyi yenileyin.');
  const revision = payload.revision + 1;
  await c.execute(`INSERT INTO whatsapp_template_drafts(kind,locale,message,state,revision,updated_at) VALUES(?,?,?,?,?,?)
    ON DUPLICATE KEY UPDATE message=VALUES(message),state=VALUES(state),revision=VALUES(revision),updated_at=VALUES(updated_at)`,
    [kind, locale, message, payload.state, revision, stamp]);
  await db.audit(c, admin.id, 'whatsapp_template_draft_saved', kind, {locale, revision, state: payload.state});
}
