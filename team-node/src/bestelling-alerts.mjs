/** Closed-APK intake. A mail alert is not proof of an order, customer approval or invoice eligibility. */
import {createHash} from 'node:crypto';
import {tokenHash,nowIso} from './auth.mjs';
import {fail} from './api-support.mjs';
import {mailboxConfigured,scanBestellingMail,downloadBestellingPdf,isBestellingFilename} from './bestelling-mail.mjs';
import {instantDate,localParts} from './reminders.mjs';
import {inSendingWindow} from './reminder-schedule.mjs';
import {effectiveWhatsAppWindow} from './whatsapp-window.mjs';
import {bestellingAlertFrom} from './whatsapp-event-settings.mjs';
import {pilotPhoneAllowed} from './whatsapp-scope.mjs';
import {reconcileReceivedStatuses} from './whatsapp.mjs';

const PHONE=/^\+[1-9]\d{7,14}$/;
const HEX=/^[a-f0-9]{64}$/;
const ISO=/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/;
const DAY_MS=86400000;
const STATUS=['pending','dispatching','accepted','sent','delivered','read','failed','uncertain','cancelled','expired','duplicate'];
const lock=c=>c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
function iso(v){return typeof v==='string'&&ISO.test(v)&&Number.isFinite(Date.parse(v))&&new Date(v).toISOString()===v;}
function name(v){return typeof v==='string'&&v.trim()===v&&v.length>0&&v.length<=200&&!/[\x00-\x1f\x7f]/.test(v);}
export function validateAlertBackup(table,row){
  if(table==='bestelling_mail_policies')return /^[a-f0-9]{32}$/.test(row.user_id)&&name(row.customer_name)&&tokenHash(row.customer_name)===row.customer_key&&iso(row.updated_at);
  return /^[a-f0-9]{32}$/.test(row.user_id)&&['id','customer_key','content_sha256','sender_hash','recipient_hash'].every(k=>HEX.test(row[k]))&&
    iso(row.received_at)&&iso(row.created_at)&&iso(row.updated_at)&&STATUS.includes(row.status)&&
    (row.message_id===null||(typeof row.message_id==='string'&&row.message_id.length>0&&row.message_id.length<=255));
}
export async function setBestellingPolicies(c,admin,names,stamp=nowIso()){
  if(!Array.isArray(names)||names.length>100||names.some(n=>!name(n))||new Set(names.map(n=>n.toUpperCase())).size!==names.length)
    fail(422,'Bestelling bildirim müşteri listesi geçersiz.');
  const previous=await c.query('SELECT customer_name FROM bestelling_mail_policies WHERE user_id=?',[admin.id]);
  if(JSON.stringify(previous.map(p=>p.customer_name).sort())===JSON.stringify([...names].sort()))return false;
  await c.execute('DELETE FROM bestelling_mail_policies WHERE user_id=?',[admin.id]);
  for(const n of names)await c.execute('INSERT INTO bestelling_mail_policies(user_id,customer_key,customer_name,updated_at) VALUES(?,?,?,?)',[admin.id,tokenHash(n),n,stamp]);
  return true;
}
export function bestellingTemplate(config, locale = config.bestellingAlertLanguage?.split('_')[0]){
  const name=config.bestellingAlertTemplate, language=config.bestellingAlertLanguage;
  return /^[a-z0-9_]{1,512}$/.test(name||'')&&/^(?:tr|nl|ro|en|fr|de|bg)(?:_[A-Z]{2})?$/.test(language||'')&&
    language.split('_')[0]===locale ? {name,language} : null;
}
export function alertConfigured(config){
  if(config.outboundEnabled!==true||config.bestellingAlertsEnabled!==true||!mailboxConfigured(config)||
    !/^[a-z0-9._-]{2,64}$/.test(config.bestellingOwnerUsername||'')||!iso(config.bestellingNotifyFrom)||
    !bestellingTemplate(config)||
    !config.whatsappToken||!/^\d{1,40}$/.test(config.whatsappPhoneId||'')||
    !/^v\d+\.\d+$/.test(config.whatsappGraphVersion||'')||!config.whatsappAppSecret||!config.whatsappVerifyToken)return false;
  try {const u=new URL(config.publicUrl);return u.protocol==='https:'&&!u.username&&!u.password&&!u.search&&!u.hash&&u.pathname==='/';}
  catch{return false;}
}
async function owner(c,config){
  const u=await c.one("SELECT id,username,role,active,phone,whatsapp_opt_in,preferred_language FROM users WHERE username=?",[config.bestellingOwnerUsername]);
  if(!u||u.username!==config.bestellingOwnerUsername||u.role!=='admin'||!Number(u.active)||!Number(u.whatsapp_opt_in)||
    !PHONE.test(u.phone||'')||!pilotPhoneAllowed(config,u.phone)||config.bestellingAlertLanguage.split('_')[0]!==u.preferred_language)return null;
  const phones=await c.query('SELECT id FROM users WHERE phone=? AND active=1 LIMIT 2',[u.phone]);
  return phones.length===1&&phones[0].id===u.id?u:null;
}
async function policies(c,config,u){
  const rows=await c.query('SELECT * FROM bestelling_mail_policies WHERE user_id=?',[u.id]);
  const names=new Set((config.bestellingMailSenders||[]).map(r=>r.customerName));
  return rows.filter(r=>names.has(r.customer_name)&&tokenHash(r.customer_name)===r.customer_key);
}
export function mailAlertCandidate(source,instant,from){
  if(!source||!Array.isArray(source.customerNames)||!source.customerNames.length||source.customerNames.length>20||source.customerNames.some(n=>!name(n))||new Set(source.customerNames).size!==source.customerNames.length||!iso(source.receivedAt)||!iso(from))return false;
  const received=Date.parse(source.receivedAt),now=instant.getTime();
  if(received<Date.parse(from)||received<now-2*DAY_MS||received>now)return false;
  // Metadata is untrusted: the alert is only a candidate, never financial approval.
  return isBestellingFilename(source.filename);
}
function sourceId(source){return tokenHash(JSON.stringify(['bestelling-mail-alert-v1',source.messageId,source.partId]));}
function allowSender(config,customer,senderHash){
  const rule=config.bestellingMailSenders.find(r=>r.customerName===customer);
  return !!rule&&rule.senders.some(s=>tokenHash(s)===senderHash);
}
// One office can send orders for several exact BE/NL customer cards. Do not
// guess which card applies. The durable scope is the sender, not a chosen card.
function senderScopeKey(senderHash){return tokenHash(JSON.stringify(['bestelling-sender-scope-v2',senderHash]));}
const genericCustomerLabel={tr:'Müşteri doğrulanacak',nl:'Klant nog te bepalen',ro:'Client de verificat',en:'Customer to verify',fr:'Client à vérifier',de:'Kunde zu prüfen',bg:'Клиент за проверка'};
async function enabledPolicy(c,config,u,key,senderHash){
  if(key===senderScopeKey(senderHash)){
    const eligible=(await policies(c,config,u)).filter(r=>allowSender(config,r.customer_name,senderHash));
    return eligible.length?{customer_name:genericCustomerLabel[u.preferred_language]||genericCustomerLabel.en}:null;
  }
  const row=await c.one('SELECT * FROM bestelling_mail_policies WHERE user_id=? AND customer_key=?',[u.id,key]);
  return row&&tokenHash(row.customer_name)===key&&allowSender(config,row.customer_name,senderHash)?row:null;
}
export async function planBestellingAlerts(db,{instant=new Date(),fetchImpl=globalThis.fetch,limit=4}={}){
  if(!Number.isInteger(limit)||limit<1||limit>4)throw new Error('Invalid mail alert limit');
  const time=instantDate(instant),stamp=time.toISOString(),config=db.config;
  const result={examined:0,queued:0,duplicates:0,truncated:false};
  await db.transaction(async c=>{
    await lock(c);
    await c.execute("UPDATE bestelling_mail_alerts SET status='uncertain',updated_at=? WHERE status='dispatching' AND updated_at<?",[stamp,new Date(time.getTime()-5*60000).toISOString()]);
    await c.execute("UPDATE bestelling_mail_alerts SET status='expired',updated_at=? WHERE status='pending' AND received_at<?",[stamp,new Date(time.getTime()-2*DAY_MS).toISOString()]);
  });
  if(!alertConfigured(config))return result;
  const from=await bestellingAlertFrom(db,config.bestellingNotifyFrom);
  if(!from)return result;
  const u=await owner(db,config);if(!u)return result;
  const ps=await policies(db,config,u);if(!ps.length)return result;
  const names=ps.map(p=>p.customer_name);
  const scanned=await scanBestellingMail(config,names,{fetchImpl,recentDays:2});
  result.truncated=scanned.truncated;
  const eligible=scanned.candidates.filter(s=>mailAlertCandidate(s,time,from));
  // Process oldest first among the bounded mailbox page; ignore already seen source IDs.
  for(const source of [...eligible].reverse()){
    if(result.examined>=limit){result.truncated=true;break;}
    const id=sourceId(source);
    if(await db.one('SELECT id FROM bestelling_mail_alerts WHERE id=?',[id]))continue;
    result.examined++;
    const senderHash=tokenHash(source.sender);
    const key=source.customerNames.length===1?tokenHash(source.customerNames[0]):senderScopeKey(senderHash);
    const pdf=await downloadBestellingPdf(config,source.customerNames,source.messageId,source.partId,{fetchImpl});
    const digest=createHash('sha256').update(pdf).digest('hex');
    const inserted=await db.transaction(async c=>{
      await lock(c);
      if(!alertConfigured(config))return null;
      const currentFrom=await bestellingAlertFrom(c,config.bestellingNotifyFrom);
      if(!currentFrom||source.receivedAt<currentFrom||
        await c.one('SELECT id FROM bestelling_mail_alerts WHERE id=?',[id]))return null;
      const latest=await owner(c,config);
      if(!latest||latest.id!==u.id||latest.phone!==u.phone||!await enabledPolicy(c,config,latest,key,senderHash))return null;
      const duplicate=!!await c.one("SELECT id FROM bestelling_mail_alerts WHERE (customer_key=? OR sender_hash=?) AND content_sha256=? AND status<>'duplicate' LIMIT 1",[key,senderHash,digest]);
      const status=duplicate?'duplicate':'pending';
      await c.execute('INSERT INTO bestelling_mail_alerts(id,user_id,customer_key,content_sha256,sender_hash,recipient_hash,received_at,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',
        [id,u.id,key,digest,senderHash,tokenHash(u.phone),source.receivedAt,status,stamp,stamp]);
      return status;
    });
    if(inserted==='pending')result.queued++;
    if(inserted==='duplicate')result.duplicates++;
  }
  return result;
}
export function buildBestellingAlert(config,u,policy,receivedAt){
  if(!alertConfigured(config)||!name(policy.customer_name)||!iso(receivedAt))throw new Error('Bestelling bildirim ayarı geçersiz.');
  const day=localParts(new Date(receivedAt)).day;
  // Never send email body, sender, subject, PDF, order totals, or a claim of approval.
  return {messaging_product:'whatsapp',to:u.phone.slice(1),type:'template',
    template:{name:config.bestellingAlertTemplate,language:{code:config.bestellingAlertLanguage},components:[{type:'body',parameters:
      [policy.customer_name,day].map(text=>({type:'text',text}))}]}};
}
async function send(config,payload,fetchImpl){
  const r=await fetchImpl('https://graph.facebook.com/'+config.whatsappGraphVersion+'/'+config.whatsappPhoneId+'/messages',{
    method:'POST',headers:{authorization:'Bearer '+config.whatsappToken,'content-type':'application/json'},
    body:JSON.stringify(payload),signal:AbortSignal.timeout(10000),redirect:'error'});
  if(!r.ok)throw new Error('Provider response uncertain');
  const id=(await r.json())?.messages?.[0]?.id;
  if(typeof id!=='string'||!id||id.length>255)throw new Error('Provider response uncertain');
  return id;
}
export async function deliverBestellingAlerts(db,{instant,fetchImpl=globalThis.fetch,limit=3}={}){
  if(!Number.isInteger(limit)||limit<1||limit>3)throw new Error('Invalid mail delivery limit');
  const clock=instant===undefined?()=>new Date():()=>instantDate(instant);
  const config=db.config,result={examined:0,accepted:0,uncertain:0};
  if(!alertConfigured(config)||!await bestellingAlertFrom(db,config.bestellingNotifyFrom))return result;
  const started=localParts(clock()),window=await effectiveWhatsAppWindow(db,started.day);
  if(!inSendingWindow(started,window))return result;
  const items=await db.query("SELECT id FROM bestelling_mail_alerts WHERE status='pending' ORDER BY received_at,id LIMIT ?",[limit]);
  for(const item of items){
    const time=clock(),parts=localParts(time),stamp=time.toISOString();
    if(parts.day!==started.day||!inSendingWindow(parts,window))break;
    result.examined++;
    const claim=await db.transaction(async c=>{
      await lock(c);
      if(!alertConfigured(config))return null;
      const from=await bestellingAlertFrom(c,config.bestellingNotifyFrom);
      if(!from)return null;
      const row=await c.one('SELECT * FROM bestelling_mail_alerts WHERE id=?',[item.id]);
      if(!row||row.status!=='pending')return null;
      const set=status=>c.execute('UPDATE bestelling_mail_alerts SET status=?,updated_at=? WHERE id=?',[status,stamp,row.id]);
      if(Date.parse(row.received_at)<time.getTime()-2*DAY_MS||row.received_at<from){await set('expired');return null;}
      const u=await owner(c,config);
      if(!u||u.id!==row.user_id||tokenHash(u.phone)!==row.recipient_hash){await set('cancelled');return null;}
      const policy=await enabledPolicy(c,config,u,row.customer_key,row.sender_hash);
      if(!policy){await set('cancelled');return null;}
      await set('dispatching');
      return {id:row.id,payload:buildBestellingAlert(config,u,policy,row.received_at)};
    });
    if(!claim)continue;
    try{
      const messageId=await send(config,claim.payload,fetchImpl);
      await db.transaction(async c=>{
        await lock(c);
        await c.execute("UPDATE bestelling_mail_alerts SET status='accepted',message_id=?,updated_at=? WHERE id=? AND status='dispatching'",[messageId,clock().toISOString(),claim.id]);
        await reconcileReceivedStatuses(c,messageId);
      });
      result.accepted++;
    }catch{
      await db.transaction(async c=>{
        await lock(c);
        await c.execute("UPDATE bestelling_mail_alerts SET status='uncertain',updated_at=? WHERE id=? AND status='dispatching'",[clock().toISOString(),claim.id]);
      });
      result.uncertain++;
    }
  }
  return result;
}
export async function tickBestellingAlerts(db,options={}){
  const plan=await planBestellingAlerts(db,options);
  const delivery=await deliverBestellingAlerts(db,{instant:options.instant,fetchImpl:options.fetchImpl});
  return {plan,delivery};
}
