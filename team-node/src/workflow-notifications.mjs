/** Transactional, opt-in status outbox. Never send a replay from a restored or uncertain claim. */
import {tokenHash,nowIso} from './auth.mjs';
import {automaticImport} from './api-support.mjs';
import {customerWorkflowForProject} from './customer-workflows.mjs';
import {pilotPhoneAllowed,pilotPhones} from './whatsapp-scope.mjs';
import {localParts,instantDate} from './reminders.mjs';
import {inSendingWindow} from './reminder-schedule.mjs';
import {effectiveWhatsAppWindow} from './whatsapp-window.mjs';
import {allowedWhatsAppEvent} from './whatsapp-event-settings.mjs';
import {reconcileReceivedStatuses} from './whatsapp.mjs';

const COPY=Object.freeze({
  tr:['Düzeltme gerekiyor','Yönetici kontrolü tamamlandı','Kayıt iptal edildi'],
  nl:['Correctie nodig','Gecontroleerd door de beheerder','Registratie geannuleerd'],
  ro:['Necesită corectare','Verificat de administrator','Înregistrare anulată'],
  en:['Correction required','Manager review complete','Entry cancelled'],
  fr:['Correction nécessaire','Vérification terminée','Enregistrement annulé'],
  de:['Korrektur erforderlich','Prüfung abgeschlossen','Eintrag storniert'],
  bg:['Необходима е корекция','Проверено от администратора','Записът е отменен']
});
const AUTO_COPY=Object.freeze({
  tr:'Saatler Werkbon’a aktarıldı',nl:'Uren overgezet naar Werkbon',ro:'Orele au fost transferate în Werkbon',
  en:'Hours transferred to Werkbon',fr:'Heures transférées dans Werkbon',de:'Stunden in Werkbon übernommen',bg:'Часовете са прехвърлени в Werkbon'
});
const EVENTS=['returned','approved','cancelled'];
const ACTIVE="('pending','waiting_setup')";
const lock=c=>c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
const enabled=config=>config.outboundEnabled===true&&config.whatsappWorkflowEnabled===true;
const PHONE=/^\+[1-9]\d{7,14}$/;
export function workflowTemplate(config,user){
  const locale=user.preferred_language||'tr';
  if(!Object.hasOwn(COPY,locale))return null;
  const template=config.whatsappWorkflowTemplates?.[locale];
  if(!template||typeof template.name!=='string'||typeof template.language!=='string'||
    !/^[a-z0-9_]{1,512}$/.test(template.name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(template.language)||
    template.language.split('_')[0]!==locale)return null;
  return template;
}
export function workflowReady(config){
  if(!enabled(config)||!config.whatsappToken||!/^\d{1,40}$/.test(config.whatsappPhoneId||'')||
    !/^v\d+\.\d+$/.test(config.whatsappGraphVersion||'')||!config.whatsappAppSecret||!config.whatsappVerifyToken||
    pilotPhones(config).length===0)return false;
  try {
    const url=new URL(config.publicUrl);
    if(url.protocol!=='https:'||url.username||url.password||url.search||url.hash||url.pathname!=='/')return false;
  }catch{return false;}
  return Object.keys(COPY).some(code=>workflowTemplate(config,{preferred_language:code}));
}
function validEvent(row,event){
  return event==='returned'?row.status==='rejected':event==='approved'?(automaticImport(row)?row.status==='imported':['approved','imported'].includes(row.status)):
    event==='cancelled'&&row.status==='cancelled';
}
async function eligible(c,config,row){
  const user=await c.one('SELECT id,role,active,phone,whatsapp_opt_in,preferred_language FROM users WHERE id=?',[row.user_id]);
  if(!user||user.role!=='employee'||!Number(user.active)||!Number(user.whatsapp_opt_in)||
    !PHONE.test(user.phone||'')||!pilotPhoneAllowed(config,user.phone))return null;
  const owners=await c.query('SELECT id FROM users WHERE phone=? LIMIT 2',[user.phone]);
  if(owners.length!==1||owners[0].id!==user.id)return null;
  const policy=await customerWorkflowForProject(c,row.project_id);
  if(!policy||!Number(policy.whatsapp_updates))return null;
  return user;
}
/** Call within the same locked transaction as the event, never from an HTTP send. */
export async function enqueueWorkflowNotification(c,config,row,event,stamp=nowIso()){
  if(!enabled(config)||!EVENTS.includes(event)||!validEvent(row,event)||
    !await allowedWhatsAppEvent(c,'work_'+event,row.user_id))return false;
  const user=await eligible(c,config,row);
  if(!user)return false;
  const id=tokenHash(JSON.stringify(['entry-status-v1',row.id,Number(row.revision),event]));
  const result=await c.execute("INSERT IGNORE INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,?,?,?,'pending',?,?)",
    [id,user.id,row.id,row.revision,event,tokenHash(user.phone),stamp,stamp]);
  return Boolean(result.affectedRows);
}
export function buildWorkflowTemplate(config,user,row,projectCode,event){
  if(!workflowReady(config)||!Number(user.active)||!Number(user.whatsapp_opt_in)||user.role!=='employee'||
    !pilotPhoneAllowed(config,user.phone)||!validEvent(row,event))throw new Error('Durum bildirimi etkin değil.');
  const template=workflowTemplate(config,user),locale=user.preferred_language||'tr';
  if(!template)throw new Error('Bu dil için durum şablonu eksik.');
  // Never send rejection notes, pay, receipts or signatures to the external provider.
  // The exact reason is displayed after authentication on the worker's portal.
  const label=String(projectCode||'').replace(/[\x00-\x1f\x7f\s]+/g,' ').trim().slice(0,80);
  const reference=[row.work_date,label].filter(Boolean).join(' · ');
  return {messaging_product:'whatsapp',to:user.phone.slice(1),type:'template',
    template:{name:template.name,language:{code:template.language},components:[{type:'body',parameters:
      [reference,event==='approved'&&automaticImport(row)?AUTO_COPY[locale]:COPY[locale][EVENTS.indexOf(event)],config.publicUrl].map(text=>({type:'text',text}))}]}};
}
async function send(config,payload,fetchImpl){
  const response=await fetchImpl('https://graph.facebook.com/'+config.whatsappGraphVersion+'/'+config.whatsappPhoneId+'/messages',{
    method:'POST',headers:{authorization:'Bearer '+config.whatsappToken,'content-type':'application/json'},
    body:JSON.stringify(payload),signal:AbortSignal.timeout(10000),redirect:'error'});
  if(!response.ok)throw new Error('Provider response uncertain');
  const body=await response.json(),id=body?.messages?.[0]?.id;
  if(typeof id!=='string'||!id||id.length>255)throw new Error('Provider response uncertain');
  return id;
}
/** Bounded cron batch. Uses only synthetic fetch implementations in automated tests. */
export async function deliverWorkflowNotifications(db,{instant,fetchImpl=globalThis.fetch,limit=5}={}){
  if(!Number.isInteger(limit)||limit<1||limit>5)throw new Error('Invalid workflow notification limit');
  const clock=instant===undefined?()=>new Date():()=>instantDate(instant);
  const config=db.config,result={examined:0,accepted:0,uncertain:0};
  const started=clock(),stamp=started.toISOString();
  await db.transaction(async c=>{
    await lock(c);
    // A worker could have died after sending but before recording Meta's response.
    await c.execute("UPDATE workflow_notifications SET status='uncertain',updated_at=? WHERE status='dispatching' AND updated_at<?",
      [stamp,new Date(started.getTime()-5*60000).toISOString()]);
    await c.execute("UPDATE workflow_notifications SET status='expired',updated_at=? WHERE status IN "+ACTIVE+" AND created_at<=?",
      [stamp,new Date(started.getTime()-86400000).toISOString()]);
    if(!enabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE,[stamp]);
  });
  if(!enabled(config))return result;
  const first=localParts(started),window=await effectiveWhatsAppWindow(db,first.day);
  if(!inSendingWindow(first,window))return result;
  const rows=await db.query("SELECT id FROM workflow_notifications WHERE status IN "+ACTIVE+" ORDER BY (status='waiting_setup'),created_at,id LIMIT ?",[limit]);
  for(const item of rows){
    const time=clock(),parts=localParts(time);
    if(parts.day!==first.day||!inSendingWindow(parts,window))break;
    result.examined++;
    const claim=await db.transaction(async c=>{
      await lock(c);
      const n=await c.one('SELECT * FROM workflow_notifications WHERE id=?',[item.id]);
      if(!n||!['pending','waiting_setup'].includes(n.status))return null;
      const setStatus=status=>c.execute('UPDATE workflow_notifications SET status=?,updated_at=? WHERE id=?',[status,time.toISOString(),n.id]);
      if(Date.parse(n.created_at)<=time.getTime()-86400000){await setStatus('expired');return null;}
      const row=await c.one('SELECT * FROM entries WHERE id=? AND user_id=?',[n.entry_id,n.user_id]);
      if(!row||Number(row.revision)!==Number(n.entry_revision)||!validEvent(row,n.event)||
        !await allowedWhatsAppEvent(c,'work_'+n.event,n.user_id)){
        await setStatus('cancelled');return null;
      }
      const user=await eligible(c,config,row);
      if(!user||tokenHash(user.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
      if(!workflowReady(config)||!workflowTemplate(config,user)){await setStatus('waiting_setup');return null;}
      const project=await c.one('SELECT code FROM projects WHERE id=?',[row.project_id]);
      if(!project){await setStatus('cancelled');return null;}
      const payload=buildWorkflowTemplate(config,user,row,project.code,n.event);
      await setStatus('dispatching');
      return {id:n.id,payload};
    });
    if(!claim)continue;
    try{
      const messageId=await send(config,claim.payload,fetchImpl);
      await db.transaction(async c=>{
        await lock(c);
        await c.execute("UPDATE workflow_notifications SET status='accepted',message_id=?,updated_at=? WHERE id=? AND status='dispatching'",[messageId,clock().toISOString(),claim.id]);
        await reconcileReceivedStatuses(c,messageId);
      });
      result.accepted++;
    }catch{
      // Do not automatically retry uncertain provider outcomes, even after restart.
      await db.transaction(async c=>{
        await lock(c);
        await c.execute("UPDATE workflow_notifications SET status='uncertain',updated_at=? WHERE id=? AND status='dispatching'",[clock().toISOString(),claim.id]);
      });
      result.uncertain++;
    }
  }
  return result;
}
