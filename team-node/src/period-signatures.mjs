import {createHash} from 'node:crypto';
import {fail,validDate,minute} from './api-support.mjs';

export const MAX_PERIOD_DAYS=31;
export function periodBounds(start,end,today=null){
  validDate(start);validDate(end);
  if(start>end||(Date.parse(end)-Date.parse(start))/86400000>=MAX_PERIOD_DAYS)
    fail(422,'İmza dönemi 1–31 gün olmalı.');
  if(today!==null&&end>today)fail(422,'Gelecekteki günler imzalanamaz.');
  return {startDate:start,endDate:end};
}
function str(value,max,min=1){
  if(typeof value!=='string'||value.length<min||value.length>max)fail(422,'İmza bilgileri geçersiz.');
  return value;
}
function exactKeys(value,keys){
  if(!value||typeof value!=='object'||Array.isArray(value)||Object.keys(value).length!==keys.length||keys.some(k=>!Object.hasOwn(value,k)))
    fail(422,'İmza kaydı geçersiz.');
}
export function signatureHash(value){return createHash('sha256').update(value).digest('hex');}
export function canonicalSnapshot(snapshot){
  exactKeys(snapshot,['workerId','workerName','projectId','projectCode','projectName','projectCity','startDate','endDate','workRows']);
  const {startDate,endDate}=periodBounds(snapshot.startDate,snapshot.endDate);
  if(!Array.isArray(snapshot.workRows)||snapshot.workRows.length<1||snapshot.workRows.length>500)
    fail(422,'İmza için tamamlanmış çalışma kaydı gerekli (en fazla 500).');
  const workRows=snapshot.workRows.map(r=>{
    exactKeys(r,['workDate','start','end','breakMinutes']);
    const workDate=validDate(r.workDate), duration=minute(r.end)-minute(r.start);
    if(workDate<startDate||workDate>endDate||!Number.isInteger(r.breakMinutes)||r.breakMinutes<0||r.breakMinutes>720||duration<=r.breakMinutes)
      fail(422,'İmzalanan saatler dönem dışında veya geçersiz.');
    return {workDate,start:r.start,end:r.end,breakMinutes:r.breakMinutes};
  }).sort((a,b)=>{
    const x=JSON.stringify(a),y=JSON.stringify(b);return x<y?-1:x>y?1:0;
  });
  return {workerId:str(snapshot.workerId,32),workerName:str(snapshot.workerName,100),
    projectId:str(snapshot.projectId,32),projectCode:str(snapshot.projectCode,80),
    projectName:str(snapshot.projectName,200),projectCity:str(snapshot.projectCity,100,0),
    startDate,endDate,workRows};
}
export function encodeSnapshot(snapshot){return JSON.stringify(canonicalSnapshot(snapshot));}
export function readPeriodSnapshot(row){
  if(typeof row.snapshot_json!=='string'||row.snapshot_json.length>100000||
    typeof row.snapshot_sha256!=='string'||! /^[a-f0-9]{64}$/.test(row.snapshot_sha256)||
    signatureHash(row.snapshot_json)!==row.snapshot_sha256)
    fail(422,'İmza belgesinin bütünlüğü doğrulanamadı.');
  let snapshot;
  try{snapshot=canonicalSnapshot(JSON.parse(row.snapshot_json));}
  catch{fail(422,'İmza belgesi geçersiz.');}
  if(JSON.stringify(snapshot)!==row.snapshot_json||snapshot.workerId!==row.user_id||
    snapshot.projectId!==row.project_id||snapshot.startDate!==row.start_date||snapshot.endDate!==row.end_date||
    !Number.isInteger(row.revision)||row.revision<1)
    fail(422,'İmza belgesinin kimliği uyuşmuyor.');
  return snapshot;
}
