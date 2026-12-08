import {body,schemas,fail,validDate,minute,nonBlank,entryJson,todayAmsterdam} from './api-support.mjs';
import {newId,nowIso} from './auth.mjs';
import {validateReviewWork} from './entry-review.mjs';
import {cancelObsolete} from './reminders.mjs';
import {enqueueWorkflowNotification} from './workflow-notifications.mjs';

const editFields=['workDate','projectId','start','end','breakMinutes','note'];
export function correctionOriginal(row){
  return {id:row.id,workerId:row.user_id,projectId:row.project_id,workDate:row.work_date,
    start:row.start,end:row.end,breakMinutes:Number(row.break_minutes),note:row.note,revision:Number(row.revision)};
}
function correctionChange(p){
  if(!['edit','reject','cancel'].includes(p.action))fail(422,'Düzeltme işlemi geçersiz.');
  if(p.action==='edit'){
    const edit=body(Object.fromEntries(['revision',...editFields].filter(k=>Object.hasOwn(p,k)).map(k=>[k,p[k]])),schemas.adminEntryEdit);
    validDate(edit.workDate);if(minute(edit.end)-minute(edit.start)<=edit.breakMinutes)fail(422,'Çalışma saati geçersiz.');
    return {action:'edit',...edit,reason:p.reason.trim()};
  }
  if(editFields.some(k=>Object.hasOwn(p,k)))fail(422,'İade veya iptal için saat değişikliği gönderilemez.');
  return {action:p.action,revision:p.revision,reason:nonBlank(p.reason)};
}
export function decodeCorrection(row){
  if(!row||!['prepared','completed'].includes(row.state)||!Number.isInteger(row.entry_revision)||row.entry_revision<1||
      !/^[a-f0-9]{32}$/.test(row.id)||! /^[a-f0-9]{32}$/.test(row.entry_id)||! /^[a-f0-9]{32}$/.test(row.actor_id))
    fail(422,'Düzeltme kaydı geçersiz.');
  let original,change;
  try {original=JSON.parse(row.original_json);change=correctionChange(body(JSON.parse(row.change_json),schemas.workCorrection));}
  catch {fail(422,'Düzeltme belgesi okunamadı.');}
  const keys=['id','workerId','projectId','workDate','start','end','breakMinutes','note','revision'];
  if(!original||Object.keys(original).length!==keys.length||keys.some(k=>!Object.hasOwn(original,k))||
      original.id!==row.entry_id||original.revision!==row.entry_revision||change.revision!==row.entry_revision||change.action!==row.action||
      !/^[a-f0-9]{32}$/.test(original.workerId)||! /^[a-f0-9]{32}$/.test(original.projectId)||
      !Number.isInteger(original.breakMinutes)||original.breakMinutes<0||original.breakMinutes>720||
      typeof original.note!=='string'||original.note.length>2000)
    fail(422,'Düzeltme kaydı kimliği uyuşmuyor.');
  validDate(original.workDate);
  if(minute(original.end)-minute(original.start)<=original.breakMinutes)fail(422,'Düzeltme kaydının eski saatleri geçersiz.');
  return {id:row.id,state:row.state,original,change,createdAt:row.created_at,updatedAt:row.updated_at};
}
function matchesSnapshot(local,original){
  return local.user_id===original.workerId&&local.project_id===original.projectId&&local.work_date===original.workDate&&
    local.start===original.start&&local.end===original.end&&Number(local.break_minutes)===original.breakMinutes;
}
async function checkOldSnapshot(c,original){
  const copy=await c.one('SELECT * FROM apk_work WHERE source_id=?',['team:'+original.id]);
  if(copy&&!matchesSnapshot(copy,original))fail(409,'APK kopyası değiştirilmiş. Önce telefon ve sunucu kayıtlarını karşılaştırın.');
  if(!await c.one('SELECT 1 FROM apk_worker_links WHERE user_id=?',[original.workerId])||
      !await c.one('SELECT 1 FROM apk_project_links WHERE project_id=?',[original.projectId]))
    fail(409,'Çalışan veya proje bağlantısı eksik.');
}
async function validateChange(c,entry,change){
  if(change.action!=='edit')return;
  if(change.workDate>todayAmsterdam())fail(422,'Gelecekteki çalışma düzeltilemez.');
  if(!await c.one('SELECT 1 FROM apk_project_links WHERE project_id=?',[change.projectId]))fail(409,'Yeni proje APK ile eşleşmemiş.');
  await validateReviewWork(c,entry,change,{excludeOwnApk:true});
  if(await c.one('SELECT 1 FROM entry_receipts e JOIN receipts r ON r.id=e.receipt_id WHERE e.entry_id=? AND r.confirmed=0 LIMIT 1',[entry.id]))
    fail(422,'Bağlı fişleri önce doğrulayın.');
}
export async function pendingCorrection(c,id){
  const row=await c.one("SELECT * FROM work_corrections WHERE entry_id=? AND state='prepared' ORDER BY entry_revision DESC LIMIT 1",[id]);
  return row?decodeCorrection(row):null;
}
export async function prepareCorrection(c,db,admin,entry,p){
  if(!['approved','imported'].includes(entry.status)||entry.revision!==p.revision)
    fail(409,'Onaylı Werkbon kaydı değişti; listeyi yenileyin.');
  const original=correctionOriginal(entry),change=correctionChange(p);
  const old=await c.one('SELECT * FROM work_corrections WHERE entry_id=? AND entry_revision=?',[entry.id,p.revision]);
  if(old){
    const decoded=decodeCorrection(old);
    if(decoded.state!=='prepared'||JSON.stringify(decoded.change)!==JSON.stringify(change))fail(409,'Bu kayıt için başka bir düzeltme hazırlanmış.');
    return decoded;
  }
  await checkOldSnapshot(c,original);await validateChange(c,entry,change);
  const stamp=nowIso(),id=newId();
  const row={id,entry_id:entry.id,entry_revision:p.revision,action:p.action,original_json:JSON.stringify(original),
    change_json:JSON.stringify(change),state:'prepared',actor_id:admin.id,created_at:stamp,updated_at:stamp};
  await c.execute('INSERT INTO work_corrections(id,entry_id,entry_revision,action,original_json,change_json,state,actor_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',
    Object.values(row));
  await db.audit(c,admin.id,'work_correction_prepared',entry.id,{correctionId:id,revision:p.revision,action:p.action});
  return decodeCorrection(row);
}
export async function completeCorrection(c,db,config,admin,id,revision){
  const saved=await c.one('SELECT * FROM work_corrections WHERE id=?',[id]);
  if(!saved)fail(404,'Düzeltme bulunamadı.');
  const correction=decodeCorrection(saved),{original,change}=correction;
  if(original.revision!==revision)fail(409,'Düzeltme sürümü uyuşmuyor.');
  if(correction.state==='completed')return {correction};
  const entry=await c.one('SELECT * FROM entries WHERE id=?',[original.id]);
  if(!entry||!['approved','imported'].includes(entry.status)||JSON.stringify(correctionOriginal(entry))!==JSON.stringify(original))
    fail(409,'Eski çalışma kaydı değişti; düzeltme korunuyor.');
  await checkOldSnapshot(c,original);await validateChange(c,entry,change);
  const stamp=nowIso();
  // The APK has atomically replaced/withdrawn the exact local source before acknowledging.
  // Remove the old transport copy; the updated site record remains authoritative until the next catalog sync.
  await c.execute('DELETE FROM apk_work WHERE source_id=?',['team:'+entry.id]);
  if(change.action==='edit'){
    await c.execute("UPDATE entries SET work_date=?,project_id=?,\`start\`=?,\`end\`=?,break_minutes=?,note=?,status='imported',rejection_reason='',revision=revision+1,approved_by=NULL,approved_at=?,imported_at=?,updated_at=? WHERE id=?",
      [change.workDate,change.projectId,change.start,change.end,change.breakMinutes,change.note,stamp,stamp,stamp,entry.id]);
  }else{
    await c.execute("UPDATE entries SET status=?,rejection_reason=?,revision=revision+1,approved_by=NULL,approved_at=NULL,imported_at=NULL,updated_at=? WHERE id=?",
      [change.action==='reject'?'rejected':'cancelled',change.reason,stamp,entry.id]);
    // The correction journal/audit retains the old receipt links; cancellation releases them.
    if(change.action==='cancel'){
      const links=(await c.query('SELECT receipt_id FROM entry_receipts WHERE entry_id=?',[entry.id])).map(r=>r.receipt_id);
      await db.audit(c,admin.id,'work_correction_receipts_released',entry.id,{correctionId:id,receiptIds:links});
      await c.execute('DELETE FROM entry_receipts WHERE entry_id=?',[entry.id]);
    }
  }
  await c.execute("UPDATE work_corrections SET state='completed',updated_at=? WHERE id=?",[stamp,id]);
  await db.audit(c,admin.id,'work_correction_completed',entry.id,{correctionId:id,original,change});
  await cancelObsolete(c,entry.user_id,entry.work_date);
  if(change.action==='edit'&&change.workDate!==entry.work_date)await cancelObsolete(c,entry.user_id,change.workDate);
  const updated=await c.one('SELECT * FROM entries WHERE id=?',[entry.id]);
  await enqueueWorkflowNotification(c,config,updated,change.action==='edit'?'approved':change.action==='reject'?'returned':'cancelled');
  return {correction:{...correction,state:'completed',updatedAt:stamp},entry:await entryJson(c,updated)};
}
/** Prevent delayed full APK snapshots or old backups from resurrecting corrected sources. */
export async function guardCorrectedSnapshot(c,work,userIds,projectIds){
  if(!work.some(w=>w.sourceId.startsWith('team:')))return;
  const rows=await c.query('SELECT h.entry_id,e.* FROM (SELECT DISTINCT entry_id FROM work_corrections) h LEFT JOIN entries e ON e.id=h.entry_id');
  const corrected=new Map(rows.map(r=>['team:'+r.entry_id,r]));
  for(const w of work){
    const entry=corrected.get(w.sourceId);
    if(!entry)continue;
    if(entry.status!=='imported'||!matchesSnapshot({user_id:userIds.get(w.workerName),project_id:projectIds.get(w.projectKey),
        work_date:w.workDate,start:w.start,end:w.end,break_minutes:w.breakMinutes},correctionOriginal(entry)))
      fail(409,'Düzeltilmiş bir çalışmanın eski APK kopyası gönderildi. Ekip kayıtlarını kontrol edin; sunucu verileri değişmedi.');
  }
}
