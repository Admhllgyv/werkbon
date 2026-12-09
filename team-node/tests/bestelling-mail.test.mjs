import test from 'node:test';
import assert from 'node:assert/strict';
import {GMAIL_READONLY,parseMailSenders,exactSender,isBestellingFilename,candidateParts,scanBestellingMail,downloadBestellingPdf} from '../src/bestelling-mail.mjs';
const pdf=Buffer.from('%PDF-1.4\nSynthetic fixture\n%%EOF');
const names=['Synthetic BE'];
const rules=parseMailSenders(JSON.stringify([{customerName:names[0],senders:['orders@example.test']},{customerName:'Synthetic NL',senders:['other@example.test']}]));
const config={bestellingMailEnabled:true,bestellingGmailClientId:'synthetic',bestellingGmailClientSecret:'synthetic',bestellingGmailRefreshToken:'synthetic',bestellingMailSenders:rules};
const msg={id:'message1',internalDate:'1796726400000',payload:{headers:[{name:'From',value:'Orders <orders@example.test>'},{name:'Subject',value:'Synthetic Bestelling'}],parts:[{partId:'1',mimeType:'application/pdf',filename:'Bestelling.pdf',body:{size:pdf.length,attachmentId:'attachment1'}},{partId:'2',mimeType:'text/html',filename:'unrelated.pdf',body:{size:10,attachmentId:'bad'}}]}};
function mock(message=msg,scope=GMAIL_READONLY){
  const requests=[];
  const fetchImpl=async(url,options)=>{
    requests.push({url,method:options.method});
    const result=url.includes('oauth2.googleapis.com')?{access_token:'synthetic-token',token_type:'Bearer',scope}:
      url.includes('/attachments/')?{size:pdf.length,data:pdf.toString('base64url')}:
      url.includes('messages?')?{messages:[{id:'message1'}]}:message;
    return new Response(JSON.stringify(result),{status:200,headers:{'content-type':'application/json'}});
  };
  return {requests,fetchImpl};
}
test('exact sender and customer rules; malformed and duplicate headers rejected',()=>{
  assert.equal(exactSender(msg.payload.headers),'orders@example.test');
  for(const from of ['orders@example.test.evil','Orders <orders@example.test>, attacker@example.test','<orders@example.test>\nFrom: other@example.test']){
    const forged={...msg,payload:{...msg.payload,headers:[{name:'From',value:from}]}};
    assert.deepEqual(candidateParts(forged,rules),[]);
  }
  assert.equal(exactSender([{name:'From',value:'orders@example.test'},{name:'From',value:'other@example.test'}]),null);
  assert.throws(()=>parseMailSenders('[{"customerName":"x","senders":["a@example.test }"]}]'));
});
test('read-only scan returns PDF metadata without provider attachment IDs or other customers',async()=>{
  const m=mock();
  const result=await scanBestellingMail(config,names,m);
  assert.equal(result.configured,true);assert.equal(result.candidates.length,1);
  assert.equal(result.candidates[0].messageId,'message1');assert.equal(result.candidates[0].partId,'1');
  assert.deepEqual(result.candidates[0].customerNames,names);
  assert.equal(Object.hasOwn(result.candidates[0],'attachmentId'),false);
  assert.ok(m.requests.every(r=>r.method==='GET'||r.url==='https://oauth2.googleapis.com/token'));
  assert.ok(new URL(m.requests.find(r=>r.url.includes('messages?')).url).searchParams.get('q').includes('from:orders@example.test'));
  assert.ok(!new URL(m.requests.find(r=>r.url.includes('messages?')).url).searchParams.get('q').includes('other@example.test'));
  const d=await downloadBestellingPdf(config,names,'message1','1',m);
  assert.deepEqual(d,pdf);
  await assert.rejects(downloadBestellingPdf(config,names,'message1','2',m),{status:404});
  await assert.rejects(downloadBestellingPdf(config,['Synthetic NL'],'message1','1',m),{status:404});
});
test('no provider access when disabled or no enabled exact customer; broader OAuth scope blocked',async()=>{
  const m=mock();
  assert.equal((await scanBestellingMail({...config,bestellingMailEnabled:false},names,m)).configured,false);
  assert.deepEqual((await scanBestellingMail(config,['synthetic be'],m)).candidates,[]);
  assert.equal(m.requests.length,0);
  await assert.rejects(scanBestellingMail(config,names,mock(msg,'https://mail.google.com/')),{status:503});
});


