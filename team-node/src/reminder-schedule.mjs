/** Legacy explicit schedules retain their saved clocks and stage semantics. */
export const DEFAULT_REMINDER_SCHEDULE = Object.freeze({
  start: Object.freeze(['06:30', '07:00', '09:05']),
  end: Object.freeze(['15:15', '15:45', '16:15']),
});
export const WINDOW_START = 6 * 60;
export const WINDOW_END = 21 * 60;
export const DEFAULT_SENDING_WINDOW = Object.freeze({start: WINDOW_START, end: WINDOW_END});
export const DEFAULT_REMINDER_TIMING = Object.freeze({
  advanceStartMinutes: null, advanceEndMinutes: null, retryMinutes: 120, ownerAlertMinutes: null,
});
const OPTIONAL_SHIFT_MESSAGES = ['start_question','start_retry','end_question','end_retry'];
export const DEFAULT_SHIFT = Object.freeze({start:'07:00',end:'15:45'});
export function nextDay(day) {
  const date = new Date(day + 'T00:00:00.000Z');
  if (!Number.isFinite(date.getTime()) || date.toISOString().slice(0,10) !== day) throw new TypeError('Gün geçersiz.');
  date.setUTCDate(date.getUTCDate() + 1);
  return date.toISOString().slice(0,10);
}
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
export function inSendingWindow({hour, minute}, window = DEFAULT_SENDING_WINDOW) {
  const time = hour * 60 + minute;
  return time >= window.start && time < window.end;
}
export function normalizeReminderTiming(value) {
  const keys=Object.keys(DEFAULT_REMINDER_TIMING);
  if(!value||typeof value!=='object'||Array.isArray(value)||
    Object.keys(value).some(key=>!keys.includes(key)&&key!=='mutedMessages')||
    !keys.every(key=>Object.hasOwn(value,key)&&(key!=='retryMinutes'&&value[key]===null||
      Number.isInteger(value[key])&&value[key]>=5&&value[key]<=240))) {
    throw new TypeError('Hatırlatma aralıkları 5–240 dakika arasında olmalı.');
  }
  const timing=Object.fromEntries(keys.map(key=>[key,value[key]]));
  if(Object.hasOwn(value,'mutedMessages')){
    const muted=value.mutedMessages;
    if(!Array.isArray(muted)||new Set(muted).size!==muted.length||
      !muted.every(key=>OPTIONAL_SHIFT_MESSAGES.includes(key)))throw new TypeError('Bildirim seçimi geçersiz.');
    timing.mutedMessages=OPTIONAL_SHIFT_MESSAGES.filter(key=>muted.includes(key));
  }
  return timing;
}
export function phaseTiming(phase, shift, timing, snoozedMinute=null, window=DEFAULT_SENDING_WINDOW) {
  const question=snoozedMinute??clockMinutes(shift[phase]);
  const advance=phase==='start'?timing.advanceStartMinutes:timing.advanceEndMinutes;
  const within=minute=>minute>=window.start&&minute<window.end;
  return [
    {stage:1,kind:'advance',minute:snoozedMinute===null&&advance!==null?question-advance:null,until:question},
    {stage:2,kind:'question',minute:question,until:question+timing.retryMinutes},
    {stage:3,kind:'retry',minute:question+timing.retryMinutes,until:window.end},
  ].filter(item=>item.minute!==null&&within(item.minute)&&!timing.mutedMessages?.includes(phase+'_'+item.kind));
}
export function timingPreview(shift, timing, window=DEFAULT_SENDING_WINDOW) {
  const format=minute=>String(Math.floor(minute/60)).padStart(2,'0')+':'+String(minute%60).padStart(2,'0');
  return Object.fromEntries(['start','end'].map(phase=>[phase,
    phaseTiming(phase,shift,timing,null,window).map(({kind,minute})=>({kind,time:format(minute)}))]));
}
