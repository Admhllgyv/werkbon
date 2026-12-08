import {tokenHash} from './auth.mjs';
import {fail} from './api-support.mjs';
import {clockMinutes,inSendingWindow,nextDay} from './reminder-schedule.mjs';
import {localParts} from './reminders.mjs';
import {windowForPreviews} from './whatsapp-window.mjs';
import {MANAGER_SUMMARY_EVENTS} from './schema.mjs';

const modes=['daily','weekly'];
const defaults=mode=>({enabled:false,weekday:mode==='daily'?0:5,clock:'19:00'});
const planned=(row,mode)=>row?{enabled:Boolean(row.enabled),weekday:row.weekday,clock:row.clock}:defaults(mode);
const effective=(row,mode,day)=>row&&day<row.effective_from
  ?{enabled:Boolean(row.previous_enabled),weekday:row.previous_weekday,clock:row.previous_clock}:planned(row,mode);
const stored=(c,mode)=>c.one('SELECT * FROM whatsapp_manager_summaries WHERE id=?',[mode]);
const requireMode=mode=>{if(!modes.includes(mode))fail(404,'Firma özeti bulunamadı.');};
const validWeekday=(mode,value)=>Number.isInteger(value)&&(mode==='daily'?value===0:value>=1&&value<=7);

export const managerSummarySchema={
  revision:{type:'integer',min:0,max:2147483646},enabled:{type:'boolean'},weekday:{type:'integer',min:0,max:7},
  clock:{type:'string',min:5,max:5},
};

export function validateManagerSummary(row){
  nextDay(row.effective_from);
  clockMinutes(row.clock);
  clockMinutes(row.previous_clock);
  if(!modes.includes(row.id)||![row.weekday,row.previous_weekday].every(day=>validWeekday(row.id,day))||
    ![row.enabled,row.previous_enabled].every(value=>[0,1].includes(value))||!Number.isInteger(row.revision)||
    row.revision<1||row.revision>2147483647||typeof row.updated_at!=='string'||!Number.isFinite(Date.parse(row.updated_at)))
    throw new TypeError('Firma özeti ayarı geçersiz.');
}

function summaryView(row,mode,day){
  return {mode,today:day,revision:row?.revision??0,effectiveFrom:row?.effective_from??null,
    current:effective(row,mode,day),planned:planned(row,mode)};
}

export async function readManagerSummaries(c,day){
  const rows=await c.query('SELECT * FROM whatsapp_manager_summaries');
  return {schedules:modes.map(mode=>summaryView(rows.find(row=>row.id===mode),mode,day))};
}

export async function saveManagerSummary(c,db,admin,mode,payload,day,stamp){
  requireMode(mode);
  if(!validWeekday(mode,payload.weekday))fail(422,'Özet günü geçersiz.');
  let minute;
  try{minute=clockMinutes(payload.clock);}catch(error){fail(422,error.message);}
  const {planned:window}=await windowForPreviews(c,day);
  if(payload.enabled&&(minute<window.start||minute>=window.end))fail(422,'Özet saati şirketin gönderim aralığında olmalı.');
  const row=await stored(c,mode),revision=row?.revision??0;
  if(revision!==payload.revision)fail(409,'Özet ayarı değişti. Listeyi yenileyin.');
  const previous=effective(row,mode,day),effectiveFrom=nextDay(day);
  await c.execute(`INSERT INTO whatsapp_manager_summaries(id,previous_enabled,previous_weekday,previous_clock,enabled,weekday,clock,effective_from,revision,updated_at)
    VALUES(?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE previous_enabled=VALUES(previous_enabled),previous_weekday=VALUES(previous_weekday),
    previous_clock=VALUES(previous_clock),enabled=VALUES(enabled),weekday=VALUES(weekday),clock=VALUES(clock),
    effective_from=VALUES(effective_from),revision=VALUES(revision),updated_at=VALUES(updated_at)`,
    [mode,Number(previous.enabled&&payload.enabled),previous.weekday,previous.clock,Number(payload.enabled),payload.weekday,payload.clock,effectiveFrom,revision+1,stamp]);
  if(!payload.enabled)await c.execute("UPDATE workflow_notifications SET status='cancelled',updated_at=? WHERE event=? AND status IN ('pending','waiting_setup')",
    [stamp,MANAGER_SUMMARY_EVENTS[mode]]);
  await db.audit(c,admin.id,'whatsapp_manager_summary_saved',mode,{enabled:payload.enabled,revision:revision+1,effectiveFrom});
  return readManagerSummaries(c,day);
}

