/** Customer-specific, bounded signature reminder queue. No actual sends unless all pilot gates pass. */
import {tokenHash} from './auth.mjs';
import {monday,unsignedProjectWork} from './people.mjs';
import {instantDate,localParts} from './reminders.mjs';
import {clockMinutes,inSendingWindow} from './reminder-schedule.mjs';
import {effectiveWhatsAppWindow} from './whatsapp-window.mjs';
import {allowedWhatsAppEvent} from './whatsapp-event-settings.mjs';
import {customerWorkflowForProject} from './customer-workflows.mjs';
import {pilotPhoneAllowed,pilotPhones} from './whatsapp-scope.mjs';
import {reconcileReceivedStatuses} from './whatsapp.mjs';

const ACTIVE="('pending','waiting_setup')";
const lock=c=>c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
const enabled=c=>c.outboundEnabled===true&&c.whatsappSignatureEnabled===true;
const PHONE=/^\+[1-9]\d{7,14}$/;
const LOCALES=['tr','nl','ro','en','fr','de','bg'];
export function signatureReminderId(userId,projectId,day){return tokenHash(JSON.stringify(['signature-reminder-v1',userId,projectId,day]));}
export function signatureTemplate(config,user){
  const locale=user.preferred_language||'tr',t=config.whatsappSignatureTemplates?.[locale];
  return LOCALES.includes(locale)&&t&&/^[a-z0-9_]{1,512}$/.test(t.name||'')&&/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(t.language||'')&&t.language.split('_')[0]===locale?t:null;
}
function ready(config,user){
  if(!enabled(config)||!config.whatsappToken||!/^\d{1,40}$/.test(config.whatsappPhoneId||'')||
    !/^v\d+\.\d+$/.test(config.whatsappGraphVersion||'')||!config.whatsappAppSecret||!config.whatsappVerifyToken||
    pilotPhones(config).length===0||!signatureTemplate(config,user))return false;
  try {const u=new URL(config.publicUrl);return u.protocol==='https:'&&!u.username&&!u.password&&!u.search&&!u.hash&&u.pathname==='/';}
  catch{return false;}
}
async function eligible(c,config,user){
  if(!user||user.role!=='employee'||!Number(user.active)||!Number(user.whatsapp_opt_in)||
    !PHONE.test(user.phone||'')||!pilotPhoneAllowed(config,user.phone))return false;
  const owners=await c.query('SELECT id FROM users WHERE phone=? AND active=1 LIMIT 2',[user.phone]);
  return owners.length===1&&owners[0].id===user.id&&await allowedWhatsAppEvent(c,'signature_missing',user.id);
}
function weekDays(user){
  try{const parsed=JSON.parse(user.work_days);return Array.isArray(parsed)?parsed.filter(d=>Number.isInteger(d)&&d>=0&&d<=6):[];}
  catch{return [];}
}
async function shifts(c,userId,week,day){
  return c.query("SELECT project_id,work_date,`start`,`end` FROM entries WHERE user_id=? AND work_date BETWEEN ? AND ? AND status IN ('draft','submitted','approved','imported') UNION ALL SELECT project_id,work_date,`start`,`end` FROM apk_work WHERE user_id=? AND work_date BETWEEN ? AND ?",
    [userId,week,day,userId,week,day]);
}
const order=(day,time)=>day+'T'+time;
/** A switch is observed, never inferred from multiple permanent project assignments. */
export function reminderDue(user,rows,projectId,parts,clock='14:30'){
  const hhmm=String(parts.hour).padStart(2,'0')+':'+String(parts.minute).padStart(2,'0');
  const now=order(parts.day,hhmm);
  const own=rows.filter(r=>r.project_id===projectId&&r.end&&order(r.work_date,r.end)<=now);
  if(!own.length)return false;
  const latest=own.map(r=>order(r.work_date,r.end)).sort().at(-1);
  // Do not request a signature while the project still has a current open/future shift.
  if(rows.some(r=>r.project_id===projectId&&(!r.end||order(r.work_date,r.end)>now)))return false;
  const firstLater=rows.filter(r=>r.project_id!==projectId&&order(r.work_date,r.start)>=latest&&order(r.work_date,r.start)<=now)
    .map(r=>order(r.work_date,r.start)).sort()[0];
  const changedToday=firstLater?.slice(0,10)===parts.day;
  const days=weekDays(user),weekday=(new Date(parts.day+'T12:00:00Z').getUTCDay()+6)%7;
  const lastDay=days.length>0&&weekday===Math.max(...days);
  return Boolean(changedToday||(lastDay&&parts.hour*60+parts.minute>=clockMinutes(clock)));
}
async function candidate(c,config,user,projectId,parts,rows){
  const policy=await customerWorkflowForProject(c,projectId);
  if(!policy||!Number(policy.signature_required)||!Number(policy.signature_reminder)||!Number(policy.whatsapp_updates))return null;
  const project=await c.one('SELECT id,code FROM projects WHERE id=? AND active=1',[projectId]);
  if(!project||!reminderDue(user,rows,projectId,parts,config.signatureReminderClock||'14:30'))return null;
  if(await c.one('SELECT 1 FROM absences WHERE user_id=? AND work_date=?',[user.id,parts.day]))return null;
  if(await c.one("SELECT 1 FROM leave_requests WHERE user_id=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1",[user.id,parts.day,parts.day]))return null;
  const missing=await unsignedProjectWork(c,user.id,projectId,monday(parts.day),parts.day);
  const now=order(parts.day,String(parts.hour).padStart(2,'0')+':'+String(parts.minute).padStart(2,'0'));
  const dates=[...new Set(missing.filter(r=>order(r.workDate,r.end)<=now).map(r=>r.workDate))].sort();
  if(!dates.length)return null;
  return {project,dates};
}
export function buildSignatureReminder(config,user,target){
  const t=signatureTemplate(config,user);
  if(!ready(config,user)||!t)throw new Error('İmza hatırlatma şablonu eksik.');
  const code=String(target.project.code||'').replace(/[\x00-\x1f\x7f\s]+/g,' ').trim().slice(0,80);
  if(!code||target.dates.length<1||target.dates.length>7)throw new Error('İmza hatırlatma dönemi geçersiz.');
  return {messaging_product:'whatsapp',to:user.phone.slice(1),type:'template',
    template:{name:t.name,language:{code:t.language},components:[{type:'body',parameters:
      [code,target.dates.join(', '),config.publicUrl].map(text=>({type:'text',text}))}]}};
}
export async function planSignatureReminders(db,instant=new Date()){
  const time=instantDate(instant),parts=localParts(time),config=db.config,stamp=time.toISOString();
  return db.transaction(async c=>{
    await lock(c);
    await c.execute("UPDATE signature_reminders SET status='uncertain',updated_at=? WHERE status='dispatching' AND updated_at<?",[stamp,new Date(time.getTime()-5*60000).toISOString()]);
    await c.execute("UPDATE signature_reminders SET status='expired',updated_at=? WHERE status IN "+ACTIVE+" AND work_date<?",[stamp,parts.day]);
    if(!enabled(config)){
      await c.execute("UPDATE signature_reminders SET status='cancelled',updated_at=? WHERE status IN "+ACTIVE,[stamp]);return 0;
    }
    if(!inSendingWindow(parts,await effectiveWhatsAppWindow(c,parts.day)))return 0;
    const users=await c.query("SELECT * FROM users WHERE role='employee' AND active=1");
    let inserted=0;
    for(const user of users){
      if(!await eligible(c,config,user))continue;
      const rows=await shifts(c,user.id,monday(parts.day),parts.day);
      for(const projectId of new Set(rows.map(r=>r.project_id))){
        const id=signatureReminderId(user.id,projectId,parts.day);
        if(await c.one('SELECT id FROM signature_reminders WHERE id=?',[id]))continue;
        const target=await candidate(c,config,user,projectId,parts,rows);
        if(!target)continue;
        const result=await c.execute("INSERT IGNORE INTO signature_reminders(id,user_id,project_id,work_date,week_start,recipient_hash,status,created_at,updated_at) VALUES(?,?,?,?,?,?,'pending',?,?)",
          [id,user.id,projectId,parts.day,monday(parts.day),tokenHash(user.phone),stamp,stamp]);
        inserted+=Number(result.affectedRows||0);
      }
    }
    return inserted;
  });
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
export async function deliverSignatureReminders(db,{instant,fetchImpl=globalThis.fetch,limit=3}={}){
  if(!Number.isInteger(limit)||limit<1||limit>3)throw new Error('Invalid signature reminder limit');
  const clock=instant===undefined?()=>new Date():()=>instantDate(instant);
  const config=db.config,result={examined:0,accepted:0,uncertain:0};
  const started=localParts(clock());
  if(!enabled(config))return result;
  const window=await effectiveWhatsAppWindow(db,started.day);
  if(!inSendingWindow(started,window))return result;
  const items=await db.query("SELECT id FROM signature_reminders WHERE work_date=? AND status IN "+ACTIVE+" ORDER BY (status='waiting_setup'),created_at,id LIMIT ?",[started.day,limit]);
  for(const item of items){
    const time=clock(),parts=localParts(time),stamp=time.toISOString();
    if(parts.day!==started.day||!inSendingWindow(parts,window))break;
    result.examined++;
    const claim=await db.transaction(async c=>{
      await lock(c);
      const n=await c.one('SELECT * FROM signature_reminders WHERE id=?',[item.id]);
      if(!n||!['pending','waiting_setup'].includes(n.status))return null;
      const status=value=>c.execute('UPDATE signature_reminders SET status=?,updated_at=? WHERE id=?',[value,stamp,n.id]);
      if(n.work_date!==parts.day){await status('expired');return null;}
      const user=await c.one('SELECT * FROM users WHERE id=?',[n.user_id]);
      if(!await eligible(c,config,user)||tokenHash(user.phone)!==n.recipient_hash){await status('cancelled');return null;}
      const rows=await shifts(c,user.id,n.week_start,parts.day);
      // Re-read policy, completed work and signature coverage inside the send-claim transaction.
      const target=await candidate(c,config,user,n.project_id,parts,rows);
      if(!target){await status('cancelled');return null;}
      if(!ready(config,user)){await status('waiting_setup');return null;}
      const payload=buildSignatureReminder(config,user,target);
      await status('dispatching');
      return {id:n.id,payload};
    });
    if(!claim)continue;
    try{
      const messageId=await send(config,claim.payload,fetchImpl);
      await db.transaction(async c=>{
        await lock(c);
        await c.execute("UPDATE signature_reminders SET status='accepted',message_id=?,updated_at=? WHERE id=? AND status='dispatching'",[messageId,clock().toISOString(),claim.id]);
        await reconcileReceivedStatuses(c,messageId);
      });
      result.accepted++;
    }catch{
      await db.transaction(async c=>{
        await lock(c);
        await c.execute("UPDATE signature_reminders SET status='uncertain',updated_at=? WHERE id=? AND status='dispatching'",[clock().toISOString(),claim.id]);
      });
      result.uncertain++;
    }
  }
  return result;
}
export async function tickSignatureReminders(db,options={}){
  await planSignatureReminders(db,options.instant??new Date());
  return deliverSignatureReminders(db,options);
}
