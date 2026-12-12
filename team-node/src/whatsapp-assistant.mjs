/** Bounded employee WhatsApp conversation. No write without explicit confirmation. */
import {createHash,randomBytes} from 'node:crypto';
import {newId} from './auth.mjs';
import {minute,todayAmsterdam,body,schemas} from './api-support.mjs';
import {normalLeave,plusDays} from './people.mjs';
import {normalize,isAmbiguous,intentOf,parseTime,breakFrom,leaveDates,workDay,explicitProject,fullShift,workLocation} from './whatsapp-parser.mjs';
import {place,activeRequest,storeWorkRequest} from './whatsapp-work.mjs';
import {copyFor} from './whatsapp-copy.mjs';
import {pilotPhoneAllowed} from './whatsapp-scope.mjs';
import {activeCompanyWhatsApp,recordCompanyContact} from './company-whatsapp.mjs';
import {enqueueLeaveRequest} from './workflow-notifications.mjs';

const PHONE=/^\+[1-9]\d{7,14}$/;
const BUTTON_ID=/^adm:[a-f0-9]{32}:(confirm|edit|cancel)$/;
const token=()=>randomBytes(16).toString('hex');
const buttonId=(nonce,action)=>'adm:'+nonce+':'+action;
const lock=c=>c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
const sessionMs=30*60000,replyMs=15*60000;
const enabled=config=>config.whatsappAssistantReady===true;