export function summaryRange(mode,day){
  if(mode==='daily')return {start:day,end:day};
  const monday=new Date(day+'T00:00:00Z');
  monday.setUTCDate(monday.getUTCDate()-(monday.getUTCDay()+6)%7);
  return {start:monday.toISOString().slice(0,10),end:day};
}

export function managerSummaryId(mode,range){
  return tokenHash(JSON.stringify(['manager-summary-v1',mode,range.start])).slice(0,32);
}

export function managerSummaryDue(schedule,parts,window){
  const rule=schedule.current,minute=clockMinutes(rule.clock);
  const weekday=(new Date(parts.day+'T00:00:00Z').getUTCDay()+6)%7+1;
  if(!rule.enabled||(schedule.mode==='weekly'&&weekday!==rule.weekday)||minute<window.start||minute>=window.end||
    parts.hour*60+parts.minute<minute||!inSendingWindow(parts,window))return null;
  return summaryRange(schedule.mode,parts.day);
}

export async function readLinkedManagerSummary(db,admin,id){
  const markers=Object.values(MANAGER_SUMMARY_EVENTS);
  return db.transaction(async c=>{
    const notice=await c.one(`SELECT event,created_at,status FROM workflow_notifications
      WHERE entry_id=? AND user_id=? AND event IN (?,?)`,[id,admin.id,...markers]);
    if(!notice||!['dispatching','accepted','sent','delivered','read','failed','uncertain'].includes(notice.status))fail(404,'Firma özeti bulunamadı.');
    const mode=modes[markers.indexOf(notice.event)],range=summaryRange(mode,localParts(notice.created_at).day);
    if(id!==managerSummaryId(mode,range))fail(404,'Firma özeti bulunamadı.');
    const values=[range.start,range.end];
    // The APK can publish the same completed work under its linked portal ID, or under a legacy work key.
    const confirmed=await c.one(`SELECT COUNT(*) AS count,COALESCE(SUM(
      TIME_TO_SEC(TIMEDIFF(confirmed.\`end\`,confirmed.\`start\`))/60-confirmed.break_minutes),0) AS minutes FROM (
        SELECT a.\`start\`,a.\`end\`,a.break_minutes FROM apk_work a WHERE a.work_date BETWEEN ? AND ?
        UNION ALL
        SELECT e.\`start\`,e.\`end\`,e.break_minutes FROM entries e WHERE e.work_date BETWEEN ? AND ?
          AND e.status IN ('approved','imported') AND NOT EXISTS (
            SELECT 1 FROM apk_work a WHERE a.user_id=e.user_id AND a.work_date=e.work_date AND
              (a.source_id=CONCAT('team:',e.id) OR (a.project_id=e.project_id AND a.\`start\`=e.\`start\`
                AND a.\`end\`=e.\`end\` AND a.break_minutes=e.break_minutes)))
      ) confirmed`,[...values,...values]);
    const pending=await c.one("SELECT COUNT(*) AS count FROM entries WHERE work_date BETWEEN ? AND ? AND status='submitted'",values);
    return {summary:{id,mode,...range,confirmedWork:Number(confirmed.count),minutes:Number(confirmed.minutes),pendingWork:Number(pending.count)}};
  });
}
