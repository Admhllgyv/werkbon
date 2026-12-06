/** Finite, idempotent reminder jobs. Nothing schedules a timer in the web process. */
import { newId, nowIso } from './auth.mjs';
import { sendWhatsApp, reconcileReceivedStatuses, reminderTemplate } from './whatsapp.mjs';
import { performance } from 'node:perf_hooks';
import { DEFAULT_REMINDER_SCHEDULE, normalizeReminderSchedule, clockMinutes, inSendingWindow } from './reminder-schedule.mjs';
import { effectiveReminderSchedule } from './reminder-settings.mjs';

export const ZONE = 'Europe/Amsterdam';
export const PHASES = DEFAULT_REMINDER_SCHEDULE;
const ACTIVE = "('pending','waiting_setup','no_consent')";
const CANCELLABLE = "('pending','waiting_setup','no_consent','alert')";
const formatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: ZONE, year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
});

export function instantDate(value = new Date()) {
  if (!(value instanceof Date) && (typeof value !== 'string' || !/(?:Z|[+-]\d{2}:\d{2})$/i.test(value))) {
    throw new TypeError('Zaman damgası zaman dilimi içermeli.');
  }
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) throw new TypeError('Zaman damgası geçersiz.');
  return date;
}

export function localParts(value) {
  const parts = Object.fromEntries(formatter.formatToParts(instantDate(value)).filter(p => p.type !== 'literal').map(p => [p.type, p.value]));
  return { day: `${parts.year}-${parts.month}-${parts.day}`, hour: Number(parts.hour), minute: Number(parts.minute), second: Number(parts.second) };
}

function validDay(day) {
  if (typeof day !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(day)) throw new TypeError('İş günü geçersiz.');
  const parsed = new Date(`${day}T00:00:00Z`);
  if (!Number.isFinite(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== day) throw new TypeError('İş günü geçersiz.');
  return parsed;
}

/** Supported reminder times never fall in the DST missing/duplicate hour. */
export function localTime(day, hour, minute = 0) {
  const date = validDay(day);
  if (!Number.isInteger(hour) || hour < 0 || hour > 23 || !Number.isInteger(minute) || minute < 0 || minute > 59) throw new TypeError('Saat geçersiz.');
  const target = Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate(), hour, minute);
  let guess = new Date(target);
  for (let i = 0; i < 3; i++) {
    const parts = localParts(guess);
    const actual = new Date(`${parts.day}T${String(parts.hour).padStart(2, '0')}:${String(parts.minute).padStart(2, '0')}:${String(parts.second).padStart(2, '0')}Z`).getTime();
    guess = new Date(guess.getTime() + target - actual);
  }
  const actual = localParts(guess);
  if (actual.day !== day || actual.hour !== hour || actual.minute !== minute) throw new TypeError('Bu yerel saat bulunamadı.');
  return guess;
}

function requirePhase(phase) {
  if (!Object.hasOwn(PHASES, phase)) throw new TypeError('Hatırlatma türü geçersiz.');
}

function workDays(user) {
  try {
    const days = typeof user.work_days === 'string' ? JSON.parse(user.work_days) : user.work_days;
    return Array.isArray(days) ? days.filter(x => Number.isInteger(x) && x >= 0 && x <= 6) : [];
  } catch { return []; }
}

export async function phaseMissing(c, user, day, phase, instant) {
  requirePhase(phase);
  const weekday = (validDay(day).getUTCDay() + 6) % 7;
  if (!user || !Number(user.active) || !workDays(user).includes(weekday)) return false;
  if (await c.one('SELECT 1 AS found FROM absences WHERE user_id=? AND work_date=?', [user.id, day])) return false;
  if (await c.one("SELECT 1 AS found FROM leave_requests WHERE user_id=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1", [user.id,day,day])) return false;
  const snooze = await c.one('SELECT until_at FROM snoozes WHERE user_id=? AND work_date=? AND phase=?', [user.id, day, phase]);
  if (snooze && instantDate(snooze.until_at) > instantDate(instant)) return false;
  const entries = await c.query('SELECT `start`,`end` FROM entries WHERE user_id=? AND work_date=? AND status<>? UNION ALL SELECT `start`,`end` FROM apk_work WHERE user_id=? AND work_date=? UNION ALL SELECT `start`,`end` FROM whatsapp_work_requests WHERE user_id=? AND work_date=? AND status IN (?,?)', [user.id, day,'cancelled',user.id,day,user.id,day,'open','submitted']);
  if (phase === 'start') return !entries.some(row => row.start);
  return entries.length === 0 || entries.some(row => !row.end);
}

