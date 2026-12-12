import {fail,validDate,minute} from './api-support.mjs';
import {nowIso} from './auth.mjs';
import {cancelObsolete} from './reminders.mjs';
import {cancelPendingWorkNotices,enqueueWorkflowNotification} from './workflow-notifications.mjs';
import {parseWorkerDefaults,publishWorkerDefaults} from './worker-defaults.mjs';

// Versioned APK -> portal projection. Portal input is evidence, never authority over local work.
const SOURCE=/^(?:team:[a-f0-9]{32}|[a-f0-9]{64})$/;
const TEAM=/^team:[a-f0-9]{32}$/;
const ID=/^[a-f0-9]{32}$/;
const ENABLED='apk_owner_mirror_enabled';
function requireValue(ok,message='APK saat yansıması geçersiz.'){if(!ok)fail(422,message);}
function object(v){return v&&typeof v==='object'&&!Array.isArray(v);}
function name(v){requireValue(typeof v==='string'&&v.trim()&&v.length<=100);return v;}
function rate(v){requireValue(Number.isSafeInteger(v)&&v>=0&&v<=10000000);return v;}
function readRow(row,scoped){
  requireValue(object(row)&&typeof row.sourceId==='string'&&SOURCE.test(row.sourceId));
  requireValue(typeof row.projectKey==='string'&&/^[a-f0-9]{64}$/.test(row.projectKey));
  requireValue(scoped||TEAM.test(row.sourceId));
  requireValue(Number.isInteger(row.breakMinutes)&&row.breakMinutes>=0&&row.breakMinutes<=720);
  const day=validDate(row.workDate),start=minute(row.start),end=minute(row.end);
  requireValue(end-start>row.breakMinutes);
  const earnedCents=row.earnedCents;
  requireValue(earnedCents===undefined||scoped&&Number.isSafeInteger(earnedCents)&&earnedCents>=0&&earnedCents<=240000000);
  return {sourceId:row.sourceId,workerName:name(row.workerName),projectKey:row.projectKey,workDate:day,
    start:row.start,end:row.end,breakMinutes:row.breakMinutes,rateCents:scoped?rate(row.rateCents):null,earnedCents:earnedCents??null};
}
export function parseWorkMirror(input){
  requireValue(object(input)&&input.version===1&&Array.isArray(input.work)&&Array.isArray(input.retired)&&
    input.work.length<=10000&&input.retired.length<=10000&&Object.keys(input).every(k=>['version','worker','work','retired','partial'].includes(k)));
  requireValue(input.partial===undefined||input.partial===true&&input.worker!==null);
  let worker=null;
  if(input.worker!==null){
    const w=input.worker;
    requireValue(object(w)&&typeof w.userId==='string'&&ID.test(w.userId)&&input.retired.length===0);
    worker={userId:w.userId,name:name(w.name),rateCents:rate(w.rateCents),workDefaults:parseWorkerDefaults(w.workDefaults)};
  }
  const work=input.work.map(r=>readRow(r,!!worker));
  const retired=input.retired;
  requireValue(retired.every(s=>typeof s==='string'&&TEAM.test(s)));
  requireValue(new Set([...work.map(r=>r.sourceId),...retired]).size===work.length+retired.length);
  requireValue(!worker||work.every(r=>r.workerName===worker.name));
  return {worker,work,retired,partial:input.partial===true};
}
export async function assertLegacyWorkProtocol(c){
  if(await c.one("SELECT 1 FROM audit WHERE action=? AND entity_id='v1' LIMIT 1",[ENABLED]))
    fail(409,'Saatlerin merkezi APK olarak güncellendi. Güncel Werkbon sürümünü kullanın.');
}
function original(row){
  return {workerId:row.user_id,projectId:row.project_id,workDate:row.work_date,start:row.start,end:row.end,
    breakMinutes:Number(row.break_minutes),revision:Number(row.revision),status:row.status,note:row.note};
}
function differs(row,w,projectId){
  return row.work_date!==w.workDate||row.project_id!==projectId||row.start!==w.start||row.end!==w.end||
    Number(row.break_minutes)!==w.breakMinutes;
}
async function reflectEntry(c,db,admin,row,w,projectId,stamp,config){
  const changed=differs(row,w,projectId);
  if(!changed&&row.status==='imported'){
    // A legacy import becomes confirmed when the APK republishes the exact row.
    const confirmed=await c.one("SELECT 1 FROM audit WHERE entity_id=? AND action IN ('apk_owner_work_received','apk_owner_work_changed') LIMIT 1",[row.id]);
    if(!confirmed)await db.audit(c,admin.id,'apk_owner_work_received',row.id,{
      before:original(row),after:{projectId,workDate:w.workDate,start:w.start,end:w.end,breakMinutes:w.breakMinutes}});
    return false;
  }
  await c.execute("UPDATE entries SET work_date=?,project_id=?,`start`=?,`end`=?,break_minutes=?,status='imported',rejection_reason='',revision=revision+1,approved_by=COALESCE(approved_by,?),approved_at=COALESCE(approved_at,?),imported_at=COALESCE(imported_at,?),updated_at=? WHERE id=?",
    [w.workDate,projectId,w.start,w.end,w.breakMinutes,admin.id,stamp,stamp,stamp,row.id]);
  await db.audit(c,admin.id,changed?'apk_owner_work_changed':'apk_owner_work_received',row.id,{
    before:original(row),after:{projectId,workDate:w.workDate,start:w.start,end:w.end,breakMinutes:w.breakMinutes}});
  await cancelObsolete(c,row.user_id,row.work_date);
  if(row.work_date!==w.workDate)await cancelObsolete(c,row.user_id,w.workDate);
  // Publish the actual local outcome once per changed source revision. No separate approval.
  await cancelPendingWorkNotices(c,row.id,stamp);
  const saved=await c.one('SELECT * FROM entries WHERE id=?',[row.id]);
  await enqueueWorkflowNotification(c,config,saved,'approved',stamp);
  return true;
}
async function ownerRetired(c,id){
  return Boolean(await c.one("SELECT 1 FROM audit WHERE entity_id=? AND action='apk_owner_work_deleted' LIMIT 1",[id]));
}
async function retireEntry(c,db,admin,source,stamp,config){
  const row=await c.one('SELECT * FROM entries WHERE id=?',[source.slice(5)]);
  if(!row)return false;
  const previous=await c.one('SELECT user_id FROM apk_work WHERE source_id=?',[source]);
  if(previous&&previous.user_id!==row.user_id)fail(409,'Çalışma kaynağı farklı hesaba bağlı.');
  await c.execute('DELETE FROM apk_work WHERE source_id=?',[source]);
  if(!await ownerRetired(c,row.id)){
    const links=(await c.query('SELECT receipt_id FROM entry_receipts WHERE entry_id=?',[row.id])).map(r=>r.receipt_id);
    await db.audit(c,admin.id,'apk_owner_work_deleted',row.id,{before:original(row),receiptIds:links});
  }
  if(row.status!=='cancelled'){
    await c.execute("UPDATE entries SET status='cancelled',rejection_reason=?,revision=revision+1,approved_by=NULL,approved_at=NULL,imported_at=NULL,updated_at=? WHERE id=?",
      ["APK'da yönetici tarafından silindi.",stamp,row.id]);
    // The receipt/photo is retained; only the cancelled shift's attachment is released.
    await c.execute('DELETE FROM entry_receipts WHERE entry_id=?',[row.id]);
    await cancelObsolete(c,row.user_id,row.work_date);
    await cancelPendingWorkNotices(c,row.id,stamp);
    const saved=await c.one('SELECT * FROM entries WHERE id=?',[row.id]);
    await enqueueWorkflowNotification(c,config,saved,'cancelled',stamp);
  }
  return true;
}
async function upsertCopy(c,w,userId,projectId,historicalRate,stamp){
  await c.execute('INSERT INTO apk_work(source_id,user_id,project_id,work_date,`start`,`end`,break_minutes,rate_cents,updated_at,earned_cents) VALUES(?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE project_id=VALUES(project_id),work_date=VALUES(work_date),`start`=VALUES(`start`),`end`=VALUES(`end`),break_minutes=VALUES(break_minutes),updated_at=VALUES(updated_at),earned_cents=VALUES(earned_cents)',
    [w.sourceId,userId,projectId,w.workDate,w.start,w.end,w.breakMinutes,historicalRate,stamp,w.earnedCents]);
}
export async function mirrorApkWork(c,db,admin,input,config=db.config??{}){
  const {worker,work,retired,partial}=input,stamp=nowIso();
  const projects=new Map((await c.query('SELECT source_key,project_id FROM apk_project_links')).map(p=>[p.source_key,p.project_id]));
  const skipped=[];
  let reflected=0,deleted=0;
  if(worker){
    // A validated full snapshot may prune rows for its own account. Partial
    // batches only update verified sources, so unknown history stays visible.
    const link=await c.one('SELECT source_worker,rate_cents FROM apk_worker_links WHERE user_id=?',[worker.userId]);
    if(!link||link.source_worker!==worker.name)fail(409,'Bu çalışanın doğrulanmış portal hesabı yok.');
    const previous=await c.query('SELECT * FROM apk_work WHERE user_id=?',[worker.userId]);
    const oldBySource=new Map(previous.map(r=>[r.source_id,r]));
    const validated=[];
    for(const w of work){
      const projectId=projects.get(w.projectKey);
      if(!projectId){
        if(!partial)fail(409,'Bu çalışanın bir projesi henüz portala eşlenmedi.');
        skipped.push(w.sourceId);
        continue;
      }
      const existing=oldBySource.get(w.sourceId)||await c.one('SELECT * FROM apk_work WHERE source_id=?',[w.sourceId]);
      const entry=TEAM.test(w.sourceId)?await c.one('SELECT * FROM entries WHERE id=?',[w.sourceId.slice(5)]):null;
      if(existing&&existing.user_id!==worker.userId||TEAM.test(w.sourceId)&&(!entry||entry.user_id!==worker.userId)){
        if(!partial)fail(409,'Gönderimin çalışan kimliği uyuşmuyor.');
        skipped.push(w.sourceId);
        continue;
      }
      if(entry&&await ownerRetired(c,entry.id)){skipped.push(w.sourceId);continue;}
      validated.push({w,projectId,existing,entry});
    }
    const wanted=new Set(validated.map(({w})=>w.sourceId));
    for(const old of previous)if(!partial&&!wanted.has(old.source_id)){
      // Exact deletion decisions are sent separately; don't silently cancel unmatched submissions.
      await c.execute('DELETE FROM apk_work WHERE source_id=? AND user_id=?',[old.source_id,worker.userId]);
    }
    await c.execute('UPDATE apk_worker_links SET rate_cents=?,updated_at=? WHERE user_id=?',[worker.rateCents,stamp,worker.userId]);
    await publishWorkerDefaults(c,worker.userId,worker.workDefaults,stamp);
    for(const {w,projectId,existing,entry} of validated){
      if(!existing||differs(existing,w,projectId)||(w.earnedCents!==null&&existing.earned_cents!==w.earnedCents))await upsertCopy(c,w,worker.userId,projectId,existing?.rate_cents??w.rateCents,stamp);
      if(entry)await reflectEntry(c,db,admin,entry,w,projectId,stamp,config);
      reflected++;
    }
  }else{
    // Exact source mode uses the original portal sender, not a guessed account.
    // No local wage data is accepted in this mode.
    for(const w of work){
      const entry=await c.one('SELECT * FROM entries WHERE id=?',[w.sourceId.slice(5)]);
      const projectId=projects.get(w.projectKey);
      if(!entry||!projectId||await ownerRetired(c,entry.id)){skipped.push(w.sourceId);continue;}
      const link=await c.one('SELECT source_worker FROM apk_worker_links WHERE user_id=?',[entry.user_id]);
      const old=await c.one('SELECT * FROM apk_work WHERE source_id=?',[w.sourceId]);
      if(link&&link.source_worker!==w.workerName||old&&old.user_id!==entry.user_id){skipped.push(w.sourceId);continue;}
      if(old&&differs(old,w,projectId))await upsertCopy(c,w,entry.user_id,projectId,old.rate_cents,stamp);
      await reflectEntry(c,db,admin,entry,w,projectId,stamp,config);
      reflected++;
    }
    for(const source of retired){
      if(await retireEntry(c,db,admin,source,stamp,config))deleted++;
      else skipped.push(source);
    }
  }
  if(!await c.one("SELECT 1 FROM audit WHERE action=? AND entity_id='v1' LIMIT 1",[ENABLED]))
    await db.audit(c,admin.id,ENABLED,'v1',{version:1});
  return {ok:true,workers:worker?1:0,work:reflected,deleted,skipped};
}
