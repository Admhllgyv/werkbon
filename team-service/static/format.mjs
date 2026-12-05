export const TZ = 'Europe/Amsterdam';
export const DAY_LABELS = ['Pzt', 'Sal', 'Çar', 'Per', 'Cum', 'Cmt', 'Paz'];
export const STATUS = {
  draft: ['Tamamlanacak', 'neutral'],
  submitted: ['Onay bekliyor', 'amber'],
  rejected: ['Düzeltme istendi', 'danger'],
  approved: ['Onaylandı', 'green'],
  imported: ['Werkbon’a aktarıldı', 'green'],
  pending: ['Sırada', 'neutral'],
  queued: ['Sırada', 'neutral'],
  waiting_setup: ['Bağlantı bekleniyor', 'neutral'],
  no_consent: ['Bildirim izni kapalı', 'neutral'],
  dispatching: ['Gönderiliyor', 'neutral'],
  accepted: ['Gönderim alındı', 'neutral'],
  sent: ['Gönderildi', 'green'],
  delivered: ['İletildi', 'green'],
  read: ['Okundu', 'green'],
  alert: ['Eksik kayıt', 'amber'],
  uncertain: ['Sonuç doğrulanamadı', 'amber'],
  skipped: ['Gerek kalmadı', 'neutral'],
  cancelled: ['İptal edildi', 'neutral'],
  failed: ['Gönderilemedi', 'danger'],
  disabled: ['Bağlantı bekleniyor', 'neutral'],
  not_configured: ['Bağlantı bekleniyor', 'neutral'],
  blocked: ['Bağlantı bekleniyor', 'amber'],
  resolved: ['Çözüldü', 'green']
};
export function todayISO(now = new Date()) {
  const p = new Intl.DateTimeFormat('en-CA', {timeZone: TZ, year:'numeric', month:'2-digit', day:'2-digit'}).formatToParts(now);
  const value = type => p.find(x => x.type === type).value;
  return value('year') + '-' + value('month') + '-' + value('day');
}
export function localTime(now = new Date()) {
  return new Intl.DateTimeFormat('en-GB', {timeZone:TZ, hour:'2-digit', minute:'2-digit', hour12:false}).format(now);
}
export function dateLabel(iso, options = {day:'numeric', month:'long', weekday:'long'}) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso || '')) return 'Tarih belirtilmedi';
  return new Intl.DateTimeFormat('tr-TR', {...options, timeZone:'UTC'}).format(new Date(iso + 'T12:00:00Z'));
}
export function addDays(iso, amount) {
  const d = new Date(iso + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + amount);
  return d.toISOString().slice(0, 10);
}
export function mondayOf(iso) {
  const d = new Date(iso + 'T12:00:00Z');
  return addDays(iso, -((d.getUTCDay() + 6) % 7));
}
export function minutes(value) {
  if (!/^\d{2}:\d{2}$/.test(value || '')) return null;
  const [h,m] = value.split(':').map(Number);
  return h < 24 && m < 60 ? h * 60 + m : null;
}
export function workMinutes(entry) {
  const start = minutes(entry.start), end = minutes(entry.end);
  if (start === null || end === null) return 0;
  return Math.max(0, end - start - Number(entry.breakMinutes || 0));
}
export function duration(value) {
  const rounded = Math.round(Math.max(0, Number(value) || 0));
  const h = Math.floor(rounded / 60), m = rounded % 60;
  return h + ' sa' + (m ? ' ' + m + ' dk' : '');
}
export function money(value) {
  if (value === null || value === undefined || value === '') return 'Tutar okunamadı';
  const amount = Number(value);
  return Number.isFinite(amount) ? new Intl.NumberFormat('tr-TR', {style:'currency', currency:'EUR'}).format(amount) : 'Tutar okunamadı';
}
export function parseAmount(value) {
  const raw = String(value).trim();
  if (!/^\d+(?:[.,]\d{1,2})?$/.test(raw)) return null;
  const amount = Number(raw.replace(',', '.'));
  return Number.isFinite(amount) && amount > 0 ? amount : null;
}
export function projectLabel(project) {
  const place = project.city ? project.city + ' · ' : '';
  return place + (project.name || project.projectName || '') + (project.code ? ' · ' + project.code : '');
}
export function sortedProjects(projects) {
  return [...projects].sort((a,b) => (a.city || a.name || '').localeCompare(b.city || b.name || '', 'tr') || (a.name || '').localeCompare(b.name || '', 'tr'));
}
export function initials(name) {
  return String(name || '').trim().split(/\s+/).slice(0,2).map(p=>p[0] || '').join('').toLocaleUpperCase('tr-TR');
}
export function telephoneHref(phone) {
  const clean = String(phone || '').replace(/[\s()-]/g, '');
  return /^\+?\d{7,15}$/.test(clean) ? 'tel:' + clean : null;
}
export function newClientId() {
  return crypto.randomUUID();
}