test('mixed forwarded order mail filters individual attachments before the candidate limit',async()=>{
  for(const name of ['Bestelling-BE000001.pdf','Bestelling.pdf','BESTELBON-100.PDF','Purchase order.pdf'])
    assert.equal(isBestellingFilename(name),true,name);
  for(const name of ['Werkbon_W472026_E000001.pdf','Site W47.pdf','Factuur-VF1300.pdf','receipt.pdf','Bestelling.txt','mybestelling.pdf'])
    assert.equal(isBestellingFilename(name),false,name);
  const attachments=Array.from({length:18},(_,i)=>({partId:String(i+1),mimeType:'application/pdf',
    filename:i===17?'Bestelling-BE000001.pdf':(i%2?'Werkbon_W472026_'+i+'.pdf':'Site '+i+' W47.pdf'),
    body:{size:pdf.length,attachmentId:'attachment'+(i+1)}}));
  const forwarded={...msg,payload:{...msg.payload,headers:[{name:'From',value:'Orders <orders@example.test>'},
    {name:'Subject',value:'FW: Pro forma W47 / Bestelling'}],parts:attachments}};
  assert.deepEqual(candidateParts(forwarded,rules).map(c=>c.filename),['Bestelling-BE000001.pdf']);
  const m=mock(forwarded);
  const result=await scanBestellingMail(config,names,m);
  assert.equal(result.candidates.length,1);assert.equal(result.candidates[0].partId,'18');assert.equal(result.truncated,false);
  await assert.rejects(downloadBestellingPdf(config,names,'message1','1',m),{status:404});
  assert.deepEqual(await downloadBestellingPdf(config,names,'message1','18',m),pdf);
});

test('multiple provider pages and batches of order attachments are scanned without the former twelve-document cutoff',async()=>{
  const requests=[];
  const fetchImpl=async(url)=>{
    requests.push(url);
    if(url.includes('oauth2.googleapis.com'))return Response.json({access_token:'synthetic',token_type:'Bearer',scope:GMAIL_READONLY});
    if(url.includes('messages?')){
      const page=new URL(url).searchParams.get('pageToken');
      return Response.json(page?{messages:[{id:'mail2'}]}:{messages:[{id:'mail1'}],nextPageToken:'page-two'});
    }
    const id=url.includes('/mail1?')?'mail1':'mail2';
    const parts=Array.from({length:10},(_,i)=>({partId:String(i+1),mimeType:'application/pdf',
      filename:'Bestelling-BE0000'+String(i).padStart(2,'0')+'.pdf',body:{size:pdf.length,attachmentId:'attachment'+i}}));
    return Response.json({...msg,id,payload:{...msg.payload,parts}});
  };
  const scanned=await scanBestellingMail(config,names,{fetchImpl});
  assert.equal(scanned.candidates.length,20);
  assert.equal(scanned.truncated,false);
  assert.equal(new Set(scanned.candidates.map(c=>c.messageId+':'+c.partId)).size,20);
  assert.ok(requests.some(u=>u.includes('pageToken=page-two')));
});
test('bounded scan marks unfinished provider pages or candidate overflow and refuses repeated cursor',async()=>{
  const mockPages=repeat=>async url=>{
    if(url.includes('oauth2.googleapis.com'))return Response.json({access_token:'synthetic',token_type:'Bearer',scope:GMAIL_READONLY});
    if(url.includes('messages?')){
      const token=new URL(url).searchParams.get('pageToken');
      const n=token?Number(token)+1:1;
      return Response.json({messages:[{id:'mail'+n}],nextPageToken:repeat?'1':String(n)});
    }
    const id=/\/messages\/(mail\d+)\?/.exec(url)[1];
    const parts=Array.from({length:20},(_,i)=>({partId:String(i+1),mimeType:'application/pdf',filename:'Bestelling-'+i+'.pdf',body:{size:pdf.length,attachmentId:'a'+i}}));
    return Response.json({...msg,id,payload:{...msg.payload,parts}});
  };
  const result=await scanBestellingMail(config,names,{fetchImpl:mockPages(false)});
  assert.equal(result.candidates.length,48);assert.equal(result.truncated,true);
  await assert.rejects(scanBestellingMail(config,names,{fetchImpl:mockPages(true)}),{status:503});
});
