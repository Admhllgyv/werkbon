import {fail} from './api-support.mjs';
import {companyContactWindow} from './company-whatsapp.mjs';
import {pilotPhoneAllowed} from './whatsapp-scope.mjs';

const requestAction='whatsapp_delivery_test_requested';
const outcomeAction='whatsapp_delivery_test_outcome';
const manualRequestAction='whatsapp_company_message_requested';
const manualOutcomeAction='whatsapp_company_message_outcome';
const idPattern=/^[a-f0-9]{32}$/;

export function deliveryTestSetupIssue(config){
  if(!config.outboundEnabled&&!config.whatsappManualTestEnabled)return 'Sunucuda elle WhatsApp testi kapalı.';
  if(!config.whatsappToken||!/^\d{1,40}$/.test(config.whatsappPhoneId)||!/^v\d+\.\d+$/.test(config.whatsappGraphVersion))
    return 'Meta gönderici ayarları eksik.';
  if(!config.whatsappAppSecret||!config.whatsappVerifyToken)return 'Teslimat için Meta webhook ayarları eksik.';
  if(!/^[a-z0-9_]{1,512}$/.test(config.whatsappTestTemplate)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(config.whatsappTestLanguage))
    return 'Parametresiz Meta test şablonu veya dili geçersiz.';
  return '';
}

async function recipients(c,actorId){
  return c.query(
    'SELECT u.id,u.name,l.source_worker,u.phone,u.whatsapp_opt_in,u.active,(SELECT COUNT(*) FROM users other WHERE other.phone=u.phone AND other.active=1) AS phone_count FROM users u LEFT JOIN apk_worker_links l ON l.user_id=u.id WHERE u.active=1 AND (u.id=? OR l.user_id IS NOT NULL) ORDER BY u.name,u.id LIMIT 501',
    [actorId]);
}

function blocked(config,person){
  if(!person.phone)return 'Kayıtlı telefon yok.';
  if(!Number(person.whatsapp_opt_in))return 'WhatsApp izni yok.';
  if(Number(person.phone_count)!==1)return 'Telefon birden fazla etkin hesaba bağlı.';
  if(!pilotPhoneAllowed(config,person.phone))return 'Telefon sunucunun test listesinde yok.';
  return '';
}

async function managerPhoneConflicts(c,actorId){
  const keep=await c.one("SELECT u.phone FROM users u JOIN apk_worker_links l ON l.user_id=u.id WHERE u.id=? AND u.active=1 AND u.role='admin'",[actorId]);
  if(!keep?.phone)return [];
  return c.query("SELECT u.id,u.name,u.username,l.source_worker FROM users u LEFT JOIN apk_worker_links l ON l.user_id=u.id WHERE u.active=1 AND u.phone=? AND u.id<>? ORDER BY u.id LIMIT 40",[keep.phone,actorId]);
}

export async function closeUnusedPhoneConflict(c,db,actorId,otherId){
  if(!idPattern.test(otherId)||actorId===otherId)fail(422,'Hesap kimliği geçersiz.');
  const target=(await managerPhoneConflicts(c,actorId)).find(row=>row.id===otherId);
  if(!target||target.source_worker)fail(409,'Bu hesap bağlı veya çakışma değişti. Hesap kapatılmadı.');
  await c.execute('UPDATE users SET active=0,whatsapp_opt_in=0 WHERE id=?',[otherId]);
  await c.execute('DELETE FROM sessions WHERE user_id=?',[otherId]);
  await c.execute('DELETE FROM whatsapp_sessions WHERE user_id=?',[otherId]);
  await db.audit(c,actorId,'unused_phone_conflict_closed',otherId);
  return {ok:true};
}

export async function listDeliveryTestRecipients(c,config,actorId){
  const people=await recipients(c,actorId);
  if(people.length>500)fail(422,'Test alıcı listesi çok büyük.');
  const conflicts=(await managerPhoneConflicts(c,actorId)).map(row=>({
    id:row.id,name:row.source_worker||row.name,username:row.username,closable:!row.source_worker
  }));
  return {setupIssue:deliveryTestSetupIssue(config),conflicts,recipients:people.map(person=>({id:person.id,name:person.source_worker||person.name,reason:blocked(config,person)}))};
}

function companyMessageIssue(config){
  return config.whatsappAssistantReady?'':'Firma göndericisi ve gelen mesaj webhook’u hazır değil.';
}

function companyRecipientIssue(config,person,hasWindow){
  return blocked(config,person)||(hasWindow(person)?'':'Son 24 saatte firma numarasına yeni mesaj gelmedi.');
}

