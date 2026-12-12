import {fail} from './api-support.mjs';
import {LEAVE_NOTIFICATION_EVENTS, LEAVE_REQUEST_NOTIFICATION, WEEKLY_MISSING_NOTIFICATION, CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION, MANAGER_MISSING_NOTIFICATION} from './schema.mjs';

const COMPANY = 'company';
const WORK_EVENTS = ['work_approved', 'work_returned', 'work_cancelled', 'work_received'];
const EMPLOYEE_EVENTS = [...WORK_EVENTS, 'signature_missing', 'leave_decision', WEEKLY_MISSING_NOTIFICATION];
const MANAGER_EVENTS = [LEAVE_REQUEST_NOTIFICATION, CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION, MANAGER_MISSING_NOTIFICATION];
const COMPANY_EVENTS = [...EMPLOYEE_EVENTS, 'bestelling_received', ...MANAGER_EVENTS];
const scopes = scope => scope === COMPANY ? COMPANY_EVENTS : EMPLOYEE_EVENTS;
const validScope = scope => scope === COMPANY || /^[a-f0-9]{32}$/.test(scope);
const stored = (c, scope) => c.one('SELECT * FROM whatsapp_event_settings WHERE scope_id=?', [scope]);
const disabled = row => row ? JSON.parse(row.disabled_json) : [];

export const whatsAppEventSettingsSchema = {
  revision: {type: 'integer', min: 0, max: 2147483646},
  disabled: {type: 'array', max: COMPANY_EVENTS.length, items: {type: 'string', min: 1, max: 32}},
};

function validEvents(scope, events) {
  return Array.isArray(events) && new Set(events).size === events.length &&
    events.every(event => scopes(scope).includes(event));
}

export function validateWhatsAppEventSettings(row) {
  if (!validScope(row.scope_id) || !validEvents(row.scope_id, disabled(row)) ||
      !Number.isInteger(row.revision) || row.revision < 1 || row.revision > 2147483647 ||
      !timestamp(row.updated_at) ||
      (row.bestelling_from !== null && (row.scope_id !== COMPANY || !timestamp(row.bestelling_from)))) {
    throw new TypeError('WhatsApp bildirim ayarı geçersiz.');
  }
}
function timestamp(value) {
  return typeof value === 'string' && Number.isFinite(Date.parse(value)) &&
    new Date(value).toISOString() === value;
}

async function assertScope(c, scope) {
  if (!validScope(scope) || (scope !== COMPANY &&
      !await c.one("SELECT u.id FROM users u WHERE u.id=? AND (u.role='employee' OR EXISTS (SELECT 1 FROM apk_worker_links l WHERE l.user_id=u.id))", [scope]))) {
    fail(404, 'Çalışan hesabı bulunamadı.');
  }
}

export async function allowedWhatsAppEvent(c, event, userId = COMPANY) {
  const rows = await c.query('SELECT * FROM whatsapp_event_settings WHERE scope_id IN (?,?)', [COMPANY, userId]);
  return rows.every(row => !disabled(row).includes(event));
}

export async function bestellingAlertFrom(c, configuredFrom) {
  const row = await stored(c, COMPANY);
  if (disabled(row).includes('bestelling_received')) return null;
  return row?.bestelling_from > configuredFrom ? row.bestelling_from : configuredFrom;
}

export async function readWhatsAppEventSettings(c, scope) {
  await assertScope(c, scope);
  const rows = await c.query('SELECT * FROM whatsapp_event_settings WHERE scope_id IN (?,?)', [COMPANY, scope]);
  const row = rows.find(row => row.scope_id === scope), own = disabled(row);
  const company = disabled(rows.find(row => row.scope_id === COMPANY));
  return {scopeId: scope, revision: row?.revision ?? 0, events: scopes(scope).map(event => (
    {key: event, enabled: !own.includes(event), companyEnabled: !company.includes(event)}
  ))};
}

async function cancelQueued(c, scope, events, stamp) {
  const workerFilter = scope === COMPANY ? '' : ' AND user_id=?';
  const workerArgs = scope === COMPANY ? [] : [scope];
  const states = "status IN ('pending','waiting_setup')";
  for (const event of events) {
    if (WORK_EVENTS.includes(event)) {
      await c.execute(`UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE ${states} AND event=?${workerFilter}`,
        [stamp, event.slice('work_'.length), ...workerArgs]);
    } else if (event === 'leave_decision') {
      await c.execute(`UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE ${states} AND event IN (?,?)${workerFilter}`,
        [stamp, ...LEAVE_NOTIFICATION_EVENTS, ...workerArgs]);
    } else if (event === WEEKLY_MISSING_NOTIFICATION) {
      await c.execute(`UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE ${states} AND event=?${workerFilter}`,
        [stamp, event, ...workerArgs]);
    } else if (MANAGER_EVENTS.includes(event)) {
      await c.execute(`UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE ${states} AND event=?`, [stamp, event]);
    } else if (event === 'signature_missing') {
      await c.execute(`UPDATE signature_reminders SET status='cancelled',updated_at=? WHERE ${states}${workerFilter}`, [stamp, ...workerArgs]);
    } else if (event === 'bestelling_received') {
      await c.execute("UPDATE bestelling_mail_alerts SET status='cancelled',updated_at=? WHERE status='pending'", [stamp]);
    }
  }
}

// Called only inside the same domain lock as planning and send claims.
export async function saveWhatsAppEventSettings(c, db, admin, scope, payload, stamp) {
  await assertScope(c, scope);
  if (!validEvents(scope, payload.disabled)) fail(422, 'Bildirim seçimi geçersiz.');
  const row = await stored(c, scope), revision = row?.revision ?? 0;
  if (revision !== payload.revision) fail(409, 'Bildirim ayarları değişti. Listeyi yenileyin.');
  const before = disabled(row);
  const after = scopes(scope).filter(event => payload.disabled.includes(event));
  if (JSON.stringify(before) !== JSON.stringify(after)) {
    const bestellingFrom = before.includes('bestelling_received') && !after.includes('bestelling_received')
      ? stamp : row?.bestelling_from ?? null;
    await c.execute(`INSERT INTO whatsapp_event_settings(scope_id,disabled_json,bestelling_from,revision,updated_at) VALUES(?,?,?,?,?)
      ON DUPLICATE KEY UPDATE disabled_json=VALUES(disabled_json),bestelling_from=VALUES(bestelling_from),
      revision=VALUES(revision),updated_at=VALUES(updated_at)`,
      [scope, JSON.stringify(after), bestellingFrom, revision + 1, stamp]);
    await cancelQueued(c, scope, after.filter(event => !before.includes(event)), stamp);
    await db.audit(c, admin.id, 'whatsapp_event_settings_saved', scope, {revision: revision + 1, disabled: after});
  }
  return readWhatsAppEventSettings(c, scope);
}