// Diagnostic output is limited to fixed reason names and aggregate counts.
function countDiagnostic(d,key){if(d)d[key]=(d[key]||0)+1;}
export function extractIncoming(body,phoneId,instant=new Date(),diagnostics){
  if(body?.object!=='whatsapp_business_account'||!Array.isArray(body.entry)||!phoneId){countDiagnostic(diagnostics,'invalid_envelope');return [];}
  const events=[];
  for(const entry of body.entry)for(const change of Array.isArray(entry?.changes)?entry.changes:[]){
    const v=change?.value;
    if(change?.field!=='messages'){countDiagnostic(diagnostics,'other_field');continue;}
    if(v?.metadata?.phone_number_id!==phoneId){countDiagnostic(diagnostics,'phone_id_mismatch');continue;}
    if(v.messaging_product!=='whatsapp'||!Array.isArray(v.messages)){countDiagnostic(diagnostics,'no_incoming_messages');continue;}
    for(const m of v.messages){
      if(events.length>=20)throw Object.assign(new Error('Too many messages'),{status:413});
      countDiagnostic(diagnostics,'incoming');
      let text='',clicked=null;
      if(m?.type==='interactive'){
        const id=m.interactive?.button_reply?.id;
        if(m.interactive?.type!=='button_reply'||typeof id!=='string'||!BUTTON_ID.test(id)){countDiagnostic(diagnostics,'unsupported_interactive');continue;}
        clicked=id; // Never trust the visible title as a decision.
      }else if(m?.type==='text'&&typeof m.text?.body==='string'&&m.text.body.trim()&&m.text.body.length<=2000){
        text=m.text.body.trim();
      }else{countDiagnostic(diagnostics,'unsupported_text');continue;}
      if(typeof m.id!=='string'||!m.id||m.id.length>255||typeof m.from!=='string'||!PHONE.test('+'+m.from)){countDiagnostic(diagnostics,'invalid_sender_or_id');continue;}
      if(typeof m.timestamp!=='string'||!/^\d{10}$/.test(m.timestamp)){countDiagnostic(diagnostics,'invalid_timestamp');continue;}
      const time=Number(m.timestamp)*1000,age=instant.getTime()-time;
      if(age>3600000||age< -60000){countDiagnostic(diagnostics,'timestamp_outside_window');continue;}
      countDiagnostic(diagnostics,'eligible_event');
      events.push({key:createHash('sha256').update(phoneId+'\0'+m.id).digest('hex'),phone:'+'+m.from,text,time,...(clicked?{buttonId:clicked}:{})});
    }
  }
  return events.sort((a,b)=>a.time-b.time);
}
async function employee(c,config,phone){
  // Test recipients must also match exactly one active consenting employee.
  if(!pilotPhoneAllowed(config,phone))return null;
  const rows=await c.query('SELECT u.*,l.user_id AS apk_link FROM users u LEFT JOIN apk_worker_links l ON l.user_id=u.id WHERE u.phone=? AND u.active=1 LIMIT 2',[phone]);
  const user=rows[0];
  return rows.length===1&&(user.role==='employee'||user.apk_link)&&Number(user.active)&&Number(user.whatsapp_opt_in)?user:null;
}
async function clear(c,u){await c.execute('DELETE FROM whatsapp_sessions WHERE user_id=?',[u.id]);}
async function persist(c,u,s,instant){
  s.phone=u.phone;s.language=u.preferred_language;
  await c.execute('INSERT INTO whatsapp_sessions(user_id,pending_kind,pending_json,expires_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE pending_kind=VALUES(pending_kind),pending_json=VALUES(pending_json),expires_at=VALUES(expires_at)',
    [u.id,s.kind,JSON.stringify(s),new Date(instant.getTime()+sessionMs).toISOString()]);
}
const project=async(c,id)=>id?c.one('SELECT * FROM projects WHERE id=? AND active=1',[id]):null;
const label=p=>[p.code,p.city,p.name].filter(Boolean).join(' · ').replace(/[\u0000-\u001f\u007f]+/g,' ').slice(0,240);
async function findProject(c,input){
  const q=normalize(input);
  if(!q||q.length>200)return null;
  const codes=await c.query('SELECT * FROM projects WHERE active=1 AND code=? LIMIT 2',[input.trim()]);
  if(codes.length===1)return codes[0];
  if(codes.length>1)return null;
  const rows=await c.query('SELECT * FROM projects WHERE active=1 ORDER BY city,name,id LIMIT 501');
  if(rows.length>500)return null; // use exact code for large catalogues
  const exact=rows.filter(p=>[p.code,p.city,p.name].some(v=>normalize(v)===q));
  if(exact.length===1)return exact[0];
  if(exact.length||q.length<3)return null;
  const partial=rows.filter(p=>[p.city,p.name].some(v=>normalize(v).includes(q)));
  return partial.length===1?partial[0]:null;
}
async function askProject(c,copy,config){
  const rows=await c.query('SELECT code,city,name FROM projects WHERE active=1 ORDER BY city,name,id LIMIT 5');
  return [copy.askProject,...rows.map(label),config.publicUrl].join('\n');
}
function clock(time){
  const parts=new Intl.DateTimeFormat('en-GB',{timeZone:'Europe/Amsterdam',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(new Date(time));
  return Number(parts.find(x=>x.type==='hour').value)*60+Number(parts.find(x=>x.type==='minute').value);
}
function display(s,copy,p){
  const lines=s.kind==='leave'?[copy.leave,copy.start+': '+s.startDate,copy.end+': '+s.endDate]:
    [copy.work,copy.day+': '+s.day,
      ...(s.intake?[copy.city+': '+s.city,copy.company+': '+s.company,copy.managerMaps]:[copy.project+': '+label(p)]),
      ...(s.intake&&s.projectHint?[copy.project+': '+s.projectHint]:[]),copy.start+': '+s.start,
      ...(s.end?[copy.end+': '+s.end,copy.pause+': '+s.breakMinutes]:[]),...(!s.intake&&!s.existingId?[copy.change]:[])];
  const text=[...lines,'',copy.confirmHelp].join('\n');
  const buttons=['confirm','edit','cancel'].map(action=>({id:buttonId(s.nonce,action),title:copy[action]}));
  return {text,buttons};
}
function editableFields(s,copy){
  const fields=[['start',copy.start]];
  if(s.kind==='end')fields.push(['end',copy.end],['pause',copy.pause]);
  if(s.intake)fields.push(['city',copy.city],['company',copy.company]);
  else if(!s.existingId)fields.push(['project',copy.project]);
  return fields;
}
function editMenu(s,copy){
  return [copy.editHelp,...editableFields(s,copy).map((field,index)=>(index+1)+'. '+field[1]),copy.cancel].join('\n');
}
async function beginEdit(c,u,s,copy,instant){
  delete s.nonce;delete s.code;
  s.step=s.kind==='leave'?'dates':'edit_select';
  await persist(c,u,s,instant);
  return s.kind==='leave'?copy.askDates:editMenu(s,copy);
}
async function currentPreview(c,u,s,copy,config,instant){
  if(!/^[a-f0-9]{32}$/.test(s.nonce||''))return advance(c,u,s,copy,config,instant);
  const p=s.kind==='leave'||s.intake?null:await project(c,s.projectId);
  if(s.kind!=='leave'&&!s.intake&&!p)return advance(c,u,s,copy,config,instant);
  return display(s,copy,p);
}
async function advance(c,u,s,copy,config,instant){
  let p=null;
  if(s.kind==='leave'){
    if(!s.startDate||!s.endDate){s.step='dates';await persist(c,u,s,instant);return copy.askDates;}
  }else{
    if(!s.start){s.step='start';await persist(c,u,s,instant);return copy.askStart;}
    if(s.kind==='end'&&!s.end){s.step='end';await persist(c,u,s,instant);return copy.askEnd;}
    if(s.kind==='end'&&minute(s.end)<=minute(s.start)+s.breakMinutes){
      s.end=null;s.step='end';await persist(c,u,s,instant);return copy.invalid+'\n'+copy.askEnd;
    }
    if(s.intake){
      if(!place(s.city,100)){s.step='city';await persist(c,u,s,instant);return copy.askCity;}
      if(!place(s.company,200)){s.step='company';await persist(c,u,s,instant);return copy.askCompany;}
    }else{
      p=await project(c,s.projectId);
      if(!p){s.projectId=null;s.step='project';await persist(c,u,s,instant);return askProject(c,copy,config);}
    }
  }
  s.step='confirm';s.nonce=token();delete s.code;
  await persist(c,u,s,instant);
  return display(s,copy,p);
}
function conflict(){return Object.assign(new Error('Conflict'),{status:409});}
async function submit(c,db,config,u,s,key,saveEntry,instant){
  const today=todayAmsterdam(instant);
  if(s.kind==='leave'){
    normalLeave(s.startDate,s.endDate,'leave');
    if(s.startDate<today)throw conflict();
    if(await c.one("SELECT id FROM leave_requests WHERE user_id=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1",[u.id,s.endDate,s.startDate]))throw conflict();
    if(await c.one("SELECT id FROM entries WHERE user_id=? AND work_date BETWEEN ? AND ? AND status<>'cancelled' LIMIT 1",[u.id,s.startDate,s.endDate]))throw conflict();
    if(await activeRequest(c,u.id,s.startDate,s.endDate)||await c.one('SELECT source_id FROM apk_work WHERE user_id=? AND work_date BETWEEN ? AND ? LIMIT 1',[u.id,s.startDate,s.endDate]))throw conflict();
    const id=newId(),stamp=instant.toISOString();
    await c.execute('INSERT INTO leave_requests(id,client_id,user_id,start_date,end_date,kind,note,status,source,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)',
      [id,'wa:'+key,u.id,s.startDate,s.endDate,'leave','','submitted','whatsapp',stamp,stamp]);
    await db.audit(c,u.id,'leave_requested',id,{source:'whatsapp'});
    await enqueueLeaveRequest(c,config,{id,user_id:u.id,status:'submitted',revision:1},stamp);
    return;
  }
  if(s.day>today||s.day<plusDays(today,-1))throw conflict();
  if(s.day===today&&(minute(s.start)>clock(instant.getTime())||(s.end&&minute(s.end)>clock(instant.getTime()))))throw conflict();
  if(await c.one("SELECT 1 FROM leave_requests WHERE user_id=? AND status IN ('submitted','approved') AND start_date<=? AND end_date>=? LIMIT 1",[u.id,s.day,s.day]))throw conflict();
  if(s.intake){await storeWorkRequest(c,db,u,s,instant);return;}
  const local=await c.query('SELECT \`start\`,\`end\` FROM apk_work WHERE user_id=? AND work_date=?',[u.id,s.day]);
  for(const r of local)if(minute(s.start)<minute(r.end)&&minute(r.start)<(s.end?minute(s.end):1440))throw conflict();
  let old=null,receiptIds=[];
  if(s.existingId){
    old=await c.one('SELECT * FROM entries WHERE id=? AND user_id=?',[s.existingId,u.id]);
    if(!old||old.status!=='draft'||old.end||Number(old.revision)!==s.revision||old.project_id!==s.projectId||old.work_date!==s.day)throw conflict();
    receiptIds=(await c.query('SELECT receipt_id FROM entry_receipts WHERE entry_id=?',[old.id])).map(r=>r.receipt_id);
  }
  if(typeof saveEntry!=='function')throw new Error('Missing shared entry writer');
  const payload=body({clientId:old?.client_id||'wa:'+key,workDate:s.day,projectId:s.projectId,start:s.start,end:s.end||null,
    breakMinutes:s.breakMinutes,note:old?.note||'',receiptIds,status:s.kind==='end'?'submitted':'draft',revision:old?.revision??null},schemas.entry);
  await saveEntry({params:old?{id:old.id}:{}},payload,c,u);
}
async function converse(c,db,config,u,event,saveEntry,instant){
  const copy=copyFor(u.preferred_language),text=event.text,n=normalize(text),today=todayAmsterdam(new Date(event.time));
  const pending=await c.one('SELECT * FROM whatsapp_sessions WHERE user_id=?',[u.id]);
  let s=null;
  if(pending&&pending.expires_at>instant.toISOString()){
    try{s=JSON.parse(pending.pending_json);}catch{}
    if(s?.phone!==u.phone||s?.language!==u.preferred_language)s=null;
  }
  // Old unconfirmed project proposals cannot bypass the new mapping workflow.
  if(s&&s.kind!=='leave'&&!s.existingId&&!s.intake){await clear(c,u);s=null;}
  if(s&&Number(s.lastEvent)>event.time)return null;
  if(event.buttonId){
    const matched=BUTTON_ID.exec(event.buttonId);
    if(!s||s.step!=='confirm'||!matched||event.buttonId!==buttonId(s.nonce,matched[1]))return copy.expired;
    if(matched[1]==='cancel'){await clear(c,u);return copy.cancelled;}
    if(matched[1]==='edit'){s.lastEvent=event.time;return beginEdit(c,u,s,copy,instant);}
  }else if([normalize(copy.cancel),'cancel','iptal'].includes(n)){await clear(c,u);return copy.cancelled;}
  if(s){
    s.lastEvent=event.time;
    if(s.step==='confirm'){
      if(event.buttonId===buttonId(s.nonce,'confirm')&&/^[a-f0-9]{32}$/.test(s.nonce||'')){
        await c.execute('SAVEPOINT assistant_write');
        try{await submit(c,db,config,u,s,event.key,saveEntry,instant);}
        catch(error){
          await c.execute('ROLLBACK TO SAVEPOINT assistant_write');
          if(![400,403,404,409,422].includes(error.status))throw error;
          await clear(c,u);return copy.conflict+'\n'+config.publicUrl;
        }
        await c.execute('RELEASE SAVEPOINT assistant_write');
        await clear(c,u);
        return copy[s.kind==='leave'?'savedLeave':s.intake?(s.kind==='start'?'savedOpen':'savedUnmapped'):(s.kind==='start'?'savedStart':'savedEnd')];
      }
      const change=text.trim().match(/^(?:proje|project|proiect|projet|projekt|проект)\s+(.+)$/iu);
      if(change&&s.kind!=='leave'&&!s.intake&&!s.existingId){
        const p=await findProject(c,change[1]);if(!p)return copy.noProject;
        s.projectId=p.id;return advance(c,u,s,copy,config,instant);
      }
      const pause=breakFrom(text);
      if(pause!==null&&s.kind==='end'&&!isAmbiguous(text)){s.breakMinutes=pause;return advance(c,u,s,copy,config,instant);}
      // Text such as "yes", the button title, or an old six-digit code is never consent.
      return currentPreview(c,u,s,copy,config,instant);
    }
    if(s.step==='edit_select'){
      const fields=editableFields(s,copy);
      const field=/^[1-5]$/.test(n)?fields[Number(n)-1]?.[0]:null;
      if(!field)return editMenu(s,copy);
      s.step='edit_'+field;await persist(c,u,s,instant);
      if(field==='project')return askProject(c,copy,config);
      if(field==='city'||field==='company')return copy[field==='city'?'askCity':'askCompany'];
      return copy[field==='start'?'askStart':field==='end'?'askEnd':'askPause'];
    }
    if(s.intake&&['city','company','edit_city','edit_company'].includes(s.step)){
      const field=s.step.replace('edit_',''),values=workLocation(text);
      if(values.invalid)return copy.invalid+'\n'+copy[field==='city'?'askCity':'askCompany'];
      const value=place(values[field]??(values.city||values.company?null:values.statement),field==='city'?100:200);
      if(!value)return copy.invalid+'\n'+copy[field==='city'?'askCity':'askCompany'];
      s[field]=value;
      if(values.city&&values.company){s.city=values.city;s.company=values.company;}
    }else if(s.step==='edit_pause'){
      const pause=/^\d{1,3}$/.test(n)?Number(n):breakFrom(text);
      if(pause===null||pause>720||isAmbiguous(text)||!s.end||minute(s.end)<=minute(s.start)+pause)return copy.invalid+'\n'+copy.askPause;
      s.breakMinutes=pause;
    }else if(s.step==='edit_start'||s.step==='edit_end'){
      const field=s.step.slice(5);
      const time=/^\d{1,2}(?::\d{2})?$/.test(n)?parseTime(text,true):null;
      const start=field==='start'?time:s.start,end=field==='end'?time:s.end;
      if(!time||(s.day===today&&minute(time)>clock(event.time))||(end&&minute(end)<=minute(start)+s.breakMinutes))
        return copy.invalid+'\n'+copy[field==='start'?'askStart':'askEnd'];
      s[field]=time;
    }else if(s.step==='edit_project'){
      const p=await findProject(c,text.replace(/^(?:proje|project|proiect|projet|projekt|проект)\s+/iu,''));
      if(!p)return copy.noProject+'\n'+await askProject(c,copy,config);
      s.projectId=p.id;
    }else if(s.step==='dates'){
      const dates=leaveDates(text,today);
      if(!dates||dates.startDate<today)return copy.invalid+'\n'+copy.askDates;
      Object.assign(s,dates);
    }else if(s.step==='project'){
      const p=await findProject(c,text.replace(/^(?:proje|project|proiect|projet|projekt|проект)\s+/iu,''));
      if(!p)return copy.noProject+'\n'+await askProject(c,copy,config);
      s.projectId=p.id;
    }else if(s.step==='start'||s.step==='end'){
      const time=/^\d{1,2}(?::\d{2})?$/.test(n)?parseTime(text,true):null;
      if(!time||(s.day===today&&minute(time)>clock(event.time)))return copy.invalid+'\n'+copy[s.step==='start'?'askStart':'askEnd'];
      s[s.step]=time;
      const pause=breakFrom(text);if(pause!==null)s.breakMinutes=pause;
    }else{await clear(c,u);return copy.help;}
    return advance(c,u,s,copy,config,instant);
  }
  const location=workLocation(text);
  if(location.invalid)return copy.invalid;
  const named=explicitProject(location.statement);
  // A new work request stores a reference hint, never a project assignment.
  const statement=named?location.statement.replace(/(?:^|\s)(?:proje|project|proiect|projet|projekt|проект)\s*[:=]?\s+([^;\n]{1,200})$/iu,'').trim():location.statement;
  const shift=fullShift(statement);
  let kind=shift?'end':intentOf(statement);
  const only=/^\d{1,2}(?::\d{2})?$/.test(normalize(statement))?parseTime(statement,true):null;
  if(!kind&&!only)return copy.help+'\n'+config.publicUrl;
  if(kind==='leave'){
    const dates=leaveDates(text,today);
    s={kind,lastEvent:event.time};
    if(dates&&dates.startDate>=today)Object.assign(s,dates);
    return advance(c,u,s,copy,config,instant);
  }
  const day=workDay(statement,today);
  if(!day)return copy.invalid+'\n'+config.publicUrl;
  const legacy=await c.query("SELECT * FROM entries WHERE user_id=? AND work_date=? AND status='draft' AND \`end\` IS NULL ORDER BY \`start\` LIMIT 2",[u.id,day]);
  const requests=await c.query("SELECT * FROM whatsapp_work_requests WHERE user_id=? AND work_date=? AND status='open' ORDER BY \`start\` LIMIT 2",[u.id,day]);
  const openCount=legacy.length+requests.length;
  if(!kind)kind=openCount?'end':'start';
  if(openCount>1||(kind==='start'&&openCount))return copy.conflict+'\n'+config.publicUrl;
  const old=kind==='end'?legacy[0]:null,intake=kind==='end'?requests[0]:null;
  const previous=old||intake,time=shift?shift.end:(only||parseTime(statement));
  if(shift&&previous&&previous.start!==shift.start)return copy.conflict+'\n'+config.publicUrl;
  if(time&&day===today&&minute(time)>clock(event.time))return copy.invalid+'\n'+copy[kind==='start'?'askStart':'askEnd'];
  // Finish already-confirmed legacy drafts without altering their project identity.
  const p=old?await project(c,old.project_id):null;
  if(old&&(!p||location.city||location.company||(named&&(await findProject(c,named))?.id!==old.project_id)))return copy.conflict+'\n'+config.publicUrl;
  s={kind,day,lastEvent:event.time,start:kind==='start'?time:shift?.start??previous?.start??null,end:kind==='end'?time:null,
    breakMinutes:breakFrom(statement)??(previous?Number(previous.break_minutes):45),projectId:p?.id??null,
    existingId:old?.id??null,revision:previous?Number(previous.revision):null,
    intake:!old,intakeId:intake?.id??null,city:location.city??intake?.city??null,company:location.company??intake?.company??null,
    projectHint:named??intake?.project_hint??''};
  return advance(c,u,s,copy,config,instant);
}
// All writes, including the dedupe key and pending response, commit together.
export async function processIncoming(db,config,events,saveEntry,instant=new Date(),diagnostics){
  if(!enabled(config))return [];
  const keys=[];
  for(const event of events){
    const key=await db.transaction(async c=>{
      await lock(c);
      if((await activeCompanyWhatsApp(c,db.config??config)).whatsappPhoneId!==config.whatsappPhoneId)return null;
      if(await c.one('SELECT message_id FROM whatsapp_incoming WHERE message_id=?',[event.key])){countDiagnostic(diagnostics,'duplicate');return null;}
      const u=await employee(c,config,event.phone);if(!u){countDiagnostic(diagnostics,!pilotPhoneAllowed(config,event.phone)?'pilot_mismatch':'employee_not_eligible');return null;}
      await recordCompanyContact(c,db,config.whatsappPhoneId,u,event.time);
      const reply=await converse(c,db,config,u,event,saveEntry,instant);
      const message=reply?encodeReply(event.phone,u.preferred_language,reply):'';
      await c.execute('INSERT INTO whatsapp_incoming(message_id,user_id,state,reply_text,created_at) VALUES(?,?,?,?,?)',
        [event.key,u.id,reply?'pending':'ignored',message,instant.toISOString()]);
      countDiagnostic(diagnostics,reply?'reply_queued':'processed_without_reply');
      return reply?event.key:null;
    });
    if(key)keys.push(key);
  }
  return keys;
}
function validButtons(buttons){
  return Array.isArray(buttons)&&buttons.length===3&&
    buttons.every(b=>typeof b?.id==='string'&&BUTTON_ID.test(b.id)&&typeof b.title==='string'&&b.title.trim()===b.title&&b.title.length>0&&[...b.title].length<=20)&&
    new Set(buttons.map(b=>b.id)).size===3&&
    new Set(buttons.map(b=>b.id.split(':')[1])).size===1&&
    ['confirm','edit','cancel'].every(action=>buttons.some(b=>b.id.endsWith(':'+action)));
}
function encodeReply(phone,language,reply){
  const text=typeof reply==='string'?reply:reply?.text;
  const buttons=typeof reply==='string'?undefined:reply?.buttons;
  if(typeof text!=='string'||!text.trim()||(buttons!==undefined&&(!validButtons(buttons)||text.length>1024)))throw new Error('Invalid assistant reply');
  const payload={phone,language,text:buttons===undefined?text.slice(0,1300):text,...(buttons?{buttons}:{})};
  // Keep the existing 2000-character encrypted backup/DB field. Never truncate a confirmation.
  let serialized=JSON.stringify(payload);
  if(serialized.length>2000&&buttons===undefined){
    payload.text=payload.text.slice(0,850);serialized=JSON.stringify(payload);
  }
  if(serialized.length>2000)throw new Error('Assistant reply exceeds queue limit');
  return serialized;
}
export function buildAssistantMessage(phone,text,buttons){
  if(!PHONE.test(phone)||typeof text!=='string'||!text.trim())throw new Error('Invalid assistant message');
  const base={messaging_product:'whatsapp',to:phone.slice(1)};
  if(buttons===undefined)return {...base,type:'text',text:{preview_url:false,body:text}};
  if(!validButtons(buttons)||text.length>1024)throw new Error('Invalid interactive message');
  return {...base,type:'interactive',interactive:{type:'button',body:{text},
    action:{buttons:buttons.map(b=>({type:'reply',reply:{id:b.id,title:b.title}}))}}};
}
export async function sendAssistantReply(config,phone,text,{fetchImpl=globalThis.fetch,buttons}={}){
  if(!enabled(config)||!pilotPhoneAllowed(config,phone)||!/^v\d+\.\d+$/.test(config.whatsappGraphVersion)||!/^\d{1,40}$/.test(config.whatsappPhoneId))throw new Error('Assistant not ready');
  const response=await fetchImpl('https://graph.facebook.com/'+config.whatsappGraphVersion+'/'+config.whatsappPhoneId+'/messages',{
    method:'POST',headers:{authorization:'Bearer '+config.whatsappToken,'content-type':'application/json'},
    body:JSON.stringify(buildAssistantMessage(phone,text,buttons)),
    signal:AbortSignal.timeout(8000),redirect:'error'});
  if(!response.ok){
    let body;try{body=await response.json();}catch{}
    const error=new Error('Reply delivery uncertain');
    // Numeric provider codes only. Do not retain response messages or personal identifiers.
    if(Number.isInteger(response.status)&&response.status>=400&&response.status<=599)error.httpStatus=response.status;
    for(const [key,value] of [['metaCode',body?.error?.code],['metaSubcode',body?.error?.error_subcode]]){
      if(Number.isSafeInteger(value)&&value>=0&&value<=999999999)error[key]=value;
    }
    throw error;
  }
  const result=await response.json();
  if(typeof result?.messages?.[0]?.id!=='string'||!result.messages[0].id)throw new Error('Reply delivery uncertain');
}
export async function deliverAssistantReplies(db,config,{keys,sender,instant=new Date(),limit=10,diagnostics}={}){
  if(!enabled(config))return;
  const cutoff=new Date(instant.getTime()-replyMs).toISOString();
  const candidates=keys?keys.slice(0,limit):(await db.query("SELECT message_id FROM whatsapp_incoming WHERE state='pending' AND created_at>=? ORDER BY created_at,message_id LIMIT ?",[cutoff,limit])).map(r=>r.message_id);
  for(const key of candidates){
    const job=await db.transaction(async c=>{
      await lock(c);
      if((await activeCompanyWhatsApp(c,db.config??config)).whatsappPhoneId!==config.whatsappPhoneId)return null;
      const row=await c.one("SELECT * FROM whatsapp_incoming WHERE message_id=? AND state='pending'",[key]);if(!row)return null;
      let p=null;try{p=JSON.parse(row.reply_text);}catch{}
      const u=p?await employee(c,config,p.phone):null;
      let current=true;
      if(p?.buttons!==undefined){
        const session=u?await c.one('SELECT pending_json,expires_at FROM whatsapp_sessions WHERE user_id=?',[u.id]):null;
        let s=null;try{s=JSON.parse(session?.pending_json||'null');}catch{}
        current=validButtons(p.buttons)&&session?.expires_at>instant.toISOString()&&s?.step==='confirm'&&
          p.buttons.every(b=>b.id.startsWith('adm:'+s.nonce+':'));
      }
      // Discard older queued code-based replies and language/phone changes; do not resend a stale summary.
      if(!u||u.id!==row.user_id||row.created_at<cutoff||p.language!==u.preferred_language||!current){
        await c.execute("UPDATE whatsapp_incoming SET state='expired',reply_text='' WHERE message_id=?",[key]);return null;
      }
      await c.execute("UPDATE whatsapp_incoming SET state='sending' WHERE message_id=?",[key]);return p;
    });
    if(!job)continue;
    let state='sent';
    try{await (sender??((phone,text,buttons)=>sendAssistantReply(config,phone,text,{buttons})))(job.phone,job.text,job.buttons);}
    catch(error){
      state='uncertain'; // never automatically repeat an ambiguous provider send
      const safe={};
      for(const [source,target] of [['httpStatus','reply_http_status'],['metaCode','reply_meta_code'],['metaSubcode','reply_meta_subcode']]){
        const value=error?.[source];if(Number.isSafeInteger(value)&&value>=0&&value<=999999999)safe[target]=value;
      }
      if(error?.name==='TimeoutError'||error?.name==='AbortError')safe.reply_timeout=1;
      if(diagnostics)Object.assign(diagnostics,safe);
      else if(config.whatsappDiagnostics)console.info('[ADM WA] '+JSON.stringify({stage:'reply_uncertain',...safe}));
    }
    countDiagnostic(diagnostics,state==='sent'?'reply_sent':'reply_uncertain');
    await db.execute("UPDATE whatsapp_incoming SET state=?,reply_text='' WHERE message_id=? AND state='sending'",[state,key]);
  }
}
export async function cleanupAssistant(db,instant=new Date()){
  const cutoff=new Date(instant.getTime()-replyMs).toISOString(),retention=new Date(instant.getTime()-30*86400000).toISOString();
  await db.transaction(async c=>{
    await lock(c);
    await c.execute('DELETE FROM whatsapp_sessions WHERE expires_at<=?',[instant.toISOString()]);
    await c.execute("UPDATE whatsapp_incoming SET state='expired',reply_text='' WHERE state='pending' AND created_at<?",[cutoff]);
    await c.execute("UPDATE whatsapp_incoming SET state='uncertain',reply_text='' WHERE state='sending' AND created_at<?",[cutoff]);
    await c.execute('DELETE FROM whatsapp_incoming WHERE created_at<?',[retention]);
  });
}