function scheduledLocalTime(day, clock) {
  const minutes = clockMinutes(clock);
  return localTime(day, Math.floor(minutes / 60), minutes % 60);
}

export function currentStage(day, phase, instant, base = null, schedule = DEFAULT_REMINDER_SCHEDULE) {
  requirePhase(phase);
  const times = normalizeReminderSchedule(schedule)[phase];
  // Explicit snooze starts a fresh 30-minute retry cycle; the normal
  // workday has three independently specified times.
  const due = base
    ? [0, 30, 60].map(offset => new Date(instantDate(base).getTime() + offset * 60_000))
    : times.map(clock => scheduledLocalTime(day, clock));
  const now = instantDate(instant);
  for (let index = due.length - 1; index >= 0; index--) {
    if (now >= due[index]) return { stage: index + 1, dueAt: due[index].toISOString() };
  }
  return null;
}

export async function scheduleFor(c, userId, day, phase, instant) {
  const row = await c.one('SELECT until_at FROM snoozes WHERE user_id=? AND work_date=? AND phase=?', [userId, day, phase]);
  requirePhase(phase);
  const schedule = await effectiveReminderSchedule(c,userId,day);
  const normal = scheduledLocalTime(day, schedule[phase][0]);
  const base = row && instantDate(row.until_at) > normal ? instantDate(row.until_at) : null;
  return { current: currentStage(day, phase, instant, base, schedule), cycle: base ? row.until_at : 'initial' };
}

async function lock(c) {
  await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
}

/** Use inside the caller's mutation transaction, after acquiring the domain lock. */
export async function cancelObsolete(c, userId, day, instant = new Date()) {
  const user = await c.one('SELECT * FROM users WHERE id=?', [userId]);
  const time = instantDate(instant);
  for (const phase of Object.keys(PHASES)) {
    if (!await phaseMissing(c, user, day, phase, time)) {
      await c.execute(`UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE user_id=? AND work_date=? AND phase=? AND status IN ${CANCELLABLE}`, [time.toISOString(), userId, day, phase]);
    }
  }
}

export async function plan(db, instant = new Date()) {
  const time = instantDate(instant);
  const parts = localParts(time);
  const { day } = parts;
  const stamp = time.toISOString();
  return db.transaction(async c => {
    await lock(c);
    // Abandoned in-flight requests require review even outside the sending window.
    await c.execute("UPDATE reminders SET status='uncertain',detail='Kesilen gönderimin durumu doğrulanmalı.',updated_at=? WHERE status='dispatching' AND updated_at<?", [stamp, new Date(time.getTime() - 120_000).toISOString()]);
    await c.execute(`UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE work_date<? AND status IN ${ACTIVE}`, [stamp, day]);
    if (!inSendingWindow(parts)) {
      await c.execute(`UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE work_date=? AND status IN ${ACTIVE}`, [stamp, day]);
      return;
    }
    const users = await c.query('SELECT * FROM users WHERE active=1');
    for (const user of users) {
      for (const phase of Object.keys(PHASES)) {
        const { current, cycle } = await scheduleFor(c, user.id, day, phase, time);
        if (!await phaseMissing(c, user, day, phase, time)) {
          await c.execute(`UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE user_id=? AND work_date=? AND phase=? AND status IN ${CANCELLABLE}`, [stamp, user.id, day, phase]);
          continue;
        }
        if (!current) continue;
        await c.execute(`UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE user_id=? AND work_date=? AND phase=? AND (stage<? OR cycle!=?) AND status IN ${ACTIVE}`, [stamp, user.id, day, phase, current.stage, cycle]);
        await c.execute(`INSERT IGNORE INTO reminders(id,user_id,work_date,phase,stage,due_at,cycle,status,detail,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)`, [newId(), user.id, day, phase, current.stage, current.dueAt, cycle, current.stage === 3 ? 'alert' : 'pending', '', stamp, stamp]);
      }
    }
  });
}

