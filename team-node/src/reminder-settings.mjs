/** Persistent, revision-checked schedules. Edits take effect next local day so a
 * same-day edit cannot replay or prematurely cancel an already planned stage. */
import { DEFAULT_REMINDER_TIMING, DEFAULT_SHIFT, nextDay, normalizeReminderSchedule, normalizeReminderTiming, timingPreview } from './reminder-schedule.mjs';
import {readWorkerDefaults} from './worker-defaults.mjs';
import {windowForPreviews} from './whatsapp-window.mjs';

export const DEFAULT_SCOPE = 'default';
export function parseStoredSchedule(value) {
  if (value === null || value === undefined) return null;
  if (typeof value !== 'string') throw new TypeError('Kayıtlı hatırlatma düzeni geçersiz.');
  const parsed=JSON.parse(value);
  if(parsed?.timing===undefined)return normalizeReminderSchedule(parsed);
  if(Object.keys(parsed).length!==1)throw new TypeError('Kayıtlı hatırlatma düzeni geçersiz.');
  return {timing:normalizeReminderTiming(parsed.timing)};
}
function configured(row) { return parseStoredSchedule(row?.schedule_json); }
function effective(row, day) {
  return parseStoredSchedule(row && day < row.effective_from ? row.previous_json : row?.schedule_json);
}
export function validateScheduleRow(row) {
  if (row.scope_id !== DEFAULT_SCOPE && !/^[a-f0-9]{32}$/.test(row.scope_id)) throw new TypeError('Hatırlatma sahibi geçersiz.');
  nextDay(row.effective_from);
  if (!Number.isSafeInteger(row.revision) || row.revision < 1 || row.revision > 2147483647) throw new TypeError('Hatırlatma sürümü geçersiz.');
  for (const field of ['previous_json','schedule_json']) {
    if (row[field] !== null && typeof row[field] !== 'string') throw new TypeError('Hatırlatma verisi geçersiz.');
    parseStoredSchedule(row[field]);
  }
}
export async function effectiveReminderSchedule(c, userId, day) {
  const rows = await c.query('SELECT * FROM reminder_schedules WHERE scope_id IN (?,?)', [DEFAULT_SCOPE,userId]);
  const standard = rows.find(row=>row.scope_id===DEFAULT_SCOPE);
  const own = userId===DEFAULT_SCOPE ? null : rows.find(row=>row.scope_id===userId);
  return effective(own,day) ?? effective(standard,day) ?? {timing:DEFAULT_REMINDER_TIMING};
}
export function reminderScheduleView(schedule, shift=DEFAULT_SHIFT,window) {
  return schedule.timing?{schedule:normalizeReminderSchedule(),timing:schedule.timing,preview:timingPreview(shift,schedule.timing,window)}
    :{schedule,timing:null,preview:null};
}
export async function listScheduleSettings(c, day) {
  const window=await windowForPreviews(c,day);
  const rows = await c.query('SELECT * FROM reminder_schedules');
  const users = await c.query('SELECT id,name,role,active FROM users ORDER BY name,id');
  const byScope = new Map(rows.map(row=>[row.scope_id,row]));
  const standard = byScope.get(DEFAULT_SCOPE);
  const defaultSchedule = configured(standard) ?? {timing:DEFAULT_REMINDER_TIMING};
  const effectiveDefault = effective(standard,day) ?? {timing:DEFAULT_REMINDER_TIMING};
  const view = (row, scopeId, shift) => {
    const planned=reminderScheduleView(configured(row) ?? defaultSchedule,shift,window.planned);
    const running=reminderScheduleView(effective(row,day) ?? effectiveDefault,shift,window.current);
    return {
    scopeId, revision: row?.revision ?? 0,
    effectiveFrom: row?.effective_from ?? null,
    useDefault: scopeId!==DEFAULT_SCOPE && configured(row)===null,
    ...planned,effectiveSchedule:running.schedule,effectiveTiming:running.timing,effectivePreview:running.preview,
  };};
  return {today:day, standard:view(standard,DEFAULT_SCOPE),
    workers:await Promise.all(users.map(async user=>({...view(byScope.get(user.id),user.id,await readWorkerDefaults(c,user.id)??DEFAULT_SHIFT), name:user.name, role:user.role, active:!!user.active})))};
}
const problem = (status, message) => Object.assign(new Error(message), {status});
/** Called only inside the same domain lock as reminder planning and delivery. */
export async function saveReminderSchedule(c, scope, payload, day, stamp) {
  if (scope!==DEFAULT_SCOPE && !await c.one('SELECT id FROM users WHERE id=?',[scope])) throw problem(404,'Çalışan bulunamadı.');
  const old = await c.one('SELECT * FROM reminder_schedules WHERE scope_id=?',[scope]);
  if ((old?.revision ?? 0)!==payload.revision) throw problem(409,'Hatırlatma ayarları değişti. Listeyi yenileyin.');
  let next = null;
  try {
    if (payload.useDefault) {
      if (payload.start!==undefined || payload.end!==undefined || payload.timing!==undefined) throw new TypeError('Standart seçildiğinde özel saat gönderilmemeli.');
    } else if(payload.timing!==undefined) {
      if(payload.start!==undefined||payload.end!==undefined)throw new TypeError('Tek bir zamanlama türü seçin.');
      const timing=normalizeReminderTiming(payload.timing);
      const savedMessages=configured(old)?.timing?.mutedMessages;
      if(timing.mutedMessages===undefined&&savedMessages!==undefined)timing.mutedMessages=savedMessages;
      next={timing};
    } else {
      next = normalizeReminderSchedule({start:payload.start,end:payload.end});
    }
  } catch (error) { throw problem(422,error.message); }
  const previous = effective(old,day);
  const row = {scope_id:scope,previous_json:previous===null?null:JSON.stringify(previous),
    schedule_json:next===null?null:JSON.stringify(next),effective_from:nextDay(day),revision:(old?.revision??0)+1,updated_at:stamp};
  validateScheduleRow(row);
  await c.execute('INSERT INTO reminder_schedules(scope_id,previous_json,schedule_json,effective_from,revision,updated_at) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE previous_json=VALUES(previous_json),schedule_json=VALUES(schedule_json),effective_from=VALUES(effective_from),revision=VALUES(revision),updated_at=VALUES(updated_at)',
    [row.scope_id,row.previous_json,row.schedule_json,row.effective_from,row.revision,row.updated_at]);
  return row;
}
