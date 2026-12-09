// Explicitly reviewed, date-only browser pilot. No browser credentials, external
// requests, hours, project creation, payroll or invoice writes. All data is
// scoped to a permitted ADM account and one reviewed week; prior revisions remain.
import {createHash} from 'node:crypto';
import {fail} from './api-support.mjs';
import {nowIso} from './auth.mjs';
const ID=/^[a-f0-9]{32}$/;
const DAY=86400000;
export function parseTimewaxPilotWorkers(raw){
  if(!raw)return [];
  let rows;
  try{rows=JSON.parse(raw);}catch{throw new Error('Timewax pilot hesap listesi geçersiz.');}
  if(!Array.isArray(rows)||rows.length>100||rows.some(id=>typeof id!=='string'||!ID.test(id))||new Set(rows).size!==rows.length)
    throw new Error('Timewax pilot hesap listesi geçersiz.');
  return rows;
}
export function timewaxPilotActive(c){
  return c.timewaxEnabled===true&&c.timewaxPilotEnabled===true&&Array.isArray(c.timewaxPilotWorkers)&&c.timewaxPilotWorkers.length>0;
}
export function pilotSourceHash(id){
  return createHash('sha256').update(JSON.stringify(['timewax-reviewed-browser-pilot-v1',id])).digest('hex');
}
function day(value){
  if(typeof value!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(value)||value<'2000-01-01'||value>'2100-12-31')fail(422,'Timewax tarihi geçersiz.');
  const n=Date.parse(value+'T00:00:00Z');
  if(!Number.isFinite(n)||new Date(n).toISOString().slice(0,10)!==value)fail(422,'Timewax tarihi geçersiz.');
  return n;
}
const iso=n=>new Date(n).toISOString().slice(0,10);
function monday(value){
  const n=day(value);return iso(n-((new Date(n).getUTCDay()+6)%7)*DAY);
}
function week(value){
  if(monday(value)!==value)fail(422,'Timewax pilot dönemi pazartesi başlamalı.');
  const first=day(value),last=iso(first+6*DAY);day(last);return {first,last};
}
const key=r=>r.date+'|'+r.code;
export function normalizePilotRows(start,rows){
  const {first,last}=week(start);
  if(!Array.isArray(rows)||rows.length<1||rows.length>100)fail(422,'Yalnız doğrulanan, boş olmayan bir haftanın en fazla 100 plan satırı kabul edilir.');
  const seen=new Map();
  for(const row of rows){
    if(!row||typeof row!=='object'||Array.isArray(row)||Object.keys(row).sort().join(',')!=='code,date,title')fail(422,'Pilot satırı yalnız tarih, proje kodu ve adı içermeli.');
    if(day(row.date)<first||row.date>last||typeof row.code!=='string'||!/^[A-Z][0-9]{6}$/.test(row.code)||
      typeof row.title!=='string'||!row.title.trim()||row.title.trim().length>160||/[\x00-\x1f\x7f]/.test(row.title))
      fail(422,'Pilot plan satırı geçersiz veya seçilen hafta dışında.');
    const clean={date:row.date,code:row.code,title:row.title.trim()};
    if(seen.has(key(clean))&&seen.get(key(clean)).title!==clean.title)fail(422,'Aynı tarih/proje için farklı ad var. Kaynağı kontrol edin.');
    seen.set(key(clean),clean);
  }
  return [...seen.values()].sort((a,b)=>a.date.localeCompare(b.date)||a.code.localeCompare(b.code));
}
export function decodePilotSnapshot(row){
  if(!row||!ID.test(row.user_id||'')||!ID.test(row.actor_id||'')||!Number.isInteger(row.revision)||row.revision<1||row.revision>2147483647||
    typeof row.rows_json!=='string'||row.rows_json.length>60000||typeof row.created_at!=='string'||!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/.test(row.created_at)||
    !Number.isFinite(Date.parse(row.created_at)))fail(422,'Timewax pilot geçmişi geçersiz.');
  let records;
  try{records=JSON.parse(row.rows_json);}catch{fail(422,'Timewax pilot geçmişi okunamadı.');}
  const rows=normalizePilotRows(row.week_start,records);
  if(JSON.stringify(rows)!==row.rows_json)fail(422,'Timewax pilot geçmişi sıralaması veya kapsamı geçersiz.');
  return {workerId:row.user_id,weekStart:row.week_start,revision:row.revision,rows,recordedAt:row.created_at};
}
async function target(db,c,admin,id){
  if(!timewaxPilotActive(c)||!c.timewaxPilotWorkers.includes(id)||!ID.test(id))fail(403,'Bu hesap için tarayıcı pilotu yetkisi yok.');
  const user=await db.one('SELECT id,role,active FROM users WHERE id=?',[id]);
  if(!user||Number(user.active)!==1||(user.role!=='employee'&&user.id!==admin.id)||
    !await db.one('SELECT 1 FROM timewax_access WHERE user_id=? AND source_hash=?',[id,pilotSourceHash(id)]))
    fail(403,'Önce bu etkin hesap için Timewax erişimini doğrulayın.');
}
async function latest(db,id,start){
  return db.one('SELECT * FROM timewax_pilot_snapshots WHERE user_id=? AND week_start=? ORDER BY revision DESC LIMIT 1',[id,start]);
}
export async function pilotSnapshot(db,c,admin,id,start){
  await target(db,c,admin,id);week(start);
  const old=await latest(db,id,start);
  return old?decodePilotSnapshot(old):{workerId:id,weekStart:start,revision:0,rows:[],recordedAt:null};
}
export const pilotSaveSchema={
  weekStart:{type:'string',min:10,max:10},expectedRevision:{type:'integer',min:0,max:2147483646},
  expectedRemoved:{type:'integer',min:0,max:100},reviewed:{type:'boolean'},
  rows:{type:'array',max:100,items:{type:'object',schema:{
    date:{type:'string',min:10,max:10},code:{type:'string',min:7,max:7},title:{type:'string',min:1,max:160}
  }}}
};
export async function savePilotSnapshot(db,store,c,admin,id,payload){
  if(payload.reviewed!==true)fail(422,'Yetkili kaynak ve haftanın tamamı yönetici tarafından kontrol edilmeli.');
  const old=await pilotSnapshot(db,c,admin,id,payload.weekStart);
  const rows=normalizePilotRows(payload.weekStart,payload.rows);
  if(payload.expectedRevision!==old.revision)fail(409,'Timewax pilot haftası değişti. Güncel planı yeniden açın.');
  const retained=new Set(rows.map(key));
  const removed=old.rows.filter(r=>!retained.has(key(r))).length;
  if(payload.expectedRemoved!==removed)fail(409,'Kaldırılacak plan sayısı değişti. Önizlemeyi yeniden kontrol edin.');
  if(JSON.stringify(old.rows)===JSON.stringify(rows))return old;
  const stamp=nowIso(),revision=old.revision+1;
  await db.execute('INSERT INTO timewax_pilot_snapshots(user_id,week_start,revision,rows_json,actor_id,created_at) VALUES(?,?,?,?,?,?)',
    [id,payload.weekStart,revision,JSON.stringify(rows),admin.id,stamp]);
  await store.audit(db,admin.id,'timewax_pilot_reviewed',id,{weekStart:payload.weekStart,revision,records:rows.length,removed});
  return {workerId:id,weekStart:payload.weekStart,revision,rows,recordedAt:stamp};
}
export async function readPilotPlanning(db,c,id,start,end){
  if(!timewaxPilotActive(c)||!c.timewaxPilotWorkers.includes(id))fail(403,'Bu hesap için tarayıcı pilotu yetkisi yok.');
  const a=day(start),b=day(end);
  if(b<a||b-a>34*DAY)fail(422,'Timewax için en fazla 35 günlük geçerli dönem seçin.');
  const first=monday(start),last=monday(end);
  const snapshots=await db.query(`SELECT s.* FROM timewax_pilot_snapshots s
    WHERE s.user_id=? AND s.week_start>=? AND s.week_start<=?
      AND NOT EXISTS(SELECT 1 FROM timewax_pilot_snapshots newer WHERE newer.user_id=s.user_id AND newer.week_start=s.week_start AND newer.revision>s.revision)
    ORDER BY s.week_start`,[id,first,last]);
  const decoded=snapshots.map(decodePilotSnapshot);
  const expected=[];
  for(let n=day(first);n<=day(last);n+=7*DAY)expected.push(iso(n));
  if(decoded.length!==expected.length||decoded.some((s,i)=>s.weekStart!==expected[i]))
    fail(503,'Bu dönem için doğrulanmış Timewax pilot haftası eksik. Boş plan olarak gösterilmedi.');
  const events=decoded.flatMap(s=>s.rows.filter(r=>r.date>=start&&r.date<=end).map(r=>({
    title:r.code+' · '+r.title,startDate:r.date,endDate:r.date,endAtDate:r.date,startTime:null,endTime:null,allDay:true,dateOnly:true
  })));
  // Compatibility: allDay is the date-only representation; dateOnly prevents
  // claiming an actual all-day booking. Deploy matched clients for this pilot.
  return {source:'Timewax',mode:'browser-pilot',start,end,events,
    fetchedAt:decoded.map(s=>s.recordedAt).sort()[0]};
}
