import {amountCents, body, fail, nonBlank, receiptJson, validDate} from './api-support.mjs';
import {newId, nowIso} from './auth.mjs';

const id=v=>typeof v==='string'&&/^[a-f0-9]{32}$/.test(v);
const hash=v=>typeof v==='string'&&/^[a-f0-9]{64}$/.test(v);
const validRevision=v=>Number.isInteger(v)&&v>=1&&v<2147483647;
const string=(min,max)=>({type:'string',min,max});
const optional=descriptor=>({...descriptor,optional:true});
export const receiptCorrectionSchema={
  revision:{type:'integer',min:1,max:2147483646}, action:string(4,6), photoSha256:string(64,64),
  reason:{...string(0,500),default:''},
  amount:optional({type:'number'}), receiptDate:optional(string(10,10)), projectId:optional(string(32,32)),
  category:optional(string(1,100))
};
const editFields=['amount','receiptDate','projectId','category'];
function changeFromPayload(p){
  if(!validRevision(p.revision)||!hash(p.photoSha256)||!['edit','cancel'].includes(p.action))
    fail(422,'Fiş düzeltme kimliği geçersiz.');
  const result={action:p.action,revision:p.revision,photoSha256:p.photoSha256,reason:p.reason.trim()};
  if(p.action==='cancel'){
    if(editFields.some(k=>Object.hasOwn(p,k)))fail(422,'İptal için yeni fiş bilgisi gönderilemez.');
    result.reason=nonBlank(p.reason);
  }else{
    if(editFields.some(k=>!Object.hasOwn(p,k))||!id(p.projectId))fail(422,'Fiş düzeltme alanları eksik.');
    validDate(p.receiptDate);
    Object.assign(result,{amount:p.amount,receiptDate:p.receiptDate,projectId:p.projectId,category:nonBlank(p.category)});
    amountCents(p.amount);
  }
  return result;
}
async function photoHash(c,receiptId){
  const files=await c.query('SELECT kind,sha256 FROM receipt_files WHERE receipt_id=?',[receiptId]);
  const normalized=files.find(f=>f.kind==='normalized'),original=files.find(f=>f.kind==='original');
  if(!normalized||!original||!hash(normalized.sha256)||!hash(original.sha256))fail(409,'Fiş görseli veya orijinali eksik.');
  return normalized.sha256;
}
function originalFromRow(row,photoSha256){
  return {id:row.id,workerId:row.user_id,projectId:row.project_id,receiptDate:row.receipt_date,
    amountCents:Number(row.amount_cents),category:row.category,revision:Number(row.revision),
    status:row.status,photoSha256};
}
function validateOriginal(o){
  if(!o||Object.keys(o).length!==9||!id(o.id)||!id(o.workerId)||!id(o.projectId)||
    !validRevision(o.revision)||!hash(o.photoSha256)||!['approved','imported'].includes(o.status)||
    !Number.isSafeInteger(o.amountCents)||o.amountCents<=0||o.amountCents>100000000||
    typeof o.category!=='string'||!o.category.trim()||o.category.length>100)
    fail(422,'Eski fiş bilgisi geçersiz.');
  validDate(o.receiptDate);
}
export function decodeReceiptCorrection(row){
  if(!row||!id(row.id)||!id(row.receipt_id)||!id(row.actor_id)||!validRevision(row.receipt_revision)||
    !['prepared','completed','abandoned'].includes(row.state))fail(422,'Fiş düzeltme kaydı geçersiz.');
  let original,change;
  try {
    original=JSON.parse(row.original_json);
    validateOriginal(original);
    change=changeFromPayload(body(JSON.parse(row.change_json),receiptCorrectionSchema));
  }catch{fail(422,'Fiş düzeltme belgesi okunamadı.');}
  if(original.id!==row.receipt_id||original.revision!==row.receipt_revision||
    change.revision!==original.revision||change.photoSha256!==original.photoSha256||change.action!==row.action)
    fail(422,'Fiş düzeltme kaydı uyuşmuyor.');
  return {id:row.id,state:row.state,original,change,createdAt:row.created_at,updatedAt:row.updated_at};
}
export async function pendingReceiptCorrection(c,receiptId){
  const row=await c.one("SELECT * FROM receipt_corrections WHERE receipt_id=? AND state='prepared' ORDER BY receipt_revision DESC LIMIT 1",[receiptId]);
  return row?decodeReceiptCorrection(row):null;
}
export async function receiptCorrectionLookup(c,row){
  if(!['approved','imported'].includes(row.status)||!Number(row.confirmed))fail(409,'Fiş onaylı veya aktarılmış değil.');
  return {receipt:await receiptJson(c,row),photoSha256:await photoHash(c,row.id),
    correction:await pendingReceiptCorrection(c,row.id),blockedReason:await linkedReceiptReason(c,row.id)};
}
async function linkedReceiptReason(c,id){
  return await c.one('SELECT 1 FROM entry_receipts WHERE receipt_id=?',[id])
    ? 'Fiş bir çalışma kaydına bağlı. Önce bağlı belge ve çalışma düzeltmesini değerlendirin.' : null;
}
async function guardChange(c,receipt,change){
  // Never detach previously linked evidence silently.
  const reason=await linkedReceiptReason(c,receipt.id);
  if(reason)fail(409,reason);
  if(change.action==='edit'&&!await c.one('SELECT id FROM projects WHERE id=? AND (active=1 OR id=?)',[change.projectId,receipt.project_id]))
    fail(422,'Etkin bir proje seçin.');
}
function matchesCompleted(row,correction,photo){
  const {original:o,change:p}=correction;
  if(!row||row.id!==o.id||row.user_id!==o.workerId||row.revision!==o.revision+1||
    !Number(row.confirmed)||photo!==o.photoSha256)return false;
  return p.action==='cancel'
    ?row.status==='cancelled'&&row.project_id===o.projectId&&row.receipt_date===o.receiptDate&&Number(row.amount_cents)===o.amountCents&&row.category===o.category
    :row.status==='imported'&&row.project_id===p.projectId&&row.receipt_date===p.receiptDate&&Number(row.amount_cents)===amountCents(p.amount)&&row.category===p.category;
}
export async function prepareReceiptCorrection(c,db,admin,row,payload){
  const change=changeFromPayload(payload);
  const old=await c.one('SELECT * FROM receipt_corrections WHERE receipt_id=? AND receipt_revision=?',[row.id,change.revision]);
  if(old){
    const correction=decodeReceiptCorrection(old);
    if(JSON.stringify(correction.change)!==JSON.stringify(change))fail(409,'Bu fiş sürümü için başka düzeltme var.');
    if(correction.state==='abandoned')fail(409,'Bu düzeltme iptal edildi. Fişin güncel sürümünü açın.');
    if(correction.state==='completed'&&!matchesCompleted(row,correction,await photoHash(c,row.id)))
      fail(409,'Daha yeni fiş düzeltmesi var. Güncel fişi açın.');
    if(correction.state==='prepared'&&(!Number(row.confirmed)||JSON.stringify(originalFromRow(row,await photoHash(c,row.id)))!==JSON.stringify(correction.original)))
      fail(409,'Hazırlanmış fişin kaynağı değişti.');
    return correction;
  }
  if(!['approved','imported'].includes(row.status)||!Number(row.confirmed)||row.revision!==change.revision)
    fail(409,'Fişin kayıt sürümü değişti. Güncel fişi açın.');
  if(await pendingReceiptCorrection(c,row.id))fail(409,'Bu fiş için yarım kalan düzeltme var.');
  const original=originalFromRow(row,await photoHash(c,row.id));
  validateOriginal(original);
  if(original.photoSha256!==change.photoSha256)fail(409,'Fiş görseli uyuşmuyor.');
  await guardChange(c,row,change);
  const stamp=nowIso();
  const saved={id:newId(),receipt_id:row.id,receipt_revision:row.revision,action:change.action,
    original_json:JSON.stringify(original),change_json:JSON.stringify(change),state:'prepared',
    actor_id:admin.id,created_at:stamp,updated_at:stamp};
  await c.execute('INSERT INTO receipt_corrections(id,receipt_id,receipt_revision,action,original_json,change_json,state,actor_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',Object.values(saved));
  await db.audit(c,admin.id,'receipt_correction_prepared',row.id,{correctionId:saved.id,revision:row.revision,action:change.action});
  return decodeReceiptCorrection(saved);
}
export async function completeReceiptCorrection(c,db,admin,correctionId,revision){
  if(!id(correctionId))fail(404,'Fiş düzeltmesi bulunamadı.');
  const saved=await c.one('SELECT * FROM receipt_corrections WHERE id=?',[correctionId]);
  if(!saved)fail(404,'Fiş düzeltmesi bulunamadı.');
  const correction=decodeReceiptCorrection(saved),{original,change}=correction;
  if(original.revision!==revision)fail(409,'Düzeltme sürümü uyuşmuyor.');
  if(correction.state==='abandoned')fail(409,'İptal edilen düzeltme uygulanamaz.');
  const row=await c.one('SELECT * FROM receipts WHERE id=?',[original.id]),photo=await photoHash(c,original.id);
  if(correction.state==='completed'){
    if(!matchesCompleted(row,correction,photo))fail(409,'Daha yeni fiş düzeltmesi var. Güncel fişi açın.');
    return {correction,receipt:await receiptJson(c,row),photoSha256:photo};
  }
  if(!row||!Number(row.confirmed)||JSON.stringify(originalFromRow(row,photo))!==JSON.stringify(original))
    fail(409,'Eski fiş değişti. Hazırlanmış düzeltme korunuyor.');
  await guardChange(c,row,change);
  const stamp=nowIso();
  if(change.action==='edit'){
    await c.execute("UPDATE receipts SET amount_cents=?,receipt_date=?,project_id=?,category=?,status='imported',revision=revision+1,imported_at=COALESCE(imported_at,?),updated_at=? WHERE id=?",
      [amountCents(change.amount),change.receiptDate,change.projectId,change.category,stamp,stamp,row.id]);
  }else{
    // Do not delete the source row or either immutable image.
    await c.execute("UPDATE receipts SET status='cancelled',revision=revision+1,updated_at=? WHERE id=?",[stamp,row.id]);
  }
  await c.execute("UPDATE receipt_corrections SET state='completed',updated_at=? WHERE id=?",[stamp,correctionId]);
  await db.audit(c,admin.id,'receipt_correction_completed',row.id,{correctionId,original,change});
  const updated=await c.one('SELECT * FROM receipts WHERE id=?',[row.id]);
  return {correction:{...correction,state:'completed',updatedAt:stamp},receipt:await receiptJson(c,updated),photoSha256:photo};
}

