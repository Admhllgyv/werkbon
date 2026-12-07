import { fail, minute, validDate } from './api-support.mjs';

/** Same lock protects employee writes, manager edits, approvals and APK snapshots.
 * Keep cancelled history but never let it block replacement hours. */
export async function checkWorkOverlap(c, userId, workDate, start, end, excludeId='', excludeRequestId='', excludeApkSource='') {
  validDate(workDate);
  const begin=minute(start), finish=end?minute(end):1440;
  const site=await c.query("SELECT id,`start`,`end`,status FROM entries WHERE user_id=? AND work_date=? AND id<>? AND status<>'cancelled'",[userId,workDate,excludeId]);
  for(const other of site)if(begin<(other.end?minute(other.end):1440)&&minute(other.start)<finish)
    fail(409,'Ekip kaydı ile çakışıyor: '+other.start+'–'+(other.end||'açık')+'. Önce ilgili kaydı kontrol edin.');
  const requests=await c.query("SELECT id,`start`,`end` FROM whatsapp_work_requests WHERE user_id=? AND work_date=? AND id<>? AND status IN ('open','submitted')",[userId,workDate,excludeRequestId]);
  for(const other of requests)if(begin<(other.end?minute(other.end):1440)&&minute(other.start)<finish)
    fail(409,'WhatsApp proje eşleştirmesi bekleyen kayıt ile çakışıyor: '+other.start+'–'+(other.end||'açık')+'.');
  const local=await c.query('SELECT source_id,`start`,`end` FROM apk_work WHERE user_id=? AND work_date=?',[userId,workDate]);
  for(const other of local) {
    if(excludeApkSource&&other.source_id===excludeApkSource)continue;
    // An already imported source is handled by idempotent ACK, never another approval.
    if(begin<minute(other.end)&&minute(other.start)<finish)
      fail(409,'Werkbon kaydı ile çakışıyor: '+other.start+'–'+other.end+'. Çift kayıt önlendi.');
  }
}
export async function validateReviewWork(c, row, payload, {excludeOwnApk=false}={}) {
  const day=validDate(payload.workDate);
  const begin=minute(payload.start), finish=minute(payload.end);
  if(finish<=begin||finish-begin<=payload.breakMinutes)fail(422,'Bitiş başlangıçtan sonra, mola çalışma süresinden az olmalı.');
  if(!await c.one('SELECT id FROM projects WHERE id=? AND (active=1 OR id=?)',[payload.projectId,row.project_id]))fail(422,'Etkin bir proje seçin.');
  if(await c.one('SELECT 1 FROM absences WHERE user_id=? AND work_date=?',[row.user_id,day]))fail(409,'Bu gün çalışılmıyor olarak işaretli.');
  if(await c.one("SELECT 1 FROM leave_requests WHERE user_id=? AND status='approved' AND start_date<=? AND end_date>=? LIMIT 1",[row.user_id,day,day]))fail(409,'Onaylı izin gününe saat girilemez.');
  await checkWorkOverlap(c,row.user_id,day,payload.start,payload.end,row.id,'',excludeOwnApk?'team:'+row.id:'');
}