export async function listCompanyMessageRecipients(c,config,actorId){
  const people=await recipients(c,actorId);
  if(people.length>500)fail(422,'Alıcı listesi çok büyük.');
  const setupIssue=companyMessageIssue(config);
  const hasWindow=setupIssue?()=>false:await companyContactWindow(c,config.whatsappPhoneId);
  return {senderId:config.whatsappPhoneId,setupIssue,recipients:people.map(person=>({
    id:person.id,name:person.source_worker||person.name,reason:companyRecipientIssue(config,person,hasWindow)
  }))};
}

export async function prepareDeliveryTest(c,db,config,actor,requestId,recipientId,manual){
  const action=manual?manualRequestAction:requestAction;
  if(!idPattern.test(requestId)||!idPattern.test(recipientId))fail(422,'Test isteği veya alıcı geçersiz.');
  const previous=await c.one('SELECT details FROM audit WHERE actor_id=? AND action=? AND entity_id=?',[actor.id,action,requestId]);
  if(previous){
    if(JSON.parse(previous.details).recipientId!==recipientId)fail(409,'Test isteğinin alıcısı değişti.');
    return null;
  }
  const person=(await recipients(c,actor.id)).find(row=>row.id===recipientId);
  if(!person)fail(404,'Etkin ve bağlı alıcı bulunamadı.');
  if(manual&&manual.senderId!==config.whatsappPhoneId)fail(409,'Firma numarası değişti. Alıcı listesini yenileyin.');
  const setupIssue=manual?companyMessageIssue(config):deliveryTestSetupIssue(config);
  const reason=setupIssue||(manual?companyRecipientIssue(config,person,await companyContactWindow(c,config.whatsappPhoneId)):blocked(config,person));
  if(reason)fail(422,reason);
  if(!manual){
    const recent=new Date(Date.now()-30_000).toISOString();
    if(await c.one('SELECT 1 FROM audit WHERE actor_id=? AND action=? AND created_at>=? LIMIT 1',[actor.id,action,recent]))
      fail(429,'Yeni bir test için 30 saniye bekleyin.');
  }
  await db.audit(c,actor.id,action,requestId,{recipientId});
  if(manual)return {messaging_product:'whatsapp',to:person.phone.slice(1),type:'text',text:{body:manual.message}};
  return {messaging_product:'whatsapp',to:person.phone.slice(1),type:'template',
    template:{name:config.whatsappTestTemplate,language:{code:config.whatsappTestLanguage}}};
}

export async function deliverExplicitWhatsApp(config,payload,fetchImpl){
  try{
    const response=await fetchImpl('https://graph.facebook.com/'+config.whatsappGraphVersion+'/'+config.whatsappPhoneId+'/messages',{
      method:'POST',headers:{authorization:'Bearer '+config.whatsappToken,'content-type':'application/json'},
      body:JSON.stringify(payload),signal:AbortSignal.timeout(10_000),redirect:'error',
    });
    if(response.status===429)return {state:'rate_limited'};
    if(response.status>=500)return {state:'uncertain'};
    if(!response.ok){
      const code=await response.json().then(data=>data?.error?.code).catch(()=>null);
      return {state:'rejected',code:Number.isInteger(code)?code:null};
    }
    const result=await response.json();
    const messageId=result?.messages?.[0]?.id;
    return typeof messageId==='string'&&messageId.length>0&&messageId.length<=255?
      {state:'accepted',messageId}:{state:'uncertain'};
  }catch{return {state:'uncertain'};}
}

export async function recordDeliveryTest(db,actorId,requestId,outcome,manual){
  await db.audit(db,actorId,manual?manualOutcomeAction:outcomeAction,requestId,outcome);
}

export async function readDeliveryTest(c,actorId,requestId,manual){
  if(!idPattern.test(requestId))fail(404,'Test kaydı bulunamadı.');
  const row=await c.one('SELECT details FROM audit WHERE actor_id=? AND entity_id=? AND action=? ORDER BY id DESC LIMIT 1',
    [actorId,requestId,manual?manualOutcomeAction:outcomeAction]);
  if(!row){
    if(!await c.one('SELECT 1 FROM audit WHERE actor_id=? AND entity_id=? AND action=?',[actorId,requestId,manual?manualRequestAction:requestAction]))
      fail(404,'Test kaydı bulunamadı.');
    return {state:'pending'};
  }
  const {state,messageId,code}=JSON.parse(row.details);
  if(state!=='accepted')return {state,...(Number.isInteger(code)?{code}:{})};
  const events=new Set((await c.query('SELECT DISTINCT state FROM webhook_events WHERE message_id=?',[messageId])).map(event=>event.state));
  const delivery=['read','delivered','failed','sent'].find(status=>events.has(status));
  return {state:delivery??'accepted'};
}
