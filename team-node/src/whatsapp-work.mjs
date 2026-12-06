/** Unresolved worker statements are deliberately separate from billable entries. */
import {newId,nowIso} from './auth.mjs';
import {fail,minute,validDate,nonBlank,entryJson} from './api-support.mjs';
import {checkWorkOverlap} from './entry-review.mjs';
import {cancelObsolete} from './reminders.mjs';

export const activeRequestStatus="('open','submitted')";
export function place(value,max){
  if(typeof value!=='string')return null;
  const text=value.trim();
  return text.length>=1&&text.length<=max&&/\p{L}/u.test(text)&&!/[\u0000-\u001f\u007f;]/u.test(text)?text:null;
}
export function validateWorkRequest(row){
  validDate(row.work_date);
  if(!/^[a-f0-9]{32}$/.test(row.id)||typeof row.user_id!=='string'||!row.user_id||
    place(row.city,100)!==row.city||place(row.company,200)!==row.company||
    typeof row.project_hint!=='string'||row.project_hint.length>200||/[\u0000-\u001f\u007f]/u.test(row.project_hint)||
    !Number.isSafeInteger(row.revision)||row.revision<1||row.revision>2147483647||
    !['open','submitted','mapped','cancelled'].includes(row.status)||
    !Number.isInteger(row.break_minutes)||row.break_minutes<0||row.break_minutes>720||
    typeof row.decision_note!=='string'||row.decision_note.length>500||
    (row.status==='mapped'?!/^[a-f0-9]{32}$/.test(row.entry_id||''):row.entry_id!==null))fail(422,'WhatsApp çalışma bilgisi geçersiz.');
  const begin=minute(row.start);
  if(row.end!==null&&(minute(row.end)<=begin+row.break_minutes))fail(422,'Bitiş ve mola süresini kontrol edin.');
  if((row.status==='open'&&row.end!==null)||(['submitted','mapped'].includes(row.status)&&row.end===null))fail(422,'WhatsApp kayıt durumu geçersiz.');
  return row;
}
export async function activeRequest(c,userId,start,end=start){
  return c.one("SELECT id FROM whatsapp_work_requests WHERE user_id=? AND work_date BETWEEN ? AND ? AND status IN "+activeRequestStatus+" LIMIT 1",[userId,start,end]);
}
function view(row){
  return {id:row.id,workerId:row.user_id,workerName:row.worker_name||'',workDate:row.work_date,
    city:row.city,company:row.company,projectHint:row.project_hint,start:row.start,end:row.end,
    breakMinutes:row.break_minutes,status:row.status,revision:row.revision,entryId:row.entry_id,
    decisionNote:row.decision_note};
}
export async function listRequests(c,{userId=null,history=false}={}){
  const where=userId?"w.user_id=? AND w.status IN ('open','submitted','cancelled')":
    history?"w.status='cancelled'":"w.status IN "+activeRequestStatus;
  const rows=await c.query("SELECT w.*,u.name AS worker_name FROM whatsapp_work_requests w JOIN users u ON u.id=w.user_id WHERE "+where+
    " ORDER BY w.work_date DESC,w.`start`,w.id LIMIT 500",userId?[userId]:[]);
  return rows.map(view);
}
export async function storeWorkRequest(c,db,user,s,instant){
  const old=s.intakeId?await c.one('SELECT * FROM whatsapp_work_requests WHERE id=? AND user_id=?',[s.intakeId,user.id]):null;
  if(s.intakeId&&(!old||old.status!=='open'||old.revision!==s.revision||old.work_date!==s.day||s.kind!=='end'))fail(409,'Çalışma kaydı değişmiş.');
  const id=old?.id||newId(), stamp=instant.toISOString();
  const row=validateWorkRequest({id,user_id:user.id,work_date:s.day,city:s.city,company:s.company,project_hint:s.projectHint||'',
    start:s.start,end:s.end||null,break_minutes:s.breakMinutes,status:s.kind==='end'?'submitted':'open',
    revision:(old?.revision||0)+1,entry_id:null,decision_note:'',created_at:old?.created_at||stamp,updated_at:stamp});
  if(await c.one('SELECT 1 FROM absences WHERE user_id=? AND work_date=?',[user.id,row.work_date]))fail(409,'Çalışılmayan gün.');
  if(await c.one("SELECT 1 FROM leave_requests WHERE user_id=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1",[user.id,row.work_date,row.work_date]))fail(409,'İzin çakışması.');
  await checkWorkOverlap(c,user.id,row.work_date,row.start,row.end,'',old?.id||'');
  if(old)await c.execute('UPDATE whatsapp_work_requests SET city=?,company=?,project_hint=?,`start`=?,`end`=?,break_minutes=?,status=?,revision=?,updated_at=? WHERE id=?',
    [row.city,row.company,row.project_hint,row.start,row.end,row.break_minutes,row.status,row.revision,stamp,id]);
  else await c.execute('INSERT INTO whatsapp_work_requests(id,user_id,work_date,city,company,project_hint,`start`,`end`,break_minutes,status,revision,entry_id,decision_note,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
    [id,user.id,row.work_date,row.city,row.company,row.project_hint,row.start,row.end,row.break_minutes,row.status,row.revision,null,'',stamp,stamp]);
  await db.audit(c,user.id,'whatsapp_work_confirmed',id,{status:row.status,revision:row.revision});
  await cancelObsolete(c,user.id,row.work_date,instant);
}
export async function mapRequest(c,db,admin,id,p,saveEntry){
  const row=await c.one('SELECT * FROM whatsapp_work_requests WHERE id=?',[id]);
  if(!row)fail(404,'WhatsApp kaydı bulunamadı.');
  if(row.status==='mapped'&&row.revision===p.revision+1){
    const entry=await c.one('SELECT * FROM entries WHERE id=? AND project_id=?',[row.entry_id,p.projectId]);
    if(entry)return {entry:await entryJson(c,entry)};
  }
  if(row.status!=='submitted'||row.revision!==p.revision||!row.end)fail(409,'Kayıt değişmiş veya bitiş saati bekliyor.');
  validateWorkRequest(row);
  const worker=await c.one('SELECT * FROM users WHERE id=?',[row.user_id]);
  if(!worker)fail(404,'Çalışan bulunamadı.');
  const note=['WhatsApp: '+row.city+' · '+row.company,row.project_hint?'Proje bilgisi: '+row.project_hint:''].filter(Boolean).join('\n');
  const result=await saveEntry({params:{}},{clientId:'wa-map:'+row.id,workDate:row.work_date,projectId:p.projectId,start:row.start,end:row.end,breakMinutes:row.break_minutes,note,receiptIds:[],status:'submitted',revision:null},c,worker,row.id,admin.id);
  await c.execute("UPDATE whatsapp_work_requests SET status='mapped',entry_id=?,revision=revision+1,updated_at=? WHERE id=?",[result.entry.id,nowIso(),row.id]);
  await db.audit(c,admin.id,'whatsapp_project_mapped',row.id,{entryId:result.entry.id,projectId:p.projectId});
  return result;
}
export async function cancelRequest(c,db,admin,id,p){
  const row=await c.one('SELECT * FROM whatsapp_work_requests WHERE id=?',[id]);
  if(!row)fail(404,'WhatsApp kaydı bulunamadı.');
  if(!['open','submitted'].includes(row.status)||row.revision!==p.revision)fail(409,'Kayıt değişmiş veya daha önce eşleştirilmiş.');
  const reason=nonBlank(p.reason);
  await c.execute("UPDATE whatsapp_work_requests SET status='cancelled',decision_note=?,revision=revision+1,updated_at=? WHERE id=?",[reason,nowIso(),row.id]);
  await db.audit(c,admin.id,'whatsapp_work_cancelled',row.id,{reason});
  return {ok:true};
}