export function reminderJson(row) {
  return {
    id: row.id, workerId: row.user_id, workerName: row.name, phone: row.phone,
    workDate: row.work_date, phase: row.phase, stage: row.stage, dueAt: row.due_at,
    status: row.status, resolved: Boolean(Number(row.resolved)), detail: row.detail, messageId: row.message_id,
    message: row.status === 'failed' ? 'WhatsApp mesajı teslim edilemedi; gönderimi kontrol edin.'
      : row.status === 'uncertain' ? 'WhatsApp gönderim sonucu belirsiz; durumu kontrol edin.'
      : row.phase === 'start' ? 'Başlangıç saati eksik.' : 'Bitiş saati eksik.',
  };
}

export async function listReminders(c) {
  const rows = await c.query('SELECT r.*,u.name,u.phone FROM reminders r JOIN users u ON u.id=r.user_id ORDER BY r.work_date DESC,r.due_at DESC LIMIT 300');
  const reminders = rows.map(reminderJson);
  return { reminders, alerts: reminders.filter(r => !r.resolved && ['alert', 'uncertain', 'failed'].includes(r.status)) };
}

function deliveryLimit(value) {
  if (!Number.isInteger(value) || value < 1 || value > 20) throw new TypeError('Tek çalıştırmada en fazla 20 hatırlatma işlenebilir.');
  return value;
}

function durationLimit(value) {
  if (!Number.isInteger(value) || value < 1 || value > 300_000) throw new TypeError('Hatırlatma çalışma süresi 1–300000 milisaniye arasında olmalı.');
  return value;
}

