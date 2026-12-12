/** Transactional, opt-in status outbox. Never send a replay from a restored or uncertain claim. */
import {tokenHash,nowIso} from './auth.mjs';
import {automaticImport} from './api-support.mjs';
import {customerWorkflowForProject} from './customer-workflows.mjs';
import {pilotPhoneAllowed,pilotPhones} from './whatsapp-scope.mjs';
import {localParts,instantDate,phaseMissing} from './reminders.mjs';
import {inSendingWindow} from './reminder-schedule.mjs';
import {effectiveWhatsAppWindow} from './whatsapp-window.mjs';
import {allowedWhatsAppEvent} from './whatsapp-event-settings.mjs';
import {reconcileReceivedStatuses} from './whatsapp.mjs';
import {managerRequestLink} from './manager-app-links.mjs';
import {readWeeklyMissing,weeklyMissingSlot,weeklyMissingId,weeklyMissingDates} from './weekly-missing.mjs';
import {readManagerSummaries,managerSummaryDue,managerSummaryId} from './manager-summary.mjs';
import {WORK_NOTIFICATION_EVENTS as EVENTS, LEAVE_NOTIFICATION_EVENTS, LEAVE_REQUEST_NOTIFICATION, WORK_RECEIVED_NOTIFICATION, WEEKLY_MISSING_NOTIFICATION, CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION, MANAGER_MISSING_NOTIFICATION, MANAGER_SUMMARY_EVENTS, INVOICE_READY_NOTIFICATION} from './schema.mjs';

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
// Reuse the already configured status template, with a truthful APK outcome.
const OWNER_COPY=Object.freeze({
  tr:['Saatler Werkbon’a kaydedildi','Çalışma kaydınız güncellendi','Çalışma kaydınız silindi'],
  nl:['Uren opgeslagen in Werkbon','Uw urenregistratie is bijgewerkt','Uw urenregistratie is verwijderd'],
  ro:['Orele au fost salvate în Werkbon','Înregistrarea dvs. a fost actualizată','Înregistrarea dvs. a fost ștearsă'],
  en:['Hours saved in Werkbon','Your work entry was updated','Your work entry was deleted'],
  fr:['Heures enregistrées dans Werkbon','Votre saisie a été mise à jour','Votre saisie a été supprimée'],
  de:['Stunden in Werkbon gespeichert','Ihre Arbeitszeit wurde aktualisiert','Ihre Arbeitszeit wurde gelöscht'],
  bg:['Часовете са записани в Werkbon','Работният ви запис е актуализиран','Работният ви запис е изтрит'],
});
async function ownerOutcome(c,row,event){
  const audit=await c.one("SELECT action,details FROM audit WHERE entity_id=? AND action IN ('apk_owner_work_received','apk_owner_work_changed','apk_owner_work_deleted') ORDER BY id DESC LIMIT 1",[row.id]);
  if(!audit)return null;
  let before;
  try{before=JSON.parse(audit.details).before;}catch{return null;}
  // A prior audit record must never relabel a newer legacy status decision.
  if(!Number.isInteger(before?.revision)||before.revision+1!==Number(row.revision))return null;
  if(event==='approved'&&row.status==='imported'){
    if(audit.action==='apk_owner_work_received')return 0;
    if(audit.action==='apk_owner_work_changed')return 1;
  }
  if(event==='cancelled'&&row.status==='cancelled'&&audit.action==='apk_owner_work_deleted')return 2;
  return null;
}
const LEAVE_COPY=Object.freeze({
  tr:['İzin talebiniz onaylandı','İzin talebiniz reddedildi'],
  nl:['Uw verlofaanvraag is goedgekeurd','Uw verlofaanvraag is afgewezen'],
  ro:['Cererea de concediu a fost aprobată','Cererea de concediu a fost respinsă'],
  en:['Your leave request was approved','Your leave request was declined'],
  fr:['Votre demande de congé a été approuvée','Votre demande de congé a été refusée'],
  de:['Ihr Urlaubsantrag wurde genehmigt','Ihr Urlaubsantrag wurde abgelehnt'],
  bg:['Заявката ви за отпуск е одобрена','Заявката ви за отпуск е отхвърлена'],
});
const REQUEST_COPY=Object.freeze({
  tr:'Yeni izin talebi var. Werkbon’da Ekip → İzin talepleri bölümünü açın.',
  nl:'Er is een nieuwe verlofaanvraag. Open Team → Verlof in Werkbon.',
  ro:'Există o nouă cerere de concediu. Deschideți Echipă → Concedii în Werkbon.',
  en:'A new leave request is waiting. Open Team → Leave in Werkbon.',
  fr:'Une nouvelle demande de congé est en attente. Ouvrez Équipe → Congés dans Werkbon.',
  de:'Ein neuer Urlaubsantrag wartet. Öffnen Sie Team → Urlaub in Werkbon.',
  bg:'Има нова заявка за отпуск. Отворете Екип → Отпуски в Werkbon.',
});
const CORRECTION_COPY=Object.freeze({
  tr:'Yeni düzeltme veya iptal talebi var. Werkbon’da Ekip → İade / iptal bölümünü açın.',
  nl:'Er is een nieuw correctie- of annuleringsverzoek. Open Team → Correcties in Werkbon.',
  ro:'Există o nouă cerere de corectare sau anulare. Deschideți Echipă → Corectări în Werkbon.',
  en:'A new correction or cancellation request is waiting. Open Team → Corrections in Werkbon.',
  fr:'Une demande de correction ou d’annulation est en attente. Ouvrez Équipe → Corrections dans Werkbon.',
  de:'Ein Antrag auf Korrektur oder Stornierung wartet. Öffnen Sie Team → Korrekturen in Werkbon.',
  bg:'Има ново искане за корекция или отмяна. Отворете Екип → Корекции в Werkbon.',
});
const SIGNATURE_COPY=Object.freeze({
  tr:'Yeni müşteri imzası alındı. Werkbon’da Ekip → İmzalar bölümünü açın.',
  nl:'Er is een nieuwe klanthandtekening. Open Team → Handtekeningen in Werkbon.',
  ro:'A fost primită o semnătură. Deschideți Echipă → Semnături în Werkbon.',
  en:'A new customer signature was received. Open Team → Signatures in Werkbon.',
  fr:'Une signature client a été reçue. Ouvrez Équipe → Signatures dans Werkbon.',
  de:'Eine Kundenunterschrift ist eingegangen. Öffnen Sie Team → Unterschriften in Werkbon.',
  bg:'Получен е подпис от клиент. Отворете Екип → Подписи в Werkbon.',
});
const MANAGER_WORK_COPY=Object.freeze({
  tr:'Yeni çalışma kaydı var. Werkbon’da Ekip → Gelen kayıtlar bölümünü açın.',
  nl:'Er is een nieuwe urenregistratie. Open Team → Binnengekomen registraties in Werkbon.',
  ro:'Există o înregistrare nouă de lucru. Deschideți Echipă → Înregistrări primite în Werkbon.',
  en:'A new work record is waiting. Open Team → Incoming records in Werkbon.',
  fr:'Une nouvelle saisie de travail est en attente. Ouvrez Équipe → Saisies reçues dans Werkbon.',
  de:'Eine neue Arbeitszeiterfassung wartet. Öffnen Sie Team → Eingegangene Einträge in Werkbon.',
  bg:'Има нов работен запис. Отворете Екип → Входящи записи в Werkbon.',
});
const MANAGER_MISSING_COPY=Object.freeze({
  tr:'Eksik çalışma kaydı var. Werkbon’da Ekip → Eksikler bölümünü açın.',
  nl:'Een urenregistratie ontbreekt. Open Team → Ontbrekende registraties in Werkbon.',
  ro:'Lipsește o înregistrare de lucru. Deschideți Echipă → Înregistrări lipsă în Werkbon.',
  en:'A work record is missing. Open Team → Missing records in Werkbon.',
  fr:'Une saisie de travail manque. Ouvrez Équipe → Saisies manquantes dans Werkbon.',
  de:'Eine Arbeitszeiterfassung fehlt. Öffnen Sie Team → Fehlende Einträge in Werkbon.',
  bg:'Липсва работен запис. Отворете Екип → Липсващи записи в Werkbon.',
});
const ACTIVE="('pending','waiting_setup')";
const lock=c=>c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
const enabled=config=>config.outboundEnabled===true&&config.whatsappWorkflowEnabled===true;
const workReceivedEnabled=config=>config.outboundEnabled===true&&config.whatsappWorkReceivedEnabled===true;
const weeklyMissingEnabled=config=>config.outboundEnabled===true&&config.whatsappWeeklyMissingEnabled===true;
const leaveEnabled=config=>config.outboundEnabled===true&&config.whatsappLeaveDecisionEnabled===true;
const leaveRequestEnabled=config=>config.outboundEnabled===true&&config.whatsappLeaveRequestEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappLeaveRequestAdmin||'');
const correctionRequestEnabled=config=>config.outboundEnabled===true&&config.whatsappCorrectionRequestEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappCorrectionRequestAdmin||'');
const signatureReceivedEnabled=config=>config.outboundEnabled===true&&config.whatsappSignatureReceivedEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappSignatureReceivedAdmin||'');
const managerWorkEnabled=config=>config.outboundEnabled===true&&config.whatsappManagerWorkEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappManagerWorkAdmin||'');
const managerMissingEnabled=config=>config.outboundEnabled===true&&config.whatsappManagerMissingEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappManagerMissingAdmin||'');
export const managerSummariesEnabled=config=>config.outboundEnabled===true&&config.whatsappManagerSummariesEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappManagerSummaryAdmin||'');
const invoiceReadyEnabled=config=>config.outboundEnabled===true&&config.whatsappInvoiceReadyEnabled===true&&
  /^[a-z0-9._-]{2,64}$/.test(config.whatsappInvoiceReadyAdmin||'');
