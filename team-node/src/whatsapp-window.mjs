import {fail} from './api-support.mjs';
import {clockMinutes, DEFAULT_SENDING_WINDOW, nextDay} from './reminder-schedule.mjs';

const clock = minute => String(Math.floor(minute / 60)).padStart(2, '0') + ':' + String(minute % 60).padStart(2, '0');
const format = ({start, end}) => ({start: clock(start), end: clock(end)});
const valid = ({start, end}) => Number.isInteger(start) && Number.isInteger(end) &&
  start >= 0 && end <= 1439 && start < end;
const planned = row => row ? {start: row.start_min, end: row.end_min} : DEFAULT_SENDING_WINDOW;
const effective = (row, day) => row && day < row.effective_from
  ? {start: row.previous_start_min, end: row.previous_end_min} : planned(row);
const stored = c => c.one("SELECT * FROM whatsapp_delivery_window WHERE id='company'");

export const whatsappWindowSchema = {
  revision: {type: 'integer', min: 0, max: 2147483646},
  start: {type: 'string', min: 5, max: 5},
  end: {type: 'string', min: 5, max: 5},
};

export function validateWindowRow(row) {
  nextDay(row.effective_from);
  if (row.id !== 'company' || !valid(planned(row)) ||
      !valid({start: row.previous_start_min, end: row.previous_end_min}) ||
      !Number.isInteger(row.revision) || row.revision < 1 || row.revision > 2147483647 ||
      typeof row.updated_at !== 'string' || !Number.isFinite(Date.parse(row.updated_at))) {
    throw new TypeError('WhatsApp gönderim aralığı geçersiz.');
  }
}

export async function effectiveWhatsAppWindow(c, day) {
  return effective(await stored(c), day);
}

export async function windowForPreviews(c, day) {
  const row = await stored(c);
  return {current: effective(row, day), planned: planned(row)};
}

export async function readWhatsAppWindow(c, day) {
  const row = await stored(c);
  return {today: day, revision: row?.revision ?? 0, effectiveFrom: row?.effective_from ?? null,
    current: format(effective(row, day)), planned: format(planned(row))};
}

export async function saveWhatsAppWindow(c, db, admin, payload, day, stamp) {
  let window;
  try { window = {start: clockMinutes(payload.start), end: clockMinutes(payload.end)}; }
  catch (error) { fail(422, error.message); }
  if (!valid(window)) fail(422, 'İlk saat aynı gün içinde son saatten önce olmalı.');
  const old = await stored(c);
  const revision = old?.revision ?? 0;
  if (revision !== payload.revision) fail(409, 'Gönderim aralığı değişti. Listeyi yenileyin.');
  const previous = effective(old, day), effectiveFrom = nextDay(day);
  await c.execute(`INSERT INTO whatsapp_delivery_window(id,previous_start_min,previous_end_min,start_min,end_min,effective_from,revision,updated_at)
    VALUES('company',?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE previous_start_min=VALUES(previous_start_min),
    previous_end_min=VALUES(previous_end_min),start_min=VALUES(start_min),end_min=VALUES(end_min),
    effective_from=VALUES(effective_from),revision=VALUES(revision),updated_at=VALUES(updated_at)`,
    [previous.start, previous.end, window.start, window.end, effectiveFrom, revision + 1, stamp]);
  await db.audit(c, admin.id, 'whatsapp_delivery_window_saved', 'company', {revision: revision + 1, effectiveFrom});
  return readWhatsAppWindow(c, day);
}