export async function deliver(db, { instant, sender, maxDeliveries = 20, maxDurationMs = 90_000 } = {}) {
  deliveryLimit(maxDeliveries);
  const deadline = performance.now() + durationLimit(maxDurationMs);
  const clock = instant === undefined ? () => new Date() : () => instantDate(instant);
  const start = clock();
  const local = localParts(start);
  const result = { examined: 0, accepted: 0, uncertain: 0, budgetExceeded: false };
  if (!inSendingWindow(local)) return result;
  const ids = await db.query(`SELECT id FROM reminders WHERE work_date=? AND stage<3 AND status IN ${ACTIVE} ORDER BY due_at,id LIMIT ?`, [local.day, maxDeliveries]);
  for (const item of ids) {
    if (performance.now() >= deadline) { result.budgetExceeded = true; break; }
    const time = clock();
    const parts = localParts(time);
    const { day } = parts;
    if (day !== local.day || !inSendingWindow(parts)) break;
    result.examined++;
    const claimed = await db.transaction(async c => {
      await lock(c);
      const row = await c.one('SELECT * FROM reminders WHERE id=?', [item.id]);
      if (!row || !['pending', 'waiting_setup', 'no_consent'].includes(row.status)) return null;
      const user = await c.one('SELECT * FROM users WHERE id=?', [row.user_id]);
      const { current, cycle } = await scheduleFor(c, row.user_id, day, row.phase, time);
      if (!await phaseMissing(c, user, day, row.phase, time) || !current || Number(row.stage) !== current.stage || row.cycle !== cycle) {
        await c.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE id=?", [time.toISOString(), item.id]);
        return null;
      }
      if (!user.phone || !Number(user.whatsapp_opt_in)) {
        await c.execute("UPDATE reminders SET status='no_consent',detail='Telefon ve çalışan bildirim tercihi gerekli.',updated_at=? WHERE id=?", [time.toISOString(), item.id]);
        return null;
      }
      if (!sender && !db.config.whatsappReady) {
        await c.execute("UPDATE reminders SET status='waiting_setup',detail='WhatsApp bağlı değil; mesaj gönderilmedi.',updated_at=? WHERE id=?", [time.toISOString(), item.id]);
        return null;
      }
      if (!sender && !reminderTemplate(db.config,user)) {
        await c.execute("UPDATE reminders SET status='waiting_setup',detail='Çalışanın dilinde onaylı şablon tanımlanmamış; mesaj gönderilmedi.',updated_at=? WHERE id=?",[time.toISOString(),item.id]);
        return null;
      }
      const change = await c.execute(`UPDATE reminders SET status='dispatching',detail='',updated_at=? WHERE id=? AND status IN ${ACTIVE}`, [time.toISOString(), item.id]);
      return change.affectedRows ? { row, user } : null;
    });
    if (!claimed) continue;
    try {
      // Re-read consent, assignments to work days, time window and answers immediately before network I/O.
      const fresh = await db.transaction(async c => {
        await lock(c);
        const timeNow = clock();
        const parts = localParts(timeNow);
        const user = await c.one('SELECT * FROM users WHERE id=?', [claimed.row.user_id]);
        const { current, cycle } = await scheduleFor(c, claimed.row.user_id, day, claimed.row.phase, timeNow);
        if (parts.day !== day || !inSendingWindow(parts) || !await phaseMissing(c, user, day, claimed.row.phase, timeNow)
          || !user?.phone || !Number(user?.whatsapp_opt_in) || !current || current.stage !== Number(claimed.row.stage) || cycle !== claimed.row.cycle) {
          await c.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE id=? AND status='dispatching'", [timeNow.toISOString(), item.id]);
          return null;
        }
        if(!sender && !reminderTemplate(db.config,user)){
          await c.execute("UPDATE reminders SET status='waiting_setup',detail='Çalışanın dilinde onaylı şablon gerekli.',updated_at=? WHERE id=? AND status='dispatching'",[timeNow.toISOString(),item.id]);
          return null;
        }
        const row = await c.one('SELECT status FROM reminders WHERE id=?', [item.id]);
        return row?.status === 'dispatching' ? user : null;
      });
      if (!fresh) continue;
      if (performance.now() >= deadline) {
        // No network call has been made for this claim, so leaving it pending is safe.
        await db.transaction(async c => {
          await lock(c);
          await c.execute("UPDATE reminders SET status='pending',updated_at=? WHERE id=? AND status='dispatching'", [nowIso(), item.id]);
        });
        result.budgetExceeded = true;
        break;
      }
      const messageId = await (sender ?? ((user, phase) => sendWhatsApp(db.config, user, phase)))(fresh, claimed.row.phase);
      if (typeof messageId !== 'string' || !messageId || messageId.length > 255) throw new Error('Gönderim kimliği doğrulanamadı.');
      await db.transaction(async c => {
        await lock(c);
        await c.execute("UPDATE reminders SET status='accepted',message_id=?,detail='Sağlayıcı isteği aldı; teslim ayrıca izlenir.',updated_at=? WHERE id=? AND status='dispatching'", [messageId, nowIso(), item.id]);
        // Meta may have called the webhook before its HTTP response reached this process.
        // Bind and reconcile in the same commit, so early delivery evidence is not discarded.
        await reconcileReceivedStatuses(c, messageId);
      });
      result.accepted++;
    } catch {
      // A timeout may already have reached Meta. Never resend an ambiguous claim automatically.
      await db.transaction(async c => {
        await lock(c);
        await c.execute("UPDATE reminders SET status='uncertain',detail='Gönderim sonucu doğrulanamadı; otomatik tekrar yapılmadı.',updated_at=? WHERE id=? AND status='dispatching'", [nowIso(), item.id]);
      });
      result.uncertain++;
    }
  }
  return result;
}

export async function tick(db, options = {}) {
  const budget = durationLimit(options.maxDurationMs ?? 90_000);
  deliveryLimit(options.maxDeliveries ?? 20);
  const began = performance.now();
  await plan(db, options.instant ?? new Date());
  const remaining = Math.floor(budget - (performance.now() - began));
  if (remaining <= 0) return { examined: 0, accepted: 0, uncertain: 0, budgetExceeded: true };
  return deliver(db, { ...options, maxDurationMs: remaining });
}
