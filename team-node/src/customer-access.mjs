import {createHash} from 'node:crypto';
import {fail} from './api-support.mjs';

// A linked project is an anchor for exactly one customer name. Keep the existing
// assignment model, including inactive anchors; never reassign historic work.
function groupKey(row){
  return row.customerName!==''?'customer:'+row.customerName:'project:'+row.id;
}
async function load(c,workerId){
  const worker=await c.one('SELECT id,role FROM users WHERE id=?',[workerId]);
  if(!worker||!['admin','employee'].includes(worker.role))fail(404,'Çalışan hesabı bulunamadı.');
  const raw=await c.query("SELECT p.id,p.code,p.name,p.city,p.active,COALESCE(l.customer_name,'') AS customerName,CASE WHEN a.user_id IS NULL THEN 0 ELSE 1 END AS assigned FROM projects p LEFT JOIN apk_project_links l ON l.project_id=p.id LEFT JOIN assignments a ON a.project_id=p.id AND a.user_id=? WHERE p.active=1 OR a.user_id IS NOT NULL ORDER BY p.id LIMIT 10001",[workerId]);
  if(raw.length>10000)fail(422,'Müşteri erişim listesi çok büyük.');
  const rows=raw.map(r=>({id:r.id,code:r.code,name:r.name,city:r.city,customerName:r.customerName,active:Number(r.active)===1,assigned:Number(r.assigned)===1}));
  // A stale screen must not silently overwrite another administrator's grants or a changed catalog.
  const unrestricted=worker.role==='admin';
  const revision=createHash('sha256').update(JSON.stringify([workerId,worker.role,rows])).digest('hex');
  const map=new Map();
  for(const row of rows){
    const key=groupKey(row);
    if(!map.has(key))map.set(key,{key,kind:row.customerName!==''?'customer':'project',
      label:row.customerName||[row.city,row.name,row.code].filter(Boolean).join(' · '),rows:[]});
    map.get(key).rows.push(row);
  }
  return {revision,map,unrestricted};
}
function response(snapshot){
  const groups=[...snapshot.map.values()].map(g=>({
    key:g.key,kind:g.kind,label:g.label,selected:snapshot.unrestricted||g.rows.some(r=>r.assigned),
    activeCount:g.rows.filter(r=>r.active).length,
    projectLabels:g.rows.filter(r=>r.active).slice(0,3).map(r=>[r.city,r.name,r.code].filter(Boolean).join(' · '))
  }));
  groups.sort((a,b)=>a.kind.localeCompare(b.kind)||a.label.localeCompare(b.label,'tr')||a.key.localeCompare(b.key));
  return {revision:snapshot.revision,groups,unrestricted:snapshot.unrestricted};
}
export async function customerAccess(c,workerId){
  return response(await load(c,workerId));
}
export async function updateCustomerAccess(c,workerId,revision,selectedKeys){
  const snapshot=await load(c,workerId);
  if(snapshot.unrestricted)fail(409,'Yönetici tüm etkin projeleri görür; atamaları değiştirilmedi.');
  if(snapshot.revision!==revision)fail(409,'Müşteri listesi veya atamalar değişmiş. Listeyi yenileyin.');
  if(new Set(selectedKeys).size!==selectedKeys.length)fail(422,'Müşteri seçimi tekrarlı.');
  const desired=new Set();
  for(const key of selectedKeys){
    const group=snapshot.map.get(key);
    if(!group)fail(422,'Müşteri veya proje artık bulunmuyor.');
    const anchors=group.rows.filter(r=>r.assigned);
    if(anchors.length){for(const row of anchors)desired.add(row.id);}
    else {
      const active=group.rows.find(r=>r.active);
      if(!active)fail(422,'Yeni atama için etkin proje gerekli.');
      desired.add(active.id);
    }
  }
  if(desired.size>500)fail(422,'Çalışan atama sınırı aşıldı.');
  const previous=new Set([...snapshot.map.values()].flatMap(g=>g.rows.filter(r=>r.assigned).map(r=>r.id)));
  for(const id of previous)if(!desired.has(id))await c.execute('DELETE FROM assignments WHERE user_id=? AND project_id=?',[workerId,id]);
  for(const id of desired)if(!previous.has(id))await c.execute('INSERT INTO assignments(user_id,project_id) VALUES(?,?)',[workerId,id]);
  return {snapshot:await customerAccess(c,workerId),changed:previous.size!==desired.size||[...previous].some(id=>!desired.has(id))};
}
