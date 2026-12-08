import {createHash} from 'node:crypto';
import {newId,nowIso} from './auth.mjs';
import {fail,body,schemas,validDate,nonBlank,todayAmsterdam} from './api-support.mjs';
import {validateReviewWork} from './entry-review.mjs';
import {periodBounds,encodeSnapshot,readPeriodSnapshot,signatureHash} from './period-signatures.mjs';
import {enqueueLeaveDecision,enqueueLeaveRequest,advanceQueuedLeaveRequest,enqueueSignatureReceived,recordManagerWork} from './workflow-notifications.mjs';

export const LANGUAGES = Object.freeze(['tr','nl','ro','en','fr','de','bg']);
const legalKinds = new Set(['leave','sick','off','other']);
export function monday(iso) {
  validDate(iso);
  const day = new Date(iso+'T12:00:00Z').getUTCDay();
  const d = new Date(iso+'T12:00:00Z');
  d.setUTCDate(d.getUTCDate()-(day+6)%7);
  return d.toISOString().slice(0,10);
}
export function plusDays(iso,n) {
  const d=new Date(iso+'T12:00:00Z');
  d.setUTCDate(d.getUTCDate()+n);
  return d.toISOString().slice(0,10);
}
function reportLeave(r) {
  return {id:r.id,clientId:r.client_id,userId:r.user_id,startDate:r.start_date,endDate:r.end_date,
    kind:r.kind,status:r.status,note:r.note,revision:r.revision,source:r.source,
    decisionNote:r.decision_note,createdAt:r.created_at,updatedAt:r.updated_at};
}
export function normalLeave(start,end,kind) {
  validDate(start);validDate(end);
  if(start>end) fail(422,'İzin bitiş tarihi başlangıçtan önce olamaz.');
  const span=Math.round((new Date(end+'T00:00:00Z')-new Date(start+'T00:00:00Z'))/86400000);
  if(span>365) fail(422,'Bir izin talebi en fazla 366 gün içerebilir.');
  if(!legalKinds.has(kind)) fail(422,'İzin türü geçersiz.');
}
function legacyWorkDigest(rows) {
  const snapshot=rows.map(r=>[r.work_date,r.start,r.end,r.break_minutes,r.source_id||r.id||'',r.kind||'']).sort((a,b)=>JSON.stringify(a).localeCompare(JSON.stringify(b)));
  return createHash('sha256').update(JSON.stringify(snapshot)).digest('hex');
}
function signedRows(rows) {
  // A signature covers the displayed date/start/end/break multiset, not transport IDs.
  // Importing an unchanged approved row into the APK must not invalidate its signature.
  return rows.map(r=>({workDate:r.work_date,start:r.start,end:r.end,breakMinutes:Number(r.break_minutes)}))
    .sort((a,b)=>JSON.stringify(a).localeCompare(JSON.stringify(b)));
}
export function workDigest(rows) {
  return createHash('sha256').update('work-v2:'+JSON.stringify(signedRows(rows))).digest('hex');
}
function validWorkDigest(rows,hash) {
  return rows.length>0&&(workDigest(rows)===hash||legacyWorkDigest(rows)===hash);
}
async function projectPeriodRows(c,userId,projectId,periodStart,end,{includeSubmitted=false}={}) {
  const fromApk=await c.query('SELECT source_id,work_date,`start`,`end`,break_minutes FROM apk_work WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ?', [userId,projectId,periodStart,end]);
  const statuses=includeSubmitted?"('draft','submitted','approved','imported')":"('approved','imported')";
  const fromSite=await c.query("SELECT id,work_date,`start`,`end`,break_minutes,status FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND `end` IS NOT NULL AND status IN "+statuses, [userId,projectId,periodStart,end]);
  const imported=new Set(fromApk.filter(r=>r.source_id.startsWith('team:')).map(r=>r.source_id.slice(5)));
  const taken=new Set(fromApk.map(r=>[r.work_date,r.start,r.end,r.break_minutes].join('|')));
  const filtered=fromSite.filter(r=>!imported.has(r.id)&&!taken.has([r.work_date,r.start,r.end,r.break_minutes].join('|')));
  return [...fromApk.map(r=>({...r,kind:'apk'})),...filtered.map(r=>({...r,kind:'site'}))];
}
function projectWeekRows(c,userId,projectId,weekStart,options){
  return projectPeriodRows(c,userId,projectId,weekStart,plusDays(weekStart,6),options);
}
// The site may capture the client's signature before any manager action.
async function signaturePreview(c,user,projectId,weekStart) {
  validDate(weekStart);
  if(monday(weekStart)!==weekStart)fail(422,'Hafta pazartesiyle başlamalı.');
  const project=await c.one('SELECT id,code,name,city FROM projects WHERE id=?',[projectId]);
  if(!project)fail(422,'Proje bulunamadı.');
  const all=await c.query("SELECT * FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled'",[user.id,projectId,weekStart,plusDays(weekStart,6)]);
  if(all.some(r=>!r.end||r.status==='rejected'))fail(409,'Önce bu projenin eksik veya iade edilmiş saatlerini tamamlayın.');
  for(const row of all.filter(r=>['draft','submitted'].includes(r.status))){
    await validateReviewWork(c,row,{workDate:row.work_date,projectId:row.project_id,start:row.start,end:row.end,breakMinutes:Number(row.break_minutes)});
    if(await c.one('SELECT 1 FROM entry_receipts e JOIN receipts r ON r.id=e.receipt_id WHERE e.entry_id=? AND r.confirmed=0 LIMIT 1',[row.id]))fail(422,'Bağlı fişleri önce doğrulayın.');
  }
  const work=await projectWeekRows(c,user.id,projectId,weekStart,{includeSubmitted:true});
  if(!work.length)fail(409,'Bu proje ve hafta için tamamlanmış saat henüz yok.');
  if(work.some(r=>r.work_date>todayAmsterdam()))fail(409,'Gelecekteki çalışma saatleri imzalanamaz.');
  const workRows=signedRows(work);
  const old=await c.one('SELECT id,revision,signer_name FROM week_signatures WHERE user_id=? AND project_id=? AND week_start=?',[user.id,projectId,weekStart]);
  // Signer sees this exact project, worker and work snapshot; never bind a signature to a newer unseen version.
  const previewHash=createHash('sha256').update('signature-preview-v1:'+JSON.stringify([user.id,user.name,project.id,project.code,project.name,project.city,weekStart,workRows,old?.revision??null])).digest('hex');
  return {project,workerName:user.name,workRows,previewHash,old,drafts:all.filter(r=>r.status==='draft'),work};
}
async function periodSignaturePreview(c,user,projectId,startDate,endDate){
  periodBounds(startDate,endDate,todayAmsterdam());
  const project=await c.one('SELECT id,code,name,city FROM projects WHERE id=?',[projectId]);
  if(!project)fail(422,'Proje bulunamadı.');
  const all=await c.query("SELECT * FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled'",[user.id,projectId,startDate,endDate]);
  if(all.some(r=>!r.end||r.status==='rejected'))fail(409,'Önce seçilen dönemdeki eksik veya iade edilmiş saatleri tamamlayın.');
  for(const row of all.filter(r=>['draft','submitted'].includes(r.status))){
    await validateReviewWork(c,row,{workDate:row.work_date,projectId:row.project_id,start:row.start,end:row.end,breakMinutes:Number(row.break_minutes)});
    if(await c.one('SELECT 1 FROM entry_receipts e JOIN receipts r ON r.id=e.receipt_id WHERE e.entry_id=? AND r.confirmed=0 LIMIT 1',[row.id]))fail(422,'Bağlı fişleri önce doğrulayın.');
  }
  const work=await projectPeriodRows(c,user.id,projectId,startDate,endDate,{includeSubmitted:true});
  if(!work.length)fail(409,'Seçilen dönem için tamamlanmış saat henüz yok.');
  const snapshotJson=encodeSnapshot({workerId:user.id,workerName:user.name,projectId:project.id,projectCode:project.code,projectName:project.name,projectCity:project.city,startDate,endDate,workRows:signedRows(work)});
  const snapshotSha=signatureHash(snapshotJson);
  const old=await c.one('SELECT id,revision,signer_name FROM period_signatures WHERE user_id=? AND project_id=? AND start_date=? AND end_date=? ORDER BY revision DESC LIMIT 1',[user.id,projectId,startDate,endDate]);
  // Bind the signed preview to exact displayed work and the most recent immutable version.
  const previewHash=signatureHash('period-preview-v1:'+JSON.stringify([snapshotSha,old?.id??null,old?.revision??null]));
  return {snapshotJson,snapshotSha,previewHash,old,drafts:all.filter(r=>r.status==='draft')};
}
async function currentPeriodSignature(c,row,snapshot){
  const incomplete=await c.one("SELECT 1 FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' AND (`end` IS NULL OR status='rejected') LIMIT 1",[row.user_id,row.project_id,row.start_date,row.end_date]);
  if(incomplete)return false;
  const work=await projectPeriodRows(c,row.user_id,row.project_id,row.start_date,row.end_date,{includeSubmitted:true});
  if(!work.length)return false;
  try{
    const current=encodeSnapshot({...snapshot,workerName:row.current_worker,projectCode:row.current_code,projectName:row.current_project,projectCity:row.current_city,workRows:signedRows(work)});
    return signatureHash(current)===row.snapshot_sha256;
  }catch(error){if(error.status!==422)throw error;return false;}
}
function checkedSignatureImage(row){
  const png=Buffer.isBuffer(row.signature_png)?row.signature_png:Buffer.from(row.signature_png);
  return png.length>0&&png.length<=150000&&signatureHash(png)===row.image_sha256?png:null;
}
/** Shared coverage: exact work multisets; never add overlapping signature counts. */
export function uncoveredSignatureRows(work, signedSets){
  const proven=new Map();
  const key=r=>JSON.stringify([r.workDate,r.start,r.end,Number(r.breakMinutes)]);
  for(const rows of signedSets){
    const counts=new Map();
    for(const row of rows){const k=key(row);counts.set(k,(counts.get(k)||0)+1);}
    for(const [k,n] of counts)proven.set(k,Math.max(proven.get(k)||0,n));
  }
  return work.filter(row=>{const k=key(row),n=proven.get(k)||0;if(!n)return true;proven.set(k,n-1);return false;});
}
export async function unsignedProjectWork(c,userId,projectId,week,through){
  if(monday(week)!==week||through<week||through>plusDays(week,6))fail(422,'İmza haftası geçersiz.');
  const work=await projectPeriodRows(c,userId,projectId,week,through,{includeSubmitted:true});
  if(!work.length)return [];
  const incomplete=await c.one("SELECT 1 FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' AND (`end` IS NULL OR status='rejected') LIMIT 1",[userId,projectId,week,through]);
  if(incomplete)return [];
  if(await c.one("SELECT 1 FROM entries e JOIN entry_receipts er ON er.entry_id=e.id JOIN receipts r ON r.id=er.receipt_id WHERE e.user_id=? AND e.project_id=? AND e.work_date BETWEEN ? AND ? AND e.status IN ('draft','submitted') AND r.confirmed=0 LIMIT 1",[userId,projectId,week,through]))return [];
  // A correction is not final until the APK and server both acknowledge it.
  if(await c.one("SELECT 1 FROM work_corrections w JOIN entries e ON e.id=w.entry_id WHERE w.state='prepared' AND e.user_id=? LIMIT 1",[userId]))return [];
  const ranges=await c.query('SELECT s.*,u.name AS current_worker,p.code AS current_code,p.name AS current_project,p.city AS current_city FROM period_signatures s JOIN users u ON u.id=s.user_id JOIN projects p ON p.id=s.project_id WHERE s.user_id=? AND s.project_id=? AND s.start_date<=? AND s.end_date>=? AND NOT EXISTS (SELECT 1 FROM period_signatures n WHERE n.user_id=s.user_id AND n.project_id=s.project_id AND n.start_date=s.start_date AND n.end_date=s.end_date AND n.revision>s.revision) LIMIT 201',[userId,projectId,through,week]);
  if(ranges.length>200)fail(422,'Çok fazla imza dönemi var.');
  const signedSets=[];
  for(const row of ranges){
    const snapshot=readPeriodSnapshot(row);
    if(checkedSignatureImage(row)&&await currentPeriodSignature(c,row,snapshot))signedSets.push(snapshot.workRows);
  }
  const legacy=await c.one('SELECT * FROM week_signatures WHERE user_id=? AND project_id=? AND week_start=?',[userId,projectId,week]);
  if(legacy&&checkedSignatureImage(legacy)){
    const full=await projectWeekRows(c,userId,projectId,week,{includeSubmitted:true});
    const unfinished=await c.one("SELECT 1 FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' AND (`end` IS NULL OR status='rejected') LIMIT 1",[userId,projectId,week,plusDays(week,6)]);
    if(!unfinished&&validWorkDigest(full,legacy.work_hash))signedSets.push(signedRows(full));
  }
  return uncoveredSignatureRows(signedRows(work),signedSets);
}
async function pdfSignatureBundle(c,projectId,week){
  const end=plusDays(week,6),signatures=[];
  // Only latest revision per exact period. Older evidence remains in the history API.
  const ranges=await c.query('SELECT s.*,u.name AS current_worker,p.code AS current_code,p.name AS current_project,p.city AS current_city,l.source_worker AS linked_worker FROM period_signatures s JOIN users u ON u.id=s.user_id JOIN projects p ON p.id=s.project_id LEFT JOIN apk_worker_links l ON l.user_id=s.user_id WHERE s.project_id=? AND s.start_date<=? AND s.end_date>=? AND NOT EXISTS (SELECT 1 FROM period_signatures n WHERE n.user_id=s.user_id AND n.project_id=s.project_id AND n.start_date=s.start_date AND n.end_date=s.end_date AND n.revision>s.revision) ORDER BY s.user_id,s.start_date,s.end_date,s.id LIMIT 41',[projectId,end,week]);
  const legacy=await c.query('SELECT s.*,u.name AS current_worker,p.code AS current_code,p.name AS current_project,p.city AS current_city,l.source_worker AS linked_worker FROM week_signatures s JOIN users u ON u.id=s.user_id JOIN projects p ON p.id=s.project_id LEFT JOIN apk_worker_links l ON l.user_id=s.user_id WHERE s.project_id=? AND s.week_start=? ORDER BY s.user_id LIMIT 41',[projectId,week]);
  if(ranges.length+legacy.length>40)fail(422,'Bir PDF için çok fazla imza var.');
  const pack=(row,snapshot,valid,png,kind)=>({
    id:row.id,kind,workerId:row.user_id,workerName:snapshot.workerName,linkedWorker:row.linked_worker,
    projectId,projectCode:snapshot.projectCode,projectName:snapshot.projectName,projectCity:snapshot.projectCity,
    startDate:snapshot.startDate,endDate:snapshot.endDate,signerName:row.signer_name,signedAt:row.signed_at,
    revision:row.revision,valid,sha256:row.image_sha256,
    workRows:valid?snapshot.workRows:[],imageBase64:valid?png.toString('base64'):null
  });
  for(const row of ranges){
    const snapshot=readPeriodSnapshot(row);
    if(!snapshot.workRows.some(r=>r.workDate>=week&&r.workDate<=end))continue;
    const png=checkedSignatureImage(row);
    const valid=!!png&&await currentPeriodSignature(c,row,snapshot);
    signatures.push(pack(row,snapshot,valid,png,'period'));
  }
  for(const row of legacy){
    const work=await projectWeekRows(c,row.user_id,projectId,week,{includeSubmitted:true});
    const incomplete=await c.one("SELECT 1 FROM entries WHERE user_id=? AND project_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' AND (`end` IS NULL OR status='rejected') LIMIT 1",[row.user_id,projectId,week,end]);
    const png=checkedSignatureImage(row);
    const valid=!!png&&!incomplete&&validWorkDigest(work,row.work_hash);
    signatures.push(pack(row,{workerName:row.current_worker,projectCode:row.current_code,projectName:row.current_project,
      projectCity:row.current_city,startDate:week,endDate:end,workRows:signedRows(work)},valid,png,'legacy-week'));
  }
  const result={projectId,weekStart:week,signatures};
  // Keep the entire coherent response inside the APK's 8 MiB transport cap.
  if(Buffer.byteLength(JSON.stringify(result))>7*1024*1024)fail(422,'İmza paketi çok büyük; ayrı dönem belgesi gerekli.');
  return result;
}
const periodSignatureProjection='SELECT s.id,s.user_id,s.project_id,s.start_date,s.end_date,s.signer_name,s.snapshot_json,s.snapshot_sha256,s.image_sha256,s.revision,s.signed_at,u.name AS current_worker,p.code AS current_code,p.name AS current_project,p.city AS current_city,NOT EXISTS (SELECT 1 FROM period_signatures n WHERE n.user_id=s.user_id AND n.project_id=s.project_id AND n.start_date=s.start_date AND n.end_date=s.end_date AND n.revision>s.revision) AS is_latest FROM period_signatures s JOIN users u ON u.id=s.user_id JOIN projects p ON p.id=s.project_id';
async function periodSignatureJson(c,row){
  const snapshot=readPeriodSnapshot(row);
  const valid=Number(row.is_latest)===1&&await currentPeriodSignature(c,row,snapshot);
  return {id:row.id,...snapshot,signerName:row.signer_name,signedAt:row.signed_at,revision:row.revision,sha256:row.image_sha256,valid,superseded:Number(row.is_latest)!==1};
}
async function periodSignatureList(c,from,to,userId=null){
  validDate(from);validDate(to);
  if(from>to||Date.parse(to)-Date.parse(from)>370*86400000)fail(422,'İmza dönemi geçersiz.');
  const rows=await c.query(periodSignatureProjection+' WHERE s.start_date<=? AND s.end_date>=?'+(userId?' AND s.user_id=?':'')+' ORDER BY s.start_date DESC,s.end_date DESC,s.revision DESC,s.id LIMIT 201',userId?[to,from,userId]:[to,from]);
  if(rows.length>200)fail(422,'Daha kısa bir imza dönemi seçin.');
  const signatures=[];
  for(const row of rows)signatures.push(await periodSignatureJson(c,row));
  return {signatures};
}
async function imageAsPng(base64) {
  if(typeof base64!=='string'||base64.length>300000||base64.length<100)fail(422,'İmza verisi geçersiz.');
  if(!/^data:image\/png;base64,[A-Za-z0-9+/]+={0,2}$/.test(base64))fail(422,'İmza PNG biçiminde olmalı.');
  const raw=Buffer.from(base64.slice('data:image/png;base64,'.length),'base64');
  if(raw.length>150000||raw.length<70||raw.toString('base64')!==base64.slice('data:image/png;base64,'.length)) fail(422,'İmza görüntüsü hatalı.');
  // Never trust a user-provided image signature merely because it claims PNG.
  const sharp=(await import('sharp')).default;
  let metadata;
  try { metadata=await sharp(raw,{limitInputPixels:1200000}).metadata(); }
  catch{fail(422,'İmza resmi açılamadı.');}
  if(metadata.format!=='png'||!metadata.width||!metadata.height||metadata.width>1600||metadata.height>750)fail(422,'İmza boyutu desteklenmiyor.');
  const normalized=await sharp(raw).resize(800,300,{fit:'inside',withoutEnlargement:true})
    .flatten({background:'#ffffff'}).png({compressionLevel:9}).toBuffer();
  return normalized;
}
export function registerPeopleApis({app,db,config,read,write,getUser,mutate}) {
  read('get','/api/calendar',false,async(req,user)=>{
    const start=validDate(req.query.start),end=validDate(req.query.end);
    if(start>end || (new Date(end)-new Date(start))>370*86400000) fail(422,'Takvim aralığı geçersiz.');
    const leaves=await db.query("SELECT * FROM leave_requests WHERE user_id=? AND end_date>=? AND start_date<=? AND status!='cancelled' ORDER BY start_date", [user.id,start,end]);
    const absences=await db.query('SELECT work_date FROM absences WHERE user_id=? AND work_date BETWEEN ? AND ?',[user.id,start,end]);
    return {leaves:leaves.map(reportLeave),absences:absences.map(r=>r.work_date)};
  });
  // Admin-only, bounded read of team calendar. Never return credentials or draft receipts.
  read('get','/api/admin/calendar',true,async(req)=>{
    const start=validDate(req.query.start),end=validDate(req.query.end);
    if(start>end||(new Date(end)-new Date(start))>30*86400000)fail(422,'Ekip takvimi en fazla 31 gün gösterebilir.');
    const users=await db.query("SELECT u.id,u.name,u.active,l.source_worker FROM users u LEFT JOIN apk_worker_links l ON l.user_id=u.id WHERE u.role='employee' OR l.user_id IS NOT NULL ORDER BY u.name,u.id LIMIT 501");
    if(users.length>500)fail(422,'Ekip hesabı sayısı takvim sınırını aştı.');
    const leaves=await db.query("SELECT l.*,u.name AS worker_name FROM leave_requests l JOIN users u ON u.id=l.user_id WHERE l.end_date>=? AND l.start_date<=? AND l.status IN ('submitted','approved') ORDER BY l.start_date,u.name,l.id LIMIT 2001",[start,end]);
    const absences=await db.query('SELECT a.user_id,a.work_date,u.name AS worker_name FROM absences a JOIN users u ON u.id=a.user_id WHERE a.work_date BETWEEN ? AND ? ORDER BY a.work_date,u.name,a.user_id LIMIT 2001',[start,end]);
    if(leaves.length>2000||absences.length>2000)fail(422,'Daha kısa bir takvim aralığı seçin.');
    return {workers:users.map(u=>({id:u.id,name:u.name,active:!!u.active,sourceWorker:u.source_worker||''})),
      leaves:leaves.map(r=>({...reportLeave(r),workerName:r.worker_name})),
      absences:absences.map(r=>({userId:r.user_id,workerName:r.worker_name,workDate:r.work_date}))};
  });
  // Resolve by the exact persisted APK link, not a guessed employee name.
  read('get','/api/admin/worker-history',true,async(req)=>{
    const start=validDate(req.query.start),end=validDate(req.query.end);
    if(start>end||(new Date(end)-new Date(start))>30*86400000)fail(422,'Geçmiş aralığı en fazla 31 gün olabilir.');
    if(typeof req.query.worker!=='string'||!req.query.worker.trim()||req.query.worker.length>100)fail(422,'Çalışan seçimi geçersiz.');
    const user=await db.one('SELECT u.id,u.name,l.source_worker FROM apk_worker_links l JOIN users u ON u.id=l.user_id WHERE l.source_worker=?',[req.query.worker]);
    if(!user||user.source_worker!==req.query.worker)return {linked:false,leaves:[],receipts:[]};
    const leaves=await db.query('SELECT * FROM leave_requests WHERE user_id=? AND start_date<=? AND end_date>=? ORDER BY start_date,id LIMIT 501',[user.id,end,start]);
    const receipts=await db.query("SELECT r.id,r.receipt_date,r.amount_cents,r.category,r.status,r.confirmed,p.code AS project_code,p.name AS project_name,p.city AS project_city FROM receipts r LEFT JOIN projects p ON p.id=r.project_id WHERE r.user_id=? AND r.receipt_date BETWEEN ? AND ? AND r.status IN ('submitted','approved','imported') ORDER BY r.receipt_date,r.id LIMIT 501",[user.id,start,end]);
    if(leaves.length>500||receipts.length>500)fail(422,'Daha kısa bir geçmiş aralığı seçin.');
    return {linked:true,workerId:user.id,leaves:leaves.map(reportLeave),receipts:receipts.map(r=>({
      id:r.id,date:r.receipt_date,amount:r.amount_cents===null?null:Number(r.amount_cents)/100,category:r.category,status:r.status,
      confirmed:!!r.confirmed,project:[r.project_city,r.project_code,r.project_name].filter(Boolean).join(' · ')
    }))};
  });
  read('get','/api/leave',false,async(_req,user)=>{
    const rows=await db.query('SELECT * FROM leave_requests WHERE user_id=? ORDER BY start_date DESC LIMIT 200',[user.id]);
    return {requests:rows.map(reportLeave)};
  });
  write('post','/api/leave',schemas.leave,false,async(_req,p,c,user)=>{
    normalLeave(p.startDate,p.endDate,p.kind);
    const matching=await c.one('SELECT * FROM leave_requests WHERE user_id=? AND client_id=?',[user.id,p.clientId]);
    if(matching)return {request:reportLeave(matching)};
    const overlap=await c.one("SELECT id FROM leave_requests WHERE user_id=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1",[user.id,p.endDate,p.startDate]);
    if(overlap)fail(409,'Bu tarihlerde zaten bir izin talebi bulunuyor.');
    const hasWork=await c.one("SELECT id FROM entries WHERE user_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' LIMIT 1",[user.id,p.startDate,p.endDate]);
    if((hasWork||await c.one("SELECT id FROM whatsapp_work_requests WHERE user_id=? AND work_date BETWEEN ? AND ? AND status IN ('open','submitted') LIMIT 1",[user.id,p.startDate,p.endDate])) && p.kind==='off')fail(409,'Bu dönemde çalışma kaydı var. İzin talebi açmadan önce kontrol edin.');
    const id=newId(),stamp=nowIso();
    await c.execute('INSERT INTO leave_requests(id,client_id,user_id,start_date,end_date,kind,note,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',
      [id,p.clientId,user.id,p.startDate,p.endDate,p.kind,p.note,'submitted',stamp,stamp]);
    await db.audit(c,user.id,'leave_requested',id,{start:p.startDate,end:p.endDate,kind:p.kind});
    const created=await c.one('SELECT * FROM leave_requests WHERE id=?',[id]);
    await enqueueLeaveRequest(c,config,created,stamp);
    return {request:reportLeave(created)};
  });
  write('put','/api/leave/:id',schemas.leave,false,async(req,p,c,user)=>{
    normalLeave(p.startDate,p.endDate,p.kind);
    const row=await c.one('SELECT * FROM leave_requests WHERE id=? AND user_id=?',[req.params.id,user.id]);
    if(!row)fail(404,'İzin bulunamadı.');
    if(!['submitted','approved','rejected'].includes(row.status)||row.revision!==p.revision)fail(409,'İzin değişmiş veya iptal edilmiş.');
    if(row.client_id!==p.clientId)fail(409,'Talep kimliği değiştirilemez.');
    if(await c.one("SELECT id FROM leave_requests WHERE user_id=? AND id!=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1",[user.id,row.id,p.endDate,p.startDate]))fail(409,'Bu tarihlerde başka izin var.');
    // Changed approved leave returns to review, preserving the previous decision in audit.
    const stamp=nowIso();
    await c.execute("UPDATE leave_requests SET start_date=?,end_date=?,kind=?,note=?,status='submitted',decision_note='',decided_by=NULL,decided_at=NULL,revision=revision+1,updated_at=? WHERE id=?",[p.startDate,p.endDate,p.kind,p.note,stamp,row.id]);
    await db.audit(c,user.id,'leave_changed',row.id,{previousStatus:row.status,previousStart:row.start_date,previousEnd:row.end_date,previousKind:row.kind,previousDecision:row.decision_note,previousDecidedBy:row.decided_by});
    const updated=await c.one('SELECT * FROM leave_requests WHERE id=?',[row.id]);
    if(row.status==='submitted')await advanceQueuedLeaveRequest(c,updated,stamp);
    else await enqueueLeaveRequest(c,config,updated,stamp);
    return {request:reportLeave(updated)};
  });
  write('delete','/api/leave/:id',schemas.leaveCancel,false,async(req,p,c,user)=>{
    const row=await c.one('SELECT * FROM leave_requests WHERE id=? AND user_id=?',[req.params.id,user.id]);
    if(!row)fail(404,'İzin bulunamadı.');
    if(row.revision!==p.revision||!['submitted','approved','rejected'].includes(row.status)) fail(409,'İzin değişmiş veya zaten iptal edilmiş.');
    await c.execute("UPDATE leave_requests SET status='cancelled',revision=revision+1,updated_at=? WHERE id=?",[nowIso(),row.id]);
    await db.audit(c,user.id,'leave_cancelled',row.id,{previousStatus:row.status,previousStart:row.start_date,previousEnd:row.end_date});
    return {ok:true};
  });
  read('get','/api/admin/leave',true,async()=>{
    const rows=await db.query("SELECT l.*,u.name AS worker_name FROM leave_requests l JOIN users u ON u.id=l.user_id WHERE l.status='submitted' ORDER BY l.start_date LIMIT 500");
    return {requests:rows.map(r=>({...reportLeave(r),workerName:r.worker_name}))};
  });
  read('get','/api/admin/leave/:id',true,async req=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Bekleyen izin talebi bulunamadı.');
    const row=await db.one("SELECT l.*,u.name AS worker_name FROM leave_requests l JOIN users u ON u.id=l.user_id WHERE l.id=? AND l.status='submitted'",[req.params.id]);
    if(!row)fail(404,'Bekleyen izin talebi bulunamadı.');
    return {request:{...reportLeave(row),workerName:row.worker_name}};
  });
  write('post','/api/admin/leave/:id/decide',schemas.leaveDecision,true,async(req,p,c,admin)=>{
    if(!['approved','rejected'].includes(p.decision))fail(422,'Karar geçersiz.');
    const row=await c.one('SELECT * FROM leave_requests WHERE id=?',[req.params.id]);
    if(!row)fail(404,'İzin talebi bulunamadı.');
    if(row.revision!==p.revision || row.status!=='submitted')fail(409,'İzin değişmiş, listeyi yenileyin.');
    if(p.decision==='approved'){
      const site=await c.one("SELECT id FROM entries WHERE user_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' LIMIT 1",[row.user_id,row.start_date,row.end_date]);
      const apk=await c.one('SELECT source_id FROM apk_work WHERE user_id=? AND work_date BETWEEN ? AND ? LIMIT 1',[row.user_id,row.start_date,row.end_date]);
      if(site||apk||await c.one("SELECT id FROM whatsapp_work_requests WHERE user_id=? AND work_date BETWEEN ? AND ? AND status IN ('open','submitted') LIMIT 1",[row.user_id,row.start_date,row.end_date]))fail(409,'İzin döneminde çalışma var. Çakışmayı önce Werkbon’da çözün.');
    }
    const stamp=nowIso();
    await c.execute('UPDATE leave_requests SET status=?,decision_note=?,decided_by=?,decided_at=?,revision=revision+1,updated_at=? WHERE id=?',
      [p.decision,p.reason,admin.id,stamp,stamp,row.id]);
    const updated=await c.one('SELECT * FROM leave_requests WHERE id=?',[row.id]);
    await enqueueLeaveDecision(c,config,updated,stamp);
    await db.audit(c,admin.id,'leave_decided',row.id,{decision:p.decision});
    return {request:reportLeave(updated)};
  });
  // New range endpoints are additive. Legacy week signatures remain readable and unchanged.
  read('get','/api/period-signatures/preview',false,async(req,user)=>{
    const preview=await db.transaction(async c=>{
      await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
      return periodSignaturePreview(c,user,req.query.projectId,req.query.startDate,req.query.endDate);
    });
    return {snapshot:JSON.parse(preview.snapshotJson),previewHash:preview.previewHash,
      previous:preview.old?{id:preview.old.id,revision:preview.old.revision,signerName:preview.old.signer_name}:null};
  });
  write('post','/api/period-signatures',schemas.periodSignature,false,async(_req,p,c,user)=>{
    const preview=await periodSignaturePreview(c,user,p.projectId,p.startDate,p.endDate);
    if((preview.old?.revision??null)!==p.revision||preview.previewHash!==p.previewHash)
      fail(409,'Saatler veya imza değişti. Güncel belgeyi yeniden açıp imzalatın.');
    const png=await imageAsPng(p.imageBase64),sha=signatureHash(png),id=newId(),stamp=nowIso(),revision=(preview.old?.revision??0)+1;
    const signerName=nonBlank(p.signerName);
    // Append only: a newer version never replaces or deletes the old signed evidence.
    await c.execute('INSERT INTO period_signatures(id,user_id,project_id,start_date,end_date,signer_name,signature_png,image_sha256,snapshot_json,snapshot_sha256,revision,signed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',
      [id,user.id,p.projectId,p.startDate,p.endDate,signerName,png,sha,preview.snapshotJson,preview.snapshotSha,revision,stamp]);
    for(const row of preview.drafts){
      await c.execute("UPDATE entries SET status='submitted',revision=revision+1,updated_at=? WHERE id=? AND status='draft'",[stamp,row.id]);
      await db.audit(c,user.id,'entry_submitted_with_signature',row.id,{signatureId:id});
      await recordManagerWork(c,config,row,{...row,user_id:user.id,status:'submitted',revision:Number(row.revision)+1},stamp);
    }
    await db.audit(c,user.id,'period_signed',id,{startDate:p.startDate,endDate:p.endDate,project:p.projectId,revision});
    await enqueueSignatureReceived(c,config,{id,user_id:user.id,revision},stamp);
    return {ok:true,id,revision,submittedDrafts:preview.drafts.length};
  });
  read('get','/api/period-signatures',false,async(req,user)=>
    db.transaction(c=>periodSignatureList(c,req.query.from,req.query.to,user.id)));
  read('get','/api/admin/period-signatures',true,async(req)=>
    db.transaction(c=>periodSignatureList(c,req.query.from,req.query.to)));
  read('get','/api/admin/period-signatures/:id',true,async req=>db.transaction(async c=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'İmza bulunamadı.');
    const row=await c.one(periodSignatureProjection+' WHERE s.id=?',[req.params.id]);
    if(!row)fail(404,'İmza bulunamadı.');
    return {signature:await periodSignatureJson(c,row)};
  }));
  app.get('/api/admin/period-signatures/:id/image',async(req,res)=>{
    await getUser(req,db,true);
    const row=await db.one('SELECT * FROM period_signatures WHERE id=?',[req.params.id]);
    if(!row)fail(404,'İmza bulunamadı.');
    readPeriodSnapshot(row);
    const data=Buffer.isBuffer(row.signature_png)?row.signature_png:Buffer.from(row.signature_png);
    if(signatureHash(data)!==row.image_sha256)fail(503,'İmzanın bütünlüğü doğrulanamadı.');
    res.type('image/png').set('Cache-Control','no-store').send(data);
  });
  read('get','/api/signatures',false,async(req,user)=>{
    const from=validDate(req.query.from),to=validDate(req.query.to);
    if(from>to||(new Date(to)-new Date(from))>370*86400000)fail(422,'İmza dönemi geçersiz.');
    const rows=await db.query('SELECT s.id,s.user_id,s.project_id,s.week_start,s.signer_name,s.image_sha256,s.work_hash,s.revision,s.signed_at FROM week_signatures s WHERE s.user_id=? AND s.week_start BETWEEN ? AND ?',[user.id,from,to]);
    const result=[];
    for(const r of rows){
      const work=await projectWeekRows(db,user.id,r.project_id,r.week_start,{includeSubmitted:true});
      result.push({id:r.id,projectId:r.project_id,weekStart:r.week_start,signerName:r.signer_name,
        signedAt:r.signed_at,revision:r.revision,valid:validWorkDigest(work,r.work_hash)});
    }
    return {signatures:result};
  });
  read('get','/api/signatures/preview',false,async(req,user)=>{
    const preview=await db.transaction(async c=>{
      await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
      return signaturePreview(c,user,req.query.projectId,req.query.weekStart);
    });
    return {project:preview.project,workerName:preview.workerName,workRows:preview.workRows,previewHash:preview.previewHash,
      previous:preview.old?{id:preview.old.id,revision:preview.old.revision,signerName:preview.old.signer_name}:null};
  });
  write('put','/api/signatures',schemas.signature,false,async(_req,p,c,user)=>{
    const preview=await signaturePreview(c,user,p.projectId,p.weekStart);
    const old=preview.old;
    if((old?.revision??null)!==p.revision||preview.previewHash!==p.previewHash)fail(409,'Saatler veya imza değişti. Güncel belgeyi yeniden açıp imzalatın.');
    const png=await imageAsPng(p.imageBase64),sha=createHash('sha256').update(png).digest('hex');
    const hash=workDigest(preview.work),stamp=nowIso(),id=old?.id||newId(),name=nonBlank(p.signerName);
    // Completing a client-signed draft submits it. It is not a manager approval or a fiscal invoice.
    for(const row of preview.drafts){
      await c.execute("UPDATE entries SET status='submitted',revision=revision+1,updated_at=? WHERE id=? AND status='draft'",[stamp,row.id]);
      await db.audit(c,user.id,'entry_submitted_with_signature',row.id,{signatureId:id});
    }
    if(old)await c.execute('UPDATE week_signatures SET signer_name=?,signature_png=?,image_sha256=?,work_hash=?,revision=revision+1,signed_at=? WHERE id=?',
      [name,png,sha,hash,stamp,id]);
    else await c.execute('INSERT INTO week_signatures(id,user_id,project_id,week_start,signer_name,signature_png,image_sha256,work_hash,signed_at) VALUES(?,?,?,?,?,?,?,?,?)',
      [id,user.id,p.projectId,p.weekStart,name,png,sha,hash,stamp]);
    await db.audit(c,user.id,'week_signed',id,{week:p.weekStart,project:p.projectId});
    return {ok:true,id,revision:old?old.revision+1:1,submittedDrafts:preview.drafts.length};
  });
  write('delete','/api/signatures/:id',schemas.signatureDelete,false,async(req,p,c,user)=>{
    const row=await c.one('SELECT * FROM week_signatures WHERE id=? AND user_id=?',[req.params.id,user.id]);
    if(!row)fail(404,'İmza bulunamadı.');
    if(row.revision!==p.revision)fail(409,'İmza değişmiş, yeniden açın.');
    await c.execute('DELETE FROM week_signatures WHERE id=?',[row.id]);
    await db.audit(c,user.id,'week_signature_deleted',row.id);
    return {ok:true};
  });
  read('get','/api/admin/signatures',true,async(req)=>{
    const from=validDate(req.query.from),to=validDate(req.query.to);
    if(from>to||(new Date(to)-new Date(from))>370*86400000)fail(422,'İmza dönemi geçersiz.');
    const rows=await db.query('SELECT s.id,s.user_id,s.project_id,s.week_start,s.signer_name,s.image_sha256,s.work_hash,s.revision,s.signed_at,u.name AS worker_name,p.code AS project_code,p.name AS project_name,p.city AS project_city FROM week_signatures s JOIN users u ON u.id=s.user_id JOIN projects p ON p.id=s.project_id WHERE s.week_start BETWEEN ? AND ? ORDER BY s.week_start DESC',[from,to]);
    const result=[];
    for(const r of rows){
      const work=await projectWeekRows(db,r.user_id,r.project_id,r.week_start,{includeSubmitted:true});
      result.push({id:r.id,workerId:r.user_id,workerName:r.worker_name,projectId:r.project_id,
        projectCode:r.project_code,projectName:r.project_name,projectCity:r.project_city,weekStart:r.week_start,
        signerName:r.signer_name,signedAt:r.signed_at,sha256:r.image_sha256,
        valid:validWorkDigest(work,r.work_hash)});
    }
    return {signatures:result};
  });
  // V2 keeps the legacy endpoint compatible but returns exact period evidence for the new APK.
  read('get','/api/admin/signatures/pdf-v2',true,async(req)=>{
    const week=validDate(req.query.weekStart),key=req.query.projectKey;
    if(monday(week)!==week||typeof key!=='string'||! /^[a-f0-9]{64}$/.test(key))fail(422,'İmza projesi veya haftası geçersiz.');
    return db.transaction(async c=>{
      const project=await c.one('SELECT project_id FROM apk_project_links WHERE source_key=?',[key]);
      if(!project)fail(409,'İmza projesi eşitlenmemiş.');
      return pdfSignatureBundle(c,project.project_id,week);
    });
  });
  // One consistent read of the signed work, metadata and image for a single APK project/week.
  // The phone compares these rows with its own local records before creating a signed PDF.
  read('get','/api/admin/signatures/pdf',true,async(req)=>{
    const week=validDate(req.query.weekStart), key=req.query.projectKey;
    if(monday(week)!==week||typeof key!=='string'||! /^[a-f0-9]{64}$/.test(key))fail(422,'İmza projesi veya haftası geçersiz.');
    return db.transaction(async c=>{
      const project=await c.one('SELECT project_id FROM apk_project_links WHERE source_key=?',[key]);
      if(!project)return {signatures:[]};
      const rows=await c.query('SELECT s.*,u.name AS worker_name FROM week_signatures s JOIN users u ON u.id=s.user_id WHERE s.project_id=? AND s.week_start=? ORDER BY s.user_id LIMIT 41',[project.project_id,week]);
      if(rows.length>40)fail(422,'Bir PDF için çok fazla imza var.');
      const signatures=[];
      for(const row of rows){
        const work=await projectWeekRows(c,row.user_id,row.project_id,week);
        const png=Buffer.isBuffer(row.signature_png)?row.signature_png:Buffer.from(row.signature_png);
        const valid=validWorkDigest(work,row.work_hash)&&createHash('sha256').update(png).digest('hex')===row.image_sha256;
        signatures.push({id:row.id,workerId:row.user_id,workerName:row.worker_name,signerName:row.signer_name,
          signedAt:row.signed_at,revision:row.revision,valid,sha256:row.image_sha256,
          workRows:valid?signedRows(work):[],imageBase64:valid?png.toString('base64'):null});
      }
      return {signatures};
    });
  });
  app.get('/api/admin/signatures/:id/image',async(req,res)=>{
    await getUser(req,db,true);
    const row=await db.one('SELECT signature_png,image_sha256 FROM week_signatures WHERE id=?',[req.params.id]);
    if(!row)fail(404,'İmza bulunamadı.');
    const data=Buffer.isBuffer(row.signature_png)?row.signature_png:Buffer.from(row.signature_png);
    if(createHash('sha256').update(data).digest('hex')!==row.image_sha256)fail(503,'İmzanın bütünlüğü doğrulanamadı.');
    res.type('image/png').set('Cache-Control','no-store').send(data);
  });
}
