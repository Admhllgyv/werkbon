import {fail} from './api-support.mjs';

// A coherent, bounded metadata snapshot, called under the domain lock.
// No OCR text, image bytes, worker details, token or financial write.
export async function receiptReconciliation(c,receiptId=null){
  if(receiptId!==null&&(typeof receiptId!=='string'||!/^[a-f0-9]{32}$/.test(receiptId)))fail(404,'Fiş bulunamadı.');
  const limit=5000;
  const rows=await c.query(`SELECT r.id,r.status,r.revision,r.confirmed,r.receipt_date,r.amount_cents,r.category,r.project_id,
    p.code,p.name,l.source_key,l.customer_name,n.sha256 AS normalized_sha,o.sha256 AS original_sha,
    EXISTS(SELECT 1 FROM receipt_corrections rc WHERE rc.receipt_id=r.id AND rc.state='prepared') AS correction_pending,
    EXISTS(SELECT 1 FROM receipt_corrections rc WHERE rc.receipt_id=r.id AND rc.receipt_revision=r.revision-1 AND rc.state='completed' AND rc.action='edit') AS latest_edit
    FROM receipts r LEFT JOIN projects p ON p.id=r.project_id
    LEFT JOIN apk_project_links l ON l.project_id=r.project_id
    LEFT JOIN receipt_files n ON n.receipt_id=r.id AND n.kind='normalized'
    LEFT JOIN receipt_files o ON o.receipt_id=r.id AND o.kind='original'
    ${receiptId===null?'':'WHERE r.id=?'} ORDER BY r.id LIMIT 5001`,receiptId===null?[]:[receiptId]);
  if(receiptId!==null&&rows.length!==1)fail(404,'Fiş bulunamadı.');
  if(rows.length>limit)fail(422,'Fiş listesi tek güvenli karşılaştırma için çok büyük; eksik liste kullanılmadı.');
  const hash=v=>typeof v==='string'&&/^[a-f0-9]{64}$/.test(v);
  return {version:1,complete:true,receipts:rows.map(r=>({
    id:r.id,status:r.status,revision:Number(r.revision),confirmed:Number(r.confirmed)===1,
    receiptDate:r.receipt_date,amountCents:r.amount_cents===null?null:Number(r.amount_cents),category:r.category,
    projectId:r.project_id,projectLabel:r.project_id?[r.code,r.name].filter(Boolean).join(' - '):null,
    binding:r.source_key?{sourceKey:r.source_key,projectId:r.project_id,code:r.code,name:r.name,customerName:r.customer_name}:null,
    photoSha256:hash(r.normalized_sha)?r.normalized_sha:null,originalAvailable:hash(r.original_sha),
    correctionPending:Number(r.correction_pending)===1,latestCompletedEdit:Number(r.latest_edit)===1
  }))};
}
