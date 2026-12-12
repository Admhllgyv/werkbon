import {fail} from './api-support.mjs';
import {tokenHash} from './auth.mjs';
import {checkWhatsAppConnection} from './whatsapp-connection-check.mjs';

const senderIdPattern=/^\d{1,40}$/;
const senderAction='whatsapp_company_sender_selected';
const contactAction='whatsapp_company_contact';
const contactWindow=24*60*60*1000;

function senderIds(config){
  const extra=(config.whatsappCompanySenderIds||'').split(',').map(id=>id.trim());
  return [...new Set([config.whatsappPhoneId,...extra].filter(id=>senderIdPattern.test(id||'')))];
}

function withSender(config,id){
  return Object.create(config,{whatsappPhoneId:{value:id,enumerable:true}});
}

export async function activeCompanyWhatsApp(c,config){
  const ids=senderIds(config);
  if(!ids.some(id=>id!==config.whatsappPhoneId))return config;
  const row=await c.one('SELECT entity_id FROM audit WHERE action=? ORDER BY id DESC LIMIT 1',[senderAction]);
  return row&&ids.includes(row.entity_id)?withSender(config,row.entity_id):config;
}

export async function companyWhatsAppSenders(c,config,fetchImpl){
  const {whatsappPhoneId:activeId}=await activeCompanyWhatsApp(c,config);
  const senders=await Promise.all(senderIds(config).map(async id=>{
    const checked=await checkWhatsAppConnection(withSender(config,id),fetchImpl);
    return {id,status:checked.status,number:checked.senderNumber||''};
  }));
  return {activeId,senders};
}

export async function verifyCompanySender(config,id,fetchImpl){
  if(!senderIds(config).includes(id))fail(422,'Bu gönderici sunucuda tanımlı değil.');
  const checked=await checkWhatsAppConnection(withSender(config,id),fetchImpl);
  if(checked.status!=='verified'||!checked.senderNumber)fail(422,'Firma numarası Meta’da doğrulanamadı.');
  return checked.senderNumber;
}

export async function selectCompanySender(c,db,config,admin,id){
  const current=await activeCompanyWhatsApp(c,config);
  if(current.whatsappPhoneId===id)return;
  // A reply already claimed by a worker belongs to the previous sending number.
  if(await c.one("SELECT 1 FROM whatsapp_incoming WHERE state='sending' AND created_at>=? LIMIT 1",
    [new Date(Date.now()-15*60*1000).toISOString()]))fail(409,'Bir WhatsApp yanıtı gönderiliyor. Biraz sonra tekrar deneyin.');
  await c.execute('DELETE FROM whatsapp_sessions');
  await c.execute("UPDATE whatsapp_incoming SET state='expired',reply_text='' WHERE state='pending'");
  await db.audit(c,admin.id,senderAction,id);
}

// Keep only the newest provider timestamp for each recipient and sending number.
export async function recordCompanyContact(c,db,senderId,person,eventTime){
  if(!senderIdPattern.test(senderId||'')||!Number.isFinite(eventTime))return;
  const phoneHash=tokenHash(person.phone);
  const previous=await c.one('SELECT id,details FROM audit WHERE action=? AND actor_id=? AND entity_id=?',
    [contactAction,person.id,senderId]);
  if(previous){
    if(JSON.parse(previous.details).eventTime>=eventTime)return;
    await c.execute('UPDATE audit SET details=?,created_at=? WHERE id=?',
      [JSON.stringify({eventTime,phoneHash}),new Date().toISOString(),previous.id]);
  }else await db.audit(c,person.id,contactAction,senderId,{eventTime,phoneHash});
}

export async function companyContactWindow(c,senderId,now=Date.now()){
  const rows=await c.query('SELECT actor_id,details FROM audit WHERE action=? AND entity_id=? AND created_at>=?',
    [contactAction,senderId,new Date(now-contactWindow).toISOString()]);
  const contacts=new Map(rows.map(row=>[row.actor_id,JSON.parse(row.details)]));
  return person=>{
    const contact=contacts.get(person.id);
    return contact?.phoneHash===tokenHash(person.phone)&&contact.eventTime>now-contactWindow;
  };
}