const invoiceReadyTemplate=(config,user)=>{
  const name=config.whatsappInvoiceReadyTemplate,language=config.whatsappInvoiceReadyLanguage;
  return /^[a-z0-9_]{1,512}$/.test(name||'')&&/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language||'')&&
    language.split('_')[0]===user.preferred_language?{name,language}:null;
};
const invoiceReadyConfigured=config=>invoiceReadyEnabled(config)&&ready(config,invoiceReadyTemplate);
const INVOICE_READY_FRESH_MS=10*60000;
const isLeave=event=>LEAVE_NOTIFICATION_EVENTS.includes(event);
const PHONE=/^\+[1-9]\d{7,14}$/;
function localizedTemplate(templates,user){
  const locale=user.preferred_language||'tr';
  if(!Object.hasOwn(COPY,locale))return null;
  const template=templates?.[locale];
  if(!template||typeof template.name!=='string'||typeof template.language!=='string'||
    !/^[a-z0-9_]{1,512}$/.test(template.name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(template.language)||
    template.language.split('_')[0]!==locale)return null;
  return template;
}
export const workflowTemplate=(config,user)=>localizedTemplate(config.whatsappWorkflowTemplates,user);
export const workReceivedTemplate=(config,user)=>localizedTemplate(config.whatsappWorkReceivedTemplates,user);
export const weeklyMissingTemplate=(config,user)=>localizedTemplate(config.whatsappWeeklyMissingTemplates,user);
export const leaveDecisionTemplate=(config,user)=>localizedTemplate(config.whatsappLeaveDecisionTemplates,user);
export const leaveRequestTemplate=(config,user)=>localizedTemplate(config.whatsappLeaveRequestTemplates,user);
export const correctionRequestTemplate=(config,user)=>localizedTemplate(config.whatsappCorrectionRequestTemplates,user);
export const signatureReceivedTemplate=(config,user)=>localizedTemplate(config.whatsappSignatureReceivedTemplates,user);
export const managerWorkTemplate=(config,user)=>localizedTemplate(config.whatsappManagerWorkTemplates,user);
export const managerMissingTemplate=(config,user)=>localizedTemplate(config.whatsappManagerMissingTemplates,user);
export const managerSummaryTemplate=(config,user,mode)=>localizedTemplate(config.whatsappManagerSummaryTemplates?.[mode],user);
function ready(config,getTemplate){
  if(!config.whatsappToken||!/^\d{1,40}$/.test(config.whatsappPhoneId||'')||
    !/^v\d+\.\d+$/.test(config.whatsappGraphVersion||'')||!config.whatsappAppSecret||!config.whatsappVerifyToken||
    pilotPhones(config).length===0)return false;
  try {
    const url=new URL(config.publicUrl);
    if(url.protocol!=='https:'||url.username||url.password||url.search||url.hash||url.pathname!=='/')return false;
  }catch{return false;}
  return Object.keys(COPY).some(code=>getTemplate(config,{preferred_language:code}));
}
export const workflowReady=config=>enabled(config)&&ready(config,workflowTemplate);
export const workReceivedReady=config=>workReceivedEnabled(config)&&ready(config,workReceivedTemplate);
export const weeklyMissingReady=config=>weeklyMissingEnabled(config)&&ready(config,weeklyMissingTemplate);
export const leaveDecisionReady=config=>leaveEnabled(config)&&ready(config,leaveDecisionTemplate);
export const leaveRequestReady=config=>leaveRequestEnabled(config)&&ready(config,leaveRequestTemplate);
export const correctionRequestReady=config=>correctionRequestEnabled(config)&&ready(config,correctionRequestTemplate);
export const signatureReceivedReady=config=>signatureReceivedEnabled(config)&&ready(config,signatureReceivedTemplate);
export const managerWorkReady=config=>managerWorkEnabled(config)&&ready(config,managerWorkTemplate);
export const managerMissingReady=config=>managerMissingEnabled(config)&&ready(config,managerMissingTemplate);
export const managerSummaryReady=(config,mode)=>managerSummariesEnabled(config)&&ready(config,(c,user)=>managerSummaryTemplate(c,user,mode));
function validEvent(row,event){
  return event==='returned'?row.status==='rejected':event==='approved'?(automaticImport(row)?row.status==='imported':['approved','imported'].includes(row.status)):
    event==='cancelled'&&row.status==='cancelled';
}
function validLeave(row,event){
  return isLeave(event)&&event==='leave_'+row.status;
}
async function consentingRecipient(c,config,user,role){
  if(!user||user.role!==role||!Number(user.active)||!Number(user.whatsapp_opt_in)||
    !PHONE.test(user.phone||'')||!pilotPhoneAllowed(config,user.phone))return null;
  const owners=await c.query('SELECT id FROM users WHERE phone=? AND active=1 LIMIT 2',[user.phone]);
  return owners.length===1&&owners[0].id===user.id?user:null;
}
async function recipient(c,config,userId){
  const user=await c.one('SELECT id,role,active,phone,whatsapp_opt_in,preferred_language,work_days FROM users WHERE id=?',[userId]);
  return consentingRecipient(c,config,user,'employee');
}
async function managerRecipient(c,config,username=config.whatsappLeaveRequestAdmin){
  const user=await c.one('SELECT id,username,role,active,phone,whatsapp_opt_in,preferred_language FROM users WHERE username=?',
    [username]);
  return user?.username===username?consentingRecipient(c,config,user,'admin'):null;
}
export async function leaveRequestRecipientReady(c,config){
  return leaveRequestEnabled(config)&&Boolean(await managerRecipient(c,config));
}
export async function managerSummaryRecipientReady(c,config){
  return Boolean(await managerRecipient(c,config,config.whatsappManagerSummaryAdmin));
}
const activeRequester=(c,userId)=>c.one("SELECT id FROM users WHERE id=? AND role='employee' AND active=1",[userId]);
async function eligibleWorkRecipient(c,config,row){
  const user=await recipient(c,config,row.user_id);
  if(!user)return null;
  const policy=await customerWorkflowForProject(c,row.project_id);
  if(!policy||!Number(policy.whatsapp_updates))return null;
  return user;
}
/** Call within the same locked transaction as the event, never from an HTTP send. */
export async function enqueueWorkflowNotification(c,config,row,event,stamp=nowIso()){
  if(!enabled(config)||!EVENTS.includes(event)||!validEvent(row,event)||
    !await allowedWhatsAppEvent(c,'work_'+event,row.user_id))return false;
  const user=await eligibleWorkRecipient(c,config,row);
  return enqueue(c,user,row,event,'entry-status-v1',stamp);
}
/** Employee portal submission only. A WhatsApp conversation already acknowledges a confirmed entry. */
export async function recordWorkSubmission(c,config,previous,row,stamp){
  if(!workReceivedEnabled(config)||row.status!=='submitted'||
    !await allowedWhatsAppEvent(c,'work_received',row.user_id))return false;
  if(previous?.status==='submitted')return advanceQueuedWork(c,previous,row,WORK_RECEIVED_NOTIFICATION,stamp);
  const user=await eligibleWorkRecipient(c,config,row);
  return enqueue(c,user,row,WORK_RECEIVED_NOTIFICATION,'work-received-v1',stamp);
}
async function advanceQueuedWork(c,previous,row,event,stamp){
  const updated=await c.execute(`UPDATE workflow_notifications SET entry_revision=?,updated_at=? WHERE entry_id=? AND entry_revision=? AND event=? AND status IN ${ACTIVE}`,
    [row.revision,stamp,row.id,previous.revision,event]);
  return Boolean(updated.affectedRows);
}
export async function recordManagerWork(c,config,previous,row,stamp){
  if(!managerWorkEnabled(config)||row.status!=='submitted'||
    !await allowedWhatsAppEvent(c,MANAGER_WORK_NOTIFICATION)||!await activeRequester(c,row.user_id))return false;
  if(previous?.status==='submitted')return advanceQueuedWork(c,previous,row,MANAGER_WORK_NOTIFICATION,stamp);
  return enqueue(c,await managerRecipient(c,config,config.whatsappManagerWorkAdmin),row,MANAGER_WORK_NOTIFICATION,'manager-work-v1',stamp);
}
export async function cancelPendingWorkNotices(c,entryId,stamp){
  await c.execute(`UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE entry_id=? AND event IN (?,?) AND status IN ${ACTIVE}`,
    [stamp,entryId,WORK_RECEIVED_NOTIFICATION,MANAGER_WORK_NOTIFICATION]);
}
/** The leave decision and its notification commit together. */
export async function enqueueLeaveDecision(c,config,row,stamp){
  const event='leave_'+row.status;
  if(!leaveEnabled(config)||!validLeave(row,event)||
    !await allowedWhatsAppEvent(c,'leave_decision',row.user_id))return false;
  const user=await recipient(c,config,row.user_id);
  return enqueue(c,user,row,event,'leave-status-v1',stamp);
}
export async function enqueueLeaveRequest(c,config,row,stamp){
  if(!leaveRequestEnabled(config)||row.status!=='submitted'||
    !await allowedWhatsAppEvent(c,LEAVE_REQUEST_NOTIFICATION)||!await activeRequester(c,row.user_id))return false;
  return enqueue(c,await managerRecipient(c,config),row,LEAVE_REQUEST_NOTIFICATION,'leave-request-v1',stamp);
}
export async function enqueueCorrectionRequest(c,config,row,stamp){
  if(!correctionRequestEnabled(config)||row.state!=='pending'||
    !await allowedWhatsAppEvent(c,CORRECTION_REQUEST_NOTIFICATION)||!await activeRequester(c,row.user_id))return false;
  return enqueue(c,await managerRecipient(c,config,config.whatsappCorrectionRequestAdmin),
    {id:row.id,revision:row.target_revision},CORRECTION_REQUEST_NOTIFICATION,'correction-request-v1',stamp);
}
export async function enqueueSignatureReceived(c,config,row,stamp){
  if(!signatureReceivedEnabled(config)||!await allowedWhatsAppEvent(c,SIGNATURE_RECEIVED_NOTIFICATION)||
    !await activeRequester(c,row.user_id))return false;
  return enqueue(c,await managerRecipient(c,config,config.whatsappSignatureReceivedAdmin),
    row,SIGNATURE_RECEIVED_NOTIFICATION,'signature-received-v1',stamp);
}
// A pending edit updates the same alert. A sent or cancelled alert is never reopened.
export async function advanceQueuedLeaveRequest(c,row,stamp){
  await c.execute(`UPDATE workflow_notifications SET entry_revision=?,updated_at=? WHERE entry_id=? AND entry_revision=? AND event=? AND status IN ${ACTIVE}`,
    [row.revision,stamp,row.id,Number(row.revision)-1,LEAVE_REQUEST_NOTIFICATION]);
}
const notificationKey=(namespace,targetId,revision,event)=>tokenHash(JSON.stringify([namespace,targetId,Number(revision),event]));
async function enqueue(c,user,row,event,namespace,stamp){
  if(!user)return false;
  const id=notificationKey(namespace,row.id,row.revision,event);
  // entry_id and entry_revision are the legacy column names for the target ID and revision.
  const result=await c.execute("INSERT IGNORE INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,?,?,?,'pending',?,?)",
    [id,user.id,row.id,row.revision,event,tokenHash(user.phone),stamp,stamp]);
  return Boolean(result.affectedRows);
}

/** APK reports only opaque source identities for locally prepared drafts, not amounts,
 * personal data or approval. Serialized by the existing authenticated domain write.
 * One notice per owner/project/week; uncertain or restored claims are never revived. */
export async function publishInvoiceReady(c,config,admin,keys,stamp=nowIso()){
  if(!Array.isArray(keys)||keys.length>40||keys.some(k=>typeof k!=='string'||!/^[a-f0-9]{64}$/.test(k))||
    new Set(keys).size!==keys.length)throw new TypeError('Fatura taslak kimlikleri geçersiz.');
  if(!invoiceReadyConfigured(config)||admin.username!==config.whatsappInvoiceReadyAdmin)
    return {configured:false,queued:0};
  const user=await managerRecipient(c,config,config.whatsappInvoiceReadyAdmin);
  if(!user||user.id!==admin.id||!invoiceReadyTemplate(config,user))return {configured:false,queued:0};
  const ids=new Set(keys.map(key=>tokenHash(JSON.stringify(['invoice-ready-v1',admin.id,key])).slice(0,32)));
  const active=await c.query("SELECT id,entry_id,recipient_hash FROM workflow_notifications WHERE user_id=? AND event=? AND status IN "+ACTIVE,
    [user.id,INVOICE_READY_NOTIFICATION]);
  for(const row of active){
    if(!ids.has(row.entry_id)||row.recipient_hash!==tokenHash(user.phone)){
      await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE id=?",[stamp,row.id]);
    }else{
      await c.execute("UPDATE workflow_notifications SET updated_at=? WHERE id=?",[stamp,row.id]);
    }
  }
  let queued=0;
  for(const id of ids){
    if(await enqueue(c,user,{id,revision:1},INVOICE_READY_NOTIFICATION,'invoice-ready-v1',stamp))queued++;
  }
  return {configured:true,queued};
}
async function planWeeklyMissing(db,weekStart,parts,instant){
  const config=db.config,phones=pilotPhones(config);
  if(!weekStart||phones.length===0)return;
  await db.transaction(async c=>{
    await lock(c);
    for(const phone of phones){
      const accounts=await c.query('SELECT id,role,active,phone,whatsapp_opt_in,preferred_language,work_days FROM users WHERE phone=? AND active=1 LIMIT 2',[phone]);
      const user=accounts.length===1?await consentingRecipient(c,config,accounts[0],'employee'):null;
      if(!user||!await allowedWhatsAppEvent(c,WEEKLY_MISSING_NOTIFICATION,user.id))continue;
      const id=weeklyMissingId(user.id,weekStart);
      if(await c.one('SELECT id FROM workflow_notifications WHERE id=?',[notificationKey('weekly-missing-v1',id,1,WEEKLY_MISSING_NOTIFICATION)]))continue;
      if((await weeklyMissingDates(c,user,weekStart,parts,instant)).length)
        await enqueue(c,user,{id,revision:1},WEEKLY_MISSING_NOTIFICATION,'weekly-missing-v1',instant.toISOString());
    }
  });
}

const unresolvedMissingAlert=`SELECT r.id,r.user_id,r.work_date,r.phase,r.due_at,u.active,u.work_days FROM reminders r JOIN users u ON u.id=r.user_id
  WHERE r.status='alert' AND r.resolved=0 AND r.stage=3 AND u.role='employee' AND u.active=1 AND u.whatsapp_opt_in=1`;
const stillMissing=(c,row,time)=>phaseMissing(c,{id:row.user_id,active:row.active,work_days:row.work_days},row.work_date,row.phase,time);

async function planManagerMissing(db,day,instant){
  const config=db.config,stamp=instant.toISOString();
  await db.transaction(async c=>{
    await lock(c);
    if(!await allowedWhatsAppEvent(c,MANAGER_MISSING_NOTIFICATION))return;
    const manager=await managerRecipient(c,config,config.whatsappManagerMissingAdmin);
    if(!manager)return;
    const alerts=await c.query(unresolvedMissingAlert+` AND r.work_date=? AND r.due_at<=? AND NOT EXISTS (
      SELECT 1 FROM workflow_notifications n WHERE n.event=? AND n.entry_id=r.id) ORDER BY r.due_at,r.id LIMIT 20`,
      [day,stamp,MANAGER_MISSING_NOTIFICATION]);
    for(const alert of alerts)if(await stillMissing(c,alert,instant))
      await enqueue(c,manager,{id:alert.id,revision:1},MANAGER_MISSING_NOTIFICATION,'manager-missing-v1',stamp);
  });
}

const summaryEvents=Object.values(MANAGER_SUMMARY_EVENTS);
async function planManagerSummaries(db,parts,window,instant){
  const config=db.config,stamp=instant.toISOString();
  await db.transaction(async c=>{
    await lock(c);
    const admin=await managerRecipient(c,config,config.whatsappManagerSummaryAdmin);
    if(!admin)return;
    const {schedules}=await readManagerSummaries(c,parts.day);
    for(const schedule of schedules){
      const range=managerSummaryDue(schedule,parts,window);
      if(range)await enqueue(c,admin,{id:managerSummaryId(schedule.mode,range),revision:1},
        MANAGER_SUMMARY_EVENTS[schedule.mode],'manager-summary-v1',stamp);
    }
  });
}

function templateWithDates(config,user,template,dates,link=config.publicUrl){
  return {messaging_product:'whatsapp',to:user.phone.slice(1),type:'template',
    template:{name:template.name,language:{code:template.language},components:[{type:'body',parameters:
      [dates,link].map(text=>({type:'text',text}))}]}};
}
function buildLeaveTemplate(config,user,row,event){
  const template=leaveDecisionTemplate(config,user),locale=user.preferred_language||'tr';
  const date=row.start_date===row.end_date?row.start_date:row.start_date+' – '+row.end_date;
  return {
    messaging_product:'whatsapp',to:user.phone.slice(1),type:'template',
    template:{name:template.name,language:{code:template.language},components:[{type:'body',parameters:
      [date,LEAVE_COPY[locale][LEAVE_NOTIFICATION_EVENTS.indexOf(event)],config.publicUrl].map(text=>({type:'text',text}))}]},
  };
}
function buildManagerRequestTemplate(config,user,template,requestId,kind,copy){
  return {messaging_product:'whatsapp',to:user.phone.slice(1),type:'template',
    template:{name:template.name,language:{code:template.language},components:[{type:'body',parameters:
      [copy[user.preferred_language||'tr'],managerRequestLink(config,kind,requestId)].map(text=>({type:'text',text}))}]}};
}
export function buildWorkflowTemplate(config,user,row,projectCode,event,owner=null){
  if(!workflowReady(config)||!Number(user.active)||!Number(user.whatsapp_opt_in)||user.role!=='employee'||
    !pilotPhoneAllowed(config,user.phone)||!validEvent(row,event))throw new Error('Durum bildirimi etkin değil.');
  const template=workflowTemplate(config,user),locale=user.preferred_language||'tr';
  if(!template)throw new Error('Bu dil için durum şablonu eksik.');
  // Never send rejection notes, pay, receipts or signatures to the external provider.
  // The exact reason is displayed after authentication on the worker's portal.
  const label=String(projectCode||'').replace(/[\x00-\x1f\x7f\s]+/g,' ').trim().slice(0,80);
  const reference=[row.work_date,label].filter(Boolean).join(' · ');
  const outcome=owner!==null&&Number.isInteger(owner)&&owner>=0&&owner<=2?OWNER_COPY[locale][owner]:
    event==='approved'&&automaticImport(row)?AUTO_COPY[locale]:COPY[locale][EVENTS.indexOf(event)];
  return {messaging_product:'whatsapp',to:user.phone.slice(1),type:'template',
    template:{name:template.name,language:{code:template.language},components:[{type:'body',parameters:
      [reference,outcome,config.publicUrl].map(text=>({type:'text',text}))}]}};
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
    if(!enabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event IN (?,?,?)",[stamp,...EVENTS]);
    if(!workReceivedEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,WORK_RECEIVED_NOTIFICATION]);
    if(!weeklyMissingEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,WEEKLY_MISSING_NOTIFICATION]);
    if(!leaveEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event IN (?,?)",[stamp,...LEAVE_NOTIFICATION_EVENTS]);
    if(!leaveRequestEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,LEAVE_REQUEST_NOTIFICATION]);
    if(!correctionRequestEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,CORRECTION_REQUEST_NOTIFICATION]);
    if(!signatureReceivedEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,SIGNATURE_RECEIVED_NOTIFICATION]);
    if(!managerWorkEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,MANAGER_WORK_NOTIFICATION]);
    if(!managerMissingEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,MANAGER_MISSING_NOTIFICATION]);
    if(!managerSummariesEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event IN (?,?)",[stamp,...summaryEvents]);
    if(!invoiceReadyEnabled(config))await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE+" AND event=?",[stamp,INVOICE_READY_NOTIFICATION]);
  });
  if(!enabled(config)&&!workReceivedEnabled(config)&&!weeklyMissingEnabled(config)&&!leaveEnabled(config)&&!leaveRequestEnabled(config)&&!correctionRequestEnabled(config)&&!signatureReceivedEnabled(config)&&!managerWorkEnabled(config)&&!managerMissingEnabled(config)&&!managerSummariesEnabled(config)&&!invoiceReadyEnabled(config))return result;
  const first=localParts(started),window=await effectiveWhatsAppWindow(db,first.day);
  if(!inSendingWindow(first,window))return result;
  const weekly=weeklyMissingEnabled(config)?(await readWeeklyMissing(db,config,first.day)).current:null;
  if(weekly)await planWeeklyMissing(db,weeklyMissingSlot(weekly,first,window),first,started);
  if(managerMissingEnabled(config))await planManagerMissing(db,first.day,started);
  if(managerSummariesEnabled(config))await planManagerSummaries(db,first,window,started);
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
      if(n.event===INVOICE_READY_NOTIFICATION){
        if(!invoiceReadyEnabled(config)){await setStatus('cancelled');return null;}
        const admin=await managerRecipient(c,config,config.whatsappInvoiceReadyAdmin);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        // No delayed notice when APK has not recently confirmed a current draft.
        if(Date.parse(n.updated_at)<=time.getTime()-INVOICE_READY_FRESH_MS)return null;
        const template=invoiceReadyTemplate(config,admin);
        if(!template||!invoiceReadyConfigured(config))return null;
        const payload={messaging_product:'whatsapp',to:admin.phone.slice(1),type:'template',
          template:{name:template.name,language:{code:template.language}}};
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      if(summaryEvents.includes(n.event)){
        const {schedules}=await readManagerSummaries(c,parts.day);
        const schedule=schedules.find(item=>MANAGER_SUMMARY_EVENTS[item.mode]===n.event);
        const range=managerSummaryDue(schedule,parts,window);
        if(!managerSummariesEnabled(config)||!range||localParts(n.created_at).day!==parts.day||n.entry_id!==managerSummaryId(schedule.mode,range)){
          await setStatus('cancelled');return null;
        }
        const admin=await managerRecipient(c,config,config.whatsappManagerSummaryAdmin);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const template=managerSummaryTemplate(config,admin,schedule.mode);
        if(!template||!managerSummaryReady(config,schedule.mode)){await setStatus('waiting_setup');return null;}
        const dates=range.start===range.end?range.end:range.start+' – '+range.end;
        await setStatus('dispatching');
        return {id:n.id,payload:templateWithDates(config,admin,template,dates,managerRequestLink(config,'summary',n.entry_id))};
      }
      if(n.event===WEEKLY_MISSING_NOTIFICATION){
        const weekStart=weekly?weeklyMissingSlot(weekly,parts,window):null;
        if(!weekStart||localParts(n.created_at).day!==parts.day||n.entry_id!==weeklyMissingId(n.user_id,weekStart)||
          !await allowedWhatsAppEvent(c,WEEKLY_MISSING_NOTIFICATION,n.user_id)){
          await setStatus('cancelled');return null;
        }
        const user=await recipient(c,config,n.user_id);
        if(!user||tokenHash(user.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const dates=await weeklyMissingDates(c,user,weekStart,parts,time);
        if(!dates.length){await setStatus('cancelled');return null;}
        const template=weeklyMissingTemplate(config,user);
        if(!template||!weeklyMissingReady(config)){await setStatus('waiting_setup');return null;}
        await setStatus('dispatching');
        return {id:n.id,payload:templateWithDates(config,user,template,dates.join(', '))};
      }
      if(n.event===LEAVE_REQUEST_NOTIFICATION){
        const row=await c.one('SELECT id,user_id,status,revision FROM leave_requests WHERE id=?',[n.entry_id]);
        if(!leaveRequestEnabled(config)||!row||row.status!=='submitted'||Number(row.revision)!==Number(n.entry_revision)||
          !await allowedWhatsAppEvent(c,LEAVE_REQUEST_NOTIFICATION)||!await activeRequester(c,row.user_id)){
          await setStatus('cancelled');return null;
        }
        const admin=await managerRecipient(c,config);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const template=leaveRequestTemplate(config,admin);
        if(!template||!leaveRequestReady(config)){await setStatus('waiting_setup');return null;}
        const payload=buildManagerRequestTemplate(config,admin,template,row.id,'leave',REQUEST_COPY);
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      if(n.event===CORRECTION_REQUEST_NOTIFICATION){
        const row=await c.one('SELECT * FROM staff_correction_requests WHERE id=?',[n.entry_id]);
        if(!correctionRequestEnabled(config)||!row||row.state!=='pending'||Number(row.target_revision)!==Number(n.entry_revision)||
          !await allowedWhatsAppEvent(c,CORRECTION_REQUEST_NOTIFICATION)||!await activeRequester(c,row.user_id)){
          await setStatus('cancelled');return null;
        }
        const admin=await managerRecipient(c,config,config.whatsappCorrectionRequestAdmin);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const targetTable=row.target_type==='work'?'entries':'receipts';
        const target=await c.one(`SELECT revision,status FROM ${targetTable} WHERE id=? AND user_id=?`,[row.target_id,row.user_id]);
        if(!target||target.revision!==row.target_revision||!['approved','imported'].includes(target.status)){
          await setStatus('cancelled');return null;
        }
        const template=correctionRequestTemplate(config,admin);
        if(!template||!correctionRequestReady(config)){await setStatus('waiting_setup');return null;}
        const payload=buildManagerRequestTemplate(config,admin,template,row.id,'correction',CORRECTION_COPY);
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      if(n.event===SIGNATURE_RECEIVED_NOTIFICATION){
        const row=await c.one(`SELECT s.id,s.user_id,s.revision FROM period_signatures s WHERE s.id=? AND NOT EXISTS (
          SELECT 1 FROM period_signatures later WHERE later.user_id=s.user_id AND later.project_id=s.project_id
            AND later.start_date=s.start_date AND later.end_date=s.end_date AND later.revision>s.revision)`,[n.entry_id]);
        if(!signatureReceivedEnabled(config)||!row||row.revision!==n.entry_revision||
          !await allowedWhatsAppEvent(c,SIGNATURE_RECEIVED_NOTIFICATION)||!await activeRequester(c,row.user_id)){
          await setStatus('cancelled');return null;
        }
        const admin=await managerRecipient(c,config,config.whatsappSignatureReceivedAdmin);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const template=signatureReceivedTemplate(config,admin);
        if(!template||!signatureReceivedReady(config)){await setStatus('waiting_setup');return null;}
        const payload=buildManagerRequestTemplate(config,admin,template,row.id,'signature',SIGNATURE_COPY);
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      if(n.event===MANAGER_WORK_NOTIFICATION){
        const row=await c.one('SELECT id,user_id,revision,status FROM entries WHERE id=?',[n.entry_id]);
        if(!managerWorkEnabled(config)||!row||row.status!=='submitted'||row.revision!==n.entry_revision||
          !await allowedWhatsAppEvent(c,MANAGER_WORK_NOTIFICATION)||!await activeRequester(c,row.user_id)){
          await setStatus('cancelled');return null;
        }
        const admin=await managerRecipient(c,config,config.whatsappManagerWorkAdmin);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const template=managerWorkTemplate(config,admin);
        if(!template||!managerWorkReady(config)){await setStatus('waiting_setup');return null;}
        const payload=buildManagerRequestTemplate(config,admin,template,row.id,'work',MANAGER_WORK_COPY);
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      if(n.event===MANAGER_MISSING_NOTIFICATION){
        const row=await c.one(unresolvedMissingAlert+' AND r.id=? AND r.work_date=? AND r.due_at<=?',[n.entry_id,parts.day,time.toISOString()]);
        if(!managerMissingEnabled(config)||!row||
          !await allowedWhatsAppEvent(c,MANAGER_MISSING_NOTIFICATION)||!await stillMissing(c,row,time)){
          await setStatus('cancelled');return null;
        }
        const admin=await managerRecipient(c,config,config.whatsappManagerMissingAdmin);
        if(!admin||admin.id!==n.user_id||tokenHash(admin.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const template=managerMissingTemplate(config,admin);
        if(!template||!managerMissingReady(config)){await setStatus('waiting_setup');return null;}
        const payload=buildManagerRequestTemplate(config,admin,template,row.id,'missing',MANAGER_MISSING_COPY);
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      const leave=isLeave(n.event), received=n.event===WORK_RECEIVED_NOTIFICATION;
      const row=await c.one(leave?'SELECT * FROM leave_requests WHERE id=? AND user_id=?':'SELECT * FROM entries WHERE id=? AND user_id=?',[n.entry_id,n.user_id]);
      if(received){
        if(!workReceivedEnabled(config)||!row||row.status!=='submitted'||Number(row.revision)!==Number(n.entry_revision)||
          !await allowedWhatsAppEvent(c,'work_received',n.user_id)){
          await setStatus('cancelled');return null;
        }
        const user=await eligibleWorkRecipient(c,config,row);
        if(!user||tokenHash(user.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
        const template=workReceivedTemplate(config,user);
        if(!template||!workReceivedReady(config)){await setStatus('waiting_setup');return null;}
        await setStatus('dispatching');
        return {id:n.id,payload:templateWithDates(config,user,template,row.work_date)};
      }
      if(!(leave?leaveEnabled(config):enabled(config))||!row||Number(row.revision)!==Number(n.entry_revision)||
        !(leave?validLeave(row,n.event):validEvent(row,n.event))||
        !await allowedWhatsAppEvent(c,leave?'leave_decision':'work_'+n.event,n.user_id)){
        await setStatus('cancelled');return null;
      }
      const user=leave?await recipient(c,config,row.user_id):await eligibleWorkRecipient(c,config,row);
      if(!user||tokenHash(user.phone)!==n.recipient_hash){await setStatus('cancelled');return null;}
      if(leave){
        if(!leaveDecisionReady(config)||!leaveDecisionTemplate(config,user)){await setStatus('waiting_setup');return null;}
        const payload=buildLeaveTemplate(config,user,row,n.event);
        await setStatus('dispatching');
        return {id:n.id,payload};
      }
      if(!workflowReady(config)||!workflowTemplate(config,user)){await setStatus('waiting_setup');return null;}
      const project=await c.one('SELECT code FROM projects WHERE id=?',[row.project_id]);
      if(!project){await setStatus('cancelled');return null;}
      const payload=buildWorkflowTemplate(config,user,row,project.code,n.event,await ownerOutcome(c,row,n.event));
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
