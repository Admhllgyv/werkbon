import {fail} from './api-support.mjs';

// Defaults fill new work forms and supply the planned shift for reminders. They are never attendance evidence.
export function parseWorkerDefaults(value){
  if(value===undefined)return undefined;
  if(!value||typeof value!=='object'||Array.isArray(value)||Object.keys(value).length!==3||
    !['start','pause','end'].every(k=>Object.hasOwn(value,k)&&Number.isSafeInteger(value[k]))||
    value.start<0||value.start>1439||value.end<0||value.end>1439||value.pause<0||value.pause>720||
    value.end<=value.start+value.pause)fail(422,'Çalışma varsayılan saatleri geçersiz.');
  return {start:value.start,pause:value.pause,end:value.end};
}
export function defaultsFromRow(row){
  return parseWorkerDefaults({start:row.start_min,pause:row.pause_min,end:row.end_min});
}
export async function publishWorkerDefaults(c,userId,value,stamp){
  const v=parseWorkerDefaults(value);
  // A legacy APK omitting the field must never clear a newer preference.
  if(!v)return;
  await c.execute('INSERT INTO apk_worker_defaults(user_id,start_min,pause_min,end_min,updated_at) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE start_min=VALUES(start_min),pause_min=VALUES(pause_min),end_min=VALUES(end_min),updated_at=VALUES(updated_at)',
    [userId,v.start,v.pause,v.end,stamp]);
}
export async function readWorkerDefaults(c,userId){
  const row=await c.one('SELECT start_min,pause_min,end_min FROM apk_worker_defaults WHERE user_id=?',[userId]);
  if(!row)return null;
  const v=defaultsFromRow(row),clock=n=>String(Math.floor(n/60)).padStart(2,'0')+':'+String(n%60).padStart(2,'0');
  return {start:clock(v.start),end:clock(v.end),breakMinutes:v.pause};
}
