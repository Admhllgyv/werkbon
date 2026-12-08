import {tokenHash} from './auth.mjs';
import {fail} from './api-support.mjs';
import {clockMinutes,DEFAULT_SHIFT,inSendingWindow,nextDay} from './reminder-schedule.mjs';
import {phaseMissing} from './reminders.mjs';
import {readWorkerDefaults} from './worker-defaults.mjs';
import {windowForPreviews} from './whatsapp-window.mjs';

const stored=c=>c.one("SELECT * FROM whatsapp_weekly_missing WHERE id='company'");
const defaults=config=>({weekday:config.whatsappWeeklyMissingDay??5,clock:config.whatsappWeeklyMissingClock??'17:45'});
const planned=(row,config)=>row?{weekday:row.weekday,clock:row.clock}:defaults(config);
const effective=(row,config,day)=>row&&day<row.effective_from
  ?{weekday:row.previous_weekday,clock:row.previous_clock}:planned(row,config);

export const weeklyMissingSchema={
  revision:{type:'integer',min:0,max:2147483646},
  weekday:{type:'integer',min:1,max:7},
  clock:{type:'string',min:5,max:5},
};

export function validateWeeklyMissing(row){
  nextDay(row.effective_from);
  clockMinutes(row.clock);
  clockMinutes(row.previous_clock);
  if(row.id!=='company'||![row.previous_weekday,row.weekday].every(day=>Number.isInteger(day)&&day>=1&&day<=7)||
    !Number.isInteger(row.revision)||row.revision<1||row.revision>2147483647||
    typeof row.updated_at!=='string'||!Number.isFinite(Date.parse(row.updated_at)))throw new TypeError('Haftalık hatırlatma ayarı geçersiz.');
}

export async function readWeeklyMissing(c,config,day){
  const row=await stored(c);
  return {today:day,revision:row?.revision??0,effectiveFrom:row?.effective_from??null,
    current:effective(row,config,day),planned:planned(row,config)};
}

export async function saveWeeklyMissing(c,db,admin,payload,day,stamp){
  let minute;
  try{minute=clockMinutes(payload.clock);}catch(error){fail(422,error.message);}
  const {planned:window}=await windowForPreviews(c,day);
  if(minute<window.start||minute>=window.end)fail(422,'Hatırlatma saati şirketin gönderim aralığında olmalı.');
  const row=await stored(c),revision=row?.revision??0;
  if(revision!==payload.revision)fail(409,'Haftalık hatırlatma ayarı değişti. Listeyi yenileyin.');
  const previous=effective(row,db.config,day),effectiveFrom=nextDay(day);
  await c.execute(`INSERT INTO whatsapp_weekly_missing(id,previous_weekday,previous_clock,weekday,clock,effective_from,revision,updated_at)
    VALUES('company',?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE previous_weekday=VALUES(previous_weekday),previous_clock=VALUES(previous_clock),
    weekday=VALUES(weekday),clock=VALUES(clock),effective_from=VALUES(effective_from),revision=VALUES(revision),updated_at=VALUES(updated_at)`,
    [previous.weekday,previous.clock,payload.weekday,payload.clock,effectiveFrom,revision+1,stamp]);
  await db.audit(c,admin.id,'whatsapp_weekly_missing_saved','company',{revision:revision+1,effectiveFrom});
  return readWeeklyMissing(c,db.config,day);
}

export function weeklyMissingSlot(schedule,parts,window){
  const date=new Date(parts.day+'T00:00:00Z');
  const weekday=(date.getUTCDay()+6)%7+1;
  const start=clockMinutes(schedule.clock);
  if(weekday!==schedule.weekday||start<window.start||start>=window.end||
    parts.hour*60+parts.minute<start||!inSendingWindow(parts,window))return null;
  date.setUTCDate(date.getUTCDate()-weekday+1);
  return date.toISOString().slice(0,10);
}

export function weeklyMissingId(userId,weekStart){
  return tokenHash(JSON.stringify(['weekly-missing-v1',userId,weekStart])).slice(0,32);
}

export async function weeklyMissingDates(c,user,weekStart,parts,instant){
  const shift=await readWorkerDefaults(c,user.id)??DEFAULT_SHIFT;
  const todayHasEnded=parts.hour*60+parts.minute>=clockMinutes(shift.end);
  const missing=[];
  for(let day=weekStart;day<parts.day||(day===parts.day&&todayHasEnded);day=nextDay(day)){
    if(await phaseMissing(c,user,day,'end',instant))missing.push(day);
  }
  return missing;
}
