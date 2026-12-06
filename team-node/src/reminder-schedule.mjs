/** Canonical local-clock reminder times. Stage 3 is an owner alert, never a call. */
export const DEFAULT_REMINDER_SCHEDULE = Object.freeze({
  start: Object.freeze(['06:30', '07:00', '09:05']),
  end: Object.freeze(['15:15', '15:45', '16:15']),
});
export const WINDOW_START = 6 * 60;
export const WINDOW_END = 21 * 60;
export function clockMinutes(value) {
  if (typeof value !== 'string' || !/^\d{2}:\d{2}$/.test(value)) throw new TypeError('Saat HH:mm biçiminde olmalı.');
  const [hour, minute] = value.split(':').map(Number);
  if (hour > 23 || minute > 59) throw new TypeError('Saat geçersiz.');
  return hour * 60 + minute;
}
export function normalizeReminderSchedule(value = DEFAULT_REMINDER_SCHEDULE) {
  if (!value || typeof value !== 'object' || Array.isArray(value) ||
      Object.keys(value).length !== 2 || !Object.hasOwn(value, 'start') || !Object.hasOwn(value, 'end')) {
    throw new TypeError('Başlangıç ve bitiş için üçer saat gerekli.');
  }
  for (const phase of ['start', 'end']) {
    if (!Array.isArray(value[phase]) || value[phase].length !== 3) throw new TypeError('Üç hatırlatma saati gerekli.');
  }
  const times = [...value.start, ...value.end].map(clockMinutes);
  if (times.some((time, index) => time < WINDOW_START || time >= WINDOW_END ||
      (index > 0 && time <= times[index - 1]))) {
    throw new TypeError('Hatırlatma saatleri 06:00–20:59 arasında ve sırayla artmalı.');
  }
  return { start: [...value.start], end: [...value.end] };
}
export function inSendingWindow({hour, minute}) {
  const time = hour * 60 + minute;
  return time >= WINDOW_START && time < WINDOW_END;
}
