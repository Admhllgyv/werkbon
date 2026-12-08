import {fail, nonBlank, owned, validDate} from './api-support.mjs';
import {newId, nowIso} from './auth.mjs';
import {enqueueCorrectionRequest} from './workflow-notifications.mjs';

export const staffCorrectionSchemas={
  create:{targetType:{type:'string',min:4,max:7},targetId:{type:'string',min:32,max:32},
    revision:{type:'integer',min:1,max:2147483647},action:{type:'string',min:4,max:6},reason:{type:'string',min:1,max:500}},
  decide:{decision:{type:'string',min:8,max:8},reason:{type:'string',min:1,max:500}},
};
const id=value=>typeof value==='string'&&/^[a-f0-9]{32}$/.test(value);
const stamp=value=>typeof value==='string'&&Number.isFinite(Date.parse(value))&&new Date(value).toISOString()===value;
export function validateStaffCorrection(row){
  const pending=row.state==='pending';
  if(![row.id,row.user_id,row.target_id].every(id)||!['work','receipt'].includes(row.target_type)||
    !Number.isInteger(row.target_revision)||row.target_revision<1||!['edit','cancel'].includes(row.action)||
    !['pending','reviewed','declined'].includes(row.state)||typeof row.reason!=='string'||!row.reason.trim()||row.reason.length>500||
    !stamp(row.created_at)||!stamp(row.updated_at)||row.updated_at<row.created_at||
    (pending?(row.decision_note!==null||row.decided_by!==null):
      (!id(row.decided_by)||typeof row.decision_note!=='string'||!row.decision_note.trim()||row.decision_note.length>500))) {
    fail(422,'Düzeltme talebi geçersiz.');
  }
  validDate(row.work_date);
}
function requestJson(row) {
  return {id:row.id,targetType:row.target_type,targetId:row.target_id,targetRevision:row.target_revision,
    workDate:row.work_date,action:row.action,reason:row.reason,state:row.state,decisionNote:row.decision_note,
    workerName:row.worker_name,createdAt:row.created_at};
}
export async function listStaffCorrections(c,userId=null){
  const where=userId?'r.user_id=?':"r.state='pending'";
  const rows=await c.query(`SELECT r.*,u.name AS worker_name FROM staff_correction_requests r JOIN users u ON u.id=r.user_id WHERE ${where}
    ORDER BY r.created_at DESC,r.id DESC LIMIT 200`,userId?[userId]:[]);
  return {requests:rows.map(requestJson)};
}
export async function pendingStaffCorrection(c,requestId){
  if(!id(requestId))fail(404,'Bekleyen düzeltme talebi bulunamadı.');
  const row=await c.one("SELECT r.*,u.name AS worker_name FROM staff_correction_requests r JOIN users u ON u.id=r.user_id WHERE r.id=? AND r.state='pending'",[requestId]);
  if(!row)fail(404,'Bekleyen düzeltme talebi bulunamadı.');
  return {request:requestJson(row)};
}
export async function requestStaffCorrection(c,db,user,p){
  if(!id(p.targetId)||!['work','receipt'].includes(p.targetType)||!['edit','cancel'].includes(p.action))fail(422,'Düzeltme hedefi geçersiz.');
  const table=p.targetType==='work'?'entries':'receipts';
  const target=await owned(c,table,p.targetId,user);
  if(target.user_id!==user.id)fail(404,'Kayıt bulunamadı.');
  const reason=nonBlank(p.reason);
  const old=await c.one('SELECT * FROM staff_correction_requests WHERE user_id=? AND target_type=? AND target_id=? AND target_revision=?',
    [user.id,p.targetType,p.targetId,p.revision]);
  if(old){
    if(old.action!==p.action||old.reason!==reason)fail(409,'Bu kayıt sürümü için bir talep bulunuyor.');
    return {request:requestJson(old)};
  }
  if(target.revision!==p.revision||!['approved','imported'].includes(target.status))fail(409,'Kayıt değişti veya düzenlenebilir. Sayfayı yenileyin.');
  const now=nowIso();
  const row={id:newId(),user_id:user.id,target_type:p.targetType,target_id:target.id,target_revision:p.revision,
    work_date:p.targetType==='work'?target.work_date:target.receipt_date,action:p.action,reason,state:'pending',
    decision_note:null,decided_by:null,created_at:now,updated_at:now};
  validateStaffCorrection(row);
  await c.execute(`INSERT INTO staff_correction_requests(id,user_id,target_type,target_id,target_revision,work_date,
    action,reason,state,decision_note,decided_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)`,Object.values(row));
  await db.audit(c,user.id,'staff_correction_requested',row.id,{targetType:p.targetType,targetId:target.id,revision:p.revision});
  await enqueueCorrectionRequest(c,db.config,row,now);
  return {request:requestJson(row)};
}
export async function decideStaffCorrection(c,db,admin,requestId,p){
  if(!['reviewed','declined'].includes(p.decision))fail(422,'Karar geçersiz.');
  const reason=nonBlank(p.reason),record=await c.one('SELECT * FROM staff_correction_requests WHERE id=?',[requestId]);
  if(!record)fail(404,'Düzeltme talebi bulunamadı.');
  if(record.state===p.decision&&record.decision_note===reason)return {request:requestJson(record)};
  if(record.state!=='pending')fail(409,'Talep daha önce kapatıldı.');
  await c.execute('UPDATE staff_correction_requests SET state=?,decision_note=?,decided_by=?,updated_at=? WHERE id=?',
    [p.decision,reason,admin.id,nowIso(),record.id]);
  await db.audit(c,admin.id,'staff_correction_reviewed',record.id,{decision:p.decision});
  return {request:requestJson({...record,state:p.decision,decision_note:reason})};
}
