/** Read-only Gmail transport. No credentials, full message bodies or mailbox contents are persisted. */
import {fail} from './api-support.mjs';

export const GMAIL_READONLY='https://www.googleapis.com/auth/gmail.readonly';
const API='https://gmail.googleapis.com/gmail/v1/users/me/';
const MAX_PDF=3*1024*1024,MAX_MESSAGES=60,MAX_CANDIDATES=48,MAX_TOTAL_PDF=32*1024*1024,PAGE_SIZE=20;
const EMAIL=/^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?\.[A-Za-z]{2,63}$/;
const MESSAGE_ID=/^[A-Za-z0-9_-]{1,120}$/;
const PART_ID=/^(?:\d{1,4}(?:\.\d{1,4}){0,7})?$/;
const ATTACHMENT_ID=/^[A-Za-z0-9_-]{1,4096}$/;
function exactKeys(v,keys){return !!v&&typeof v==='object'&&!Array.isArray(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.hasOwn(v,k));}

export function parseMailSenders(raw){
  if(!raw)return [];
  let value;
  try {value=JSON.parse(raw);}catch{throw new Error('Bestelling mail gönderici ayarı geçersiz.');}
  if(!Array.isArray(value)||value.length>20)throw new Error('Bestelling mail gönderici ayarı geçersiz.');
  const seen=new Set();
  return value.map(row=>{
    if(!exactKeys(row,['customerName','senders'])||typeof row.customerName!=='string'||row.customerName!==row.customerName.trim()||!row.customerName||row.customerName.length>200||
      !Array.isArray(row.senders)||row.senders.length<1||row.senders.length>10||row.senders.some(v=>typeof v!=='string'||v.length>254||!EMAIL.test(v))||
      seen.has(row.customerName))throw new Error('Bestelling mail gönderici ayarı geçersiz.');
    seen.add(row.customerName);
    return {customerName:row.customerName,senders:[...new Set(row.senders.map(v=>v.toLowerCase()))]};
  });
}
export function mailboxConfigured(config){
  return config.bestellingMailEnabled===true&&!!config.bestellingGmailClientId&&!!config.bestellingGmailClientSecret&&
    !!config.bestellingGmailRefreshToken&&Array.isArray(config.bestellingMailSenders)&&config.bestellingMailSenders.length>0;
}
function requestedNames(value){
  if(!Array.isArray(value)||value.length>100||value.some(n=>typeof n!=='string'||!n||n.length>200||n!==n.trim())||new Set(value).size!==value.length)
    fail(422,'Müşteri takip listesi geçersiz.');
  return new Set(value);
}
function activeRules(config,names){
  const wanted=requestedNames(names);
  return (config.bestellingMailSenders||[]).filter(r=>wanted.has(r.customerName));
}
function mailboxScope(config,names){
  if(!mailboxConfigured(config))return [];
  return activeRules(config,names);
}
function mailboxError(){fail(503,'Bestelling posta bağlantısı tamamlanamadı. Posta yetkisini ve bağlantıyı kontrol edin.');}
async function boundedJson(response,limit){
  if(!response.ok||!response.body)mailboxError();
  const length=Number(response.headers.get('content-length')||0);
  if(length>limit)mailboxError();
  const reader=response.body.getReader(),chunks=[];let total=0;
  try{
    while(true){
      const {done,value}=await reader.read();if(done)break;
      total+=value.byteLength;if(total>limit){await reader.cancel();mailboxError();}
      chunks.push(Buffer.from(value));
    }
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  }catch{mailboxError();}
  finally{reader.releaseLock();}
}
async function providerJson(fetchImpl,url,options,limit=1024*1024){
  try{
    const response=await fetchImpl(url,{...options,signal:AbortSignal.timeout(10000),redirect:'error'});
    return await boundedJson(response,limit);
  }catch{mailboxError();}
}
async function accessToken(config,fetchImpl){
  const result=await providerJson(fetchImpl,'https://oauth2.googleapis.com/token',{
    method:'POST',headers:{'content-type':'application/x-www-form-urlencoded'},
    body:new URLSearchParams({client_id:config.bestellingGmailClientId,client_secret:config.bestellingGmailClientSecret,
      refresh_token:config.bestellingGmailRefreshToken,grant_type:'refresh_token'})},65536);
  // A refresh response need not include scope. If it does, reject broader or unexpected permissions.
  if(result.scope!==undefined&&result.scope!==GMAIL_READONLY)mailboxError();
  if(typeof result.access_token!=='string'||!result.access_token||result.access_token.length>8192||
    String(result.token_type||'').toLowerCase()!=='bearer')mailboxError();
  return result.access_token;
}
function get(fetchImpl,token,path,limit){
  return providerJson(fetchImpl,API+path,{method:'GET',headers:{authorization:'Bearer '+token,accept:'application/json'}},limit);
}
function safeHeader(headers,name){
  if(!Array.isArray(headers))return '';
  const values=headers.filter(h=>typeof h.name==='string'&&h.name.toLowerCase()===name).map(h=>h.value);
  return values.length===1&&typeof values[0]==='string'&&values[0].length<=4096?values[0]:'';
}
export function exactSender(headers){
  const from=safeHeader(headers,'from').trim();
  if(/[\r\n\x00]/.test(from))return null;
  // Accept a single literal address or a single name/address pair; reject lists, groups and malformed ambiguity.
  if(EMAIL.test(from))return from.toLowerCase();
  const pair=/^(?:"(?:[^"\\]|\\.)*"|[^<>,;:"@]*)\s*<([^<>]+)>$/.exec(from);
  return pair&&EMAIL.test(pair[1].trim())?pair[1].trim().toLowerCase():null;
}
function boundedText(value,max){return String(value||'').replace(/[\x00-\x1f\x7f]+/g,' ').trim().slice(0,max);}
// An order email can carry a Bestelling, proforma, timesheet and receipts together.
 // Classify each attachment before applying the candidate count limit. Never use
 // the subject alone: it describes the whole message, not each attached PDF.