function matchesAbandoned(row,o,photo){
  return row&&row.id===o.id&&row.user_id===o.workerId&&row.revision===o.revision+1&&Number(row.confirmed)&&
    (row.status===o.status||o.status==='approved'&&row.status==='imported')&&row.project_id===o.projectId&&
    row.receipt_date===o.receiptDate&&Number(row.amount_cents)===o.amountCents&&row.category===o.category&&photo===o.photoSha256;
}
/** Close an uncertain prepare only while the original ledger is still intact.
 * The APK verifies that its exact original row remains unchanged before calling.
 * A new revision plus a durable abandoned record fences a delayed prepare, even
 * when the original request never reached the server. No financial field or
 * attachment changes, and completed corrections can never be abandoned. */
export async function abandonReceiptCorrection(c,db,admin,row,payload){
  const change=changeFromPayload(payload),photo=await photoHash(c,row.id);
  const old=await c.one('SELECT * FROM receipt_corrections WHERE receipt_id=? AND receipt_revision=?',[row.id,change.revision]);
  let original;
  if(old){
    const op=decodeReceiptCorrection(old);
    if(JSON.stringify(op.change)!==JSON.stringify(change))fail(409,'Bu fiş sürümü başka bir düzeltmeye ait.');
    if(op.state==='completed')fail(409,'Tamamlanan düzeltme iptal edilemez.');
    original=op.original;
    if(op.state==='abandoned'){
      if(!matchesAbandoned(row,original,photo))fail(409,'İptal sonrası fiş değişti. Güncel fişi kontrol edin.');
      return {correction:op,receipt:await receiptJson(c,row),photoSha256:photo};
    }
    if(!Number(row.confirmed)||JSON.stringify(originalFromRow(row,photo))!==JSON.stringify(original))
      fail(409,'Eski fiş değişti. Düzeltme günlüğü korundu.');
  }else{
    if(!['approved','imported'].includes(row.status)||!Number(row.confirmed)||row.revision!==change.revision)
      fail(409,'Fişin sürümü değişti. Bekleyen düzeltme otomatik iptal edilemez.');
    if(await pendingReceiptCorrection(c,row.id))fail(409,'Başka bir fiş düzeltmesi bekliyor.');
    original=originalFromRow(row,photo);
    validateOriginal(original);
    if(photo!==change.photoSha256)fail(409,'Fiş görseli uyuşmuyor.');
  }
  const stamp=nowIso();
  let saved;
  if(old){
    await c.execute("UPDATE receipt_corrections SET state='abandoned',updated_at=? WHERE id=?",[stamp,old.id]);
    saved={...old,state:'abandoned',updated_at:stamp};
  }else{
    // Do not run guardChange: a linked document or inactive target project is
    // precisely why a previously sent but rejected edit may need abandonment.
    saved={id:newId(),receipt_id:row.id,receipt_revision:change.revision,action:change.action,
      original_json:JSON.stringify(original),change_json:JSON.stringify(change),state:'abandoned',
      actor_id:admin.id,created_at:stamp,updated_at:stamp};
    await c.execute('INSERT INTO receipt_corrections(id,receipt_id,receipt_revision,action,original_json,change_json,state,actor_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',Object.values(saved));
  }
  await c.execute('UPDATE receipts SET revision=revision+1,updated_at=? WHERE id=?',[stamp,row.id]);
  await db.audit(c,admin.id,'receipt_correction_abandoned',row.id,{correctionId:saved.id,revision:change.revision});
  const updated=await c.one('SELECT * FROM receipts WHERE id=?',[row.id]);
  if(!matchesAbandoned(updated,original,photo))fail(409,'İptal sonrası eski fiş doğrulanamadı.');
  return {correction:decodeReceiptCorrection(saved),receipt:await receiptJson(c,updated),photoSha256:photo};
}

/** Exact, read-only status for recovery after restoring a local archive.
 * The caller takes the domain transaction lock to read a coherent snapshot.
 * An older operation is never presented as the current result. */
export async function readReceiptCorrection(c,row,revision){
  if(!id(row.id)||!validRevision(revision))fail(422,'Fiş düzeltme sürümü geçersiz.');
  const saved=await c.one('SELECT * FROM receipt_corrections WHERE receipt_id=? AND receipt_revision=?',[row.id,revision]);
  if(!saved)fail(404,'Bu fiş sürümü için doğrulanmış düzeltme yok.');
  const correction=decodeReceiptCorrection(saved),photo=await photoHash(c,row.id);
  const agrees=correction.state==='completed'?matchesCompleted(row,correction,photo):
    correction.state==='abandoned'?matchesAbandoned(row,correction.original,photo):
    Number(row.confirmed)&&JSON.stringify(originalFromRow(row,photo))===JSON.stringify(correction.original);
  if(!agrees)fail(409,'Fiş için daha yeni veya farklı bir kayıt var. Eski düzeltme güncel sonuç olarak kullanılamaz.');
  return {correction,receipt:await receiptJson(c,row),photoSha256:photo};
}
