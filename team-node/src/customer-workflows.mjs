import {fail} from './api-support.mjs';
import {nowIso,tokenHash} from './auth.mjs';

// The APK already enforces distinct customer names (including separate BE/NL cards).
// The key uses the exact UTF-8 name; never merge customers based on similar spelling.
export function parseCustomerWorkflows(value) {
  if(value===undefined)return null; // older APK must not erase configured rules
  if(!Array.isArray(value)||value.length>1000)fail(422,'Müşteri ayar listesi geçersiz.');
  const seen=new Set();
  return value.map(p=>{
    if(!p||typeof p!=='object'||Array.isArray(p)||typeof p.customerName!=='string')fail(422,'Müşteri ayarı geçersiz.');
    const name=p.customerName.trim();
    if(!name||name.length>200||seen.has(name.toUpperCase()))fail(422,'Müşteri adı boş, çok uzun veya yinelenmiş.');
    seen.add(name.toUpperCase());
    for(const field of ['signatureRequired','signatureReminder','whatsappUpdates'])if(typeof p[field]!=='boolean')fail(422,'Müşteri işlem ayarı geçersiz.');
    return {key:tokenHash(name),name,signatureRequired:p.signatureRequired,signatureReminder:p.signatureReminder,whatsappUpdates:p.whatsappUpdates};
  });
}
export async function replaceCustomerWorkflows(c,rows,stamp=nowIso(),preserveUnlisted=false) {
  if(rows===null)return;
  if(!preserveUnlisted)await c.execute('DELETE FROM customer_workflows');
  for(const p of rows)await c.execute(`INSERT INTO customer_workflows(customer_key,customer_name,signature_required,signature_reminder,whatsapp_updates,updated_at)
    VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE customer_name=VALUES(customer_name),signature_required=VALUES(signature_required),
    signature_reminder=VALUES(signature_reminder),whatsapp_updates=VALUES(whatsapp_updates),updated_at=VALUES(updated_at)`,
    [p.key,p.name,Number(p.signatureRequired),Number(p.signatureReminder),Number(p.whatsappUpdates),stamp]);
}
export async function customerWorkflowForProject(c,projectId) {
  const link=await c.one('SELECT customer_name FROM apk_project_links WHERE project_id=?',[projectId]);
  if(!link?.customer_name)return null;
  const row=await c.one('SELECT * FROM customer_workflows WHERE customer_key=?',[tokenHash(link.customer_name)]);
  return row&&row.customer_name===link.customer_name?row:null;
}
export async function projectWorkflowMap(c) {
  const policies=await c.query('SELECT * FROM customer_workflows');
  const byName=new Map(policies.map(p=>[p.customer_name,p]));
  const links=await c.query('SELECT project_id,customer_name FROM apk_project_links');
  return new Map(links.map(l=>[l.project_id,byName.get(l.customer_name)]));
}