export function isBestellingFilename(filename){
  return typeof filename==='string'&&filename.length<=160&&/\.pdf$/i.test(filename)&&
    /(?:^|[^a-z])(?:bestelling(?:s(?:nr|nummer))?|bestelbon|bestelorder|inkooporder|purchase[ _-]*order)(?:[^a-z]|$)/i.test(filename);
}
export function candidateParts(message,rules){
  if(!MESSAGE_ID.test(message?.id||''))return [];
  const sender=exactSender(message.payload?.headers);
  if(!sender)return [];
  const customers=rules.filter(r=>r.senders.includes(sender)).map(r=>r.customerName);
  if(!customers.length)return [];
  const epoch=Number(message.internalDate),received=new Date(epoch);
  if(!Number.isSafeInteger(epoch)||epoch<=0||!Number.isFinite(received.getTime()))return [];
  const subject=boundedText(safeHeader(message.payload?.headers,'subject'),180);
  const items=[],seen=new Set();let nodes=0;
  function walk(part,depth){
    if(!part||depth>8||++nodes>200)return;
    const filename=boundedText(part.filename,160),body=part.body||{},partId=String(part.partId??'');
    if(isBestellingFilename(filename)&&String(part.mimeType||'').toLowerCase()==='application/pdf'&&
      PART_ID.test(partId)&&Number.isSafeInteger(body.size)&&body.size>0&&body.size<=MAX_PDF&&
      (ATTACHMENT_ID.test(body.attachmentId||'')||typeof body.data==='string')&&!seen.has(partId)){
      seen.add(partId);
      items.push({messageId:message.id,partId,filename,receivedAt:received.toISOString(),sender,customerNames:customers,
        subject,size:body.size,attachmentId:body.attachmentId||null,inline:body.attachmentId?null:body.data});
    }
    if(Array.isArray(part.parts))for(const child of part.parts.slice(0,200))walk(child,depth+1);
  }
  walk(message.payload,0);
  return items;
}
async function message(fetchImpl,token,id){
  if(typeof id!=='string'||!MESSAGE_ID.test(id))fail(422,'Posta kimliği geçersiz.');
  // Request only MIME metadata and headers, not text or HTML message bodies.
  const fields='id,internalDate,payload(partId,mimeType,filename,headers,body(size,attachmentId),parts)';
  return get(fetchImpl,token,'messages/'+id+'?'+new URLSearchParams({format:'full',fields}),4*1024*1024);
}
export function publicCandidate(candidate){
  const {attachmentId,inline,...safe}=candidate;
  return safe;
}
export async function scanBestellingMail(config,names,{fetchImpl=globalThis.fetch,recentDays=45}={}){
  if(!Number.isInteger(recentDays)||recentDays<1||recentDays>45)fail(422,'Posta arama aralığı geçersiz.');
  const rules=mailboxScope(config,names);
  if(!mailboxConfigured(config))return {enabled:config.bestellingMailEnabled===true,configured:false,candidates:[],truncated:false};
  if(!rules.length)return {enabled:true,configured:true,candidates:[],truncated:false};
  const token=await accessToken(config,fetchImpl);
  const senders=[...new Set(rules.flatMap(r=>r.senders))];
  // Gmail query contains only validated literal addresses. Fetch exact From again; the query alone is not trusted.
  const q='{'+senders.map(sender=>'from:'+sender).join(' ')+'} newer_than:'+recentDays+'d has:attachment filename:pdf';
  // Three bounded pages; do not silently stop at the first batch of orders.
  const ids=new Set(),tokens=new Set();let pageToken=null,truncated=false;
  for(let pageIndex=0;pageIndex<MAX_MESSAGES/PAGE_SIZE;pageIndex++){
    const params=new URLSearchParams({q,maxResults:String(PAGE_SIZE),fields:'messages(id),nextPageToken'});
    if(pageToken!==null)params.set('pageToken',pageToken);
    const page=await get(fetchImpl,token,'messages?'+params,256*1024);
    if(!page||typeof page!=='object'||Array.isArray(page)||
      (Object.hasOwn(page,'messages')&&!Array.isArray(page.messages)))mailboxError();
    const messages=page.messages||[];
    if(messages.length>PAGE_SIZE)mailboxError();
    for(const entry of messages){
      if(!entry||typeof entry.id!=='string'||!MESSAGE_ID.test(entry.id))mailboxError();
      if(ids.has(entry.id))truncated=true;
      ids.add(entry.id);
    }
    if(!page.nextPageToken){pageToken=null;break;}
    if(typeof page.nextPageToken!=='string'||page.nextPageToken.length>4096||tokens.has(page.nextPageToken))mailboxError();
    pageToken=page.nextPageToken;tokens.add(pageToken);
  }
  if(pageToken!==null)truncated=true;
  const found=[],unique=[...ids];
  for(let i=0;i<unique.length;i+=4){
    const messages=await Promise.all(unique.slice(i,i+4).map(id=>message(fetchImpl,token,id)));
    for(let j=0;j<messages.length;j++){
      if(messages[j].id!==unique[i+j])mailboxError();
      found.push(...candidateParts(messages[j],rules));
    }
  }
  found.sort((a,b)=>b.receivedAt.localeCompare(a.receivedAt)||a.messageId.localeCompare(b.messageId)||a.partId.localeCompare(b.partId));
  const candidates=[];let total=0;
  for(const item of found){
    if(candidates.length>=MAX_CANDIDATES||total+item.size>MAX_TOTAL_PDF){truncated=true;break;}
    total+=item.size;candidates.push(publicCandidate(item));
  }
  return {enabled:true,configured:true,candidates,truncated};
}
export async function downloadBestellingPdf(config,names,messageId,partId,{fetchImpl=globalThis.fetch}={}){
  const rules=mailboxScope(config,names);
  if(!rules.length)fail(404,'Bestelling posta takibi etkin değil.');
  if(typeof partId!=='string'||!PART_ID.test(partId))fail(422,'Posta eki kimliği geçersiz.');
  const token=await accessToken(config,fetchImpl),m=await message(fetchImpl,token,messageId);
  if(m.id!==messageId)mailboxError();
  const candidate=candidateParts(m,rules).find(p=>p.partId===partId);
  if(!candidate)fail(404,'İzinli Bestelling PDF eki bulunamadı.');
  // No arbitrary attachment ID supplied by the APK; resolve it from the fresh allowed message.
  if(!candidate.attachmentId)fail(422,'Bu PDF eki ayrı indirilebilir değil; manuel PDF yükleyin.');
  const result=await get(fetchImpl,token,'messages/'+messageId+'/attachments/'+candidate.attachmentId,Math.ceil(MAX_PDF*4/3)+65536);
  if(typeof result.data!=='string'||! /^[A-Za-z0-9_-]+={0,2}$/.test(result.data)||result.data.length>Math.ceil(MAX_PDF*4/3)+4||
    result.size!==candidate.size)fail(422,'Bestelling PDF eki geçersiz.');
  const pdf=Buffer.from(result.data,'base64url');
  if(pdf.length!==candidate.size||pdf.length>MAX_PDF||pdf.subarray(0,5).toString()!=='%PDF-')fail(422,'Bestelling PDF eki geçersiz.');
  return pdf;
}
