import test from 'node:test';
import assert from 'node:assert/strict';
import {createHmac} from 'node:crypto';
import {extractIncoming,processIncoming} from '../src/whatsapp-assistant.mjs';
import {registerWhatsAppWebhooks} from '../src/whatsapp.mjs';
import {configFromEnv} from '../src/config.mjs';
const instant=new Date('2026-01-01T10:00:00Z');
const message={id:'synthetic-message',from:'15550000123',type:'text',text:{body:'synthetic private text'},timestamp:String(instant.getTime()/1000)};
const envelope=(phone,messages)=>({object:'whatsapp_business_account',entry:[{changes:[{field:'messages',value:{messaging_product:'whatsapp',metadata:{phone_number_id:phone},messages}}]}]});
test('opt-in diagnostic flag defaults off and accepts 1',()=>{
  assert.equal(configFromEnv({}).whatsappDiagnostics,false);
  assert.equal(configFromEnv({ADM_WHATSAPP_DIAGNOSTICS:'1'}).whatsappDiagnostics,true);
});
test('extract diagnostics classify reasons without changing accepted events or storing identifiers',()=>{
  const d={};
  const payload=envelope('123',[message,{...message,type:'image'},{...message,from:''},{...message,timestamp:'bad'},{...message,timestamp:'1504902988'}]);
  assert.deepEqual(extractIncoming(payload,'123',instant,d),extractIncoming(payload,'123',instant));
  assert.deepEqual(d,{incoming:5,eligible_event:1,unsupported_text:1,invalid_sender_or_id:1,invalid_timestamp:1,timestamp_outside_window:1});
  const mismatch={};
  assert.deepEqual(extractIncoming(payload,'456',instant,mismatch),[]);
  assert.deepEqual(mismatch,{phone_id_mismatch:1});
  assert.equal(JSON.stringify(d).includes(message.from),false);
  assert.equal(JSON.stringify(d).includes(message.text.body),false);
});
test('pilot mismatch and duplicate remain rejected; reason counts contain no user data',async()=>{
  const event=extractIncoming(envelope('123',[message]),'123',instant)[0];
  const d={};
  const db={transaction:async f=>f({one:async()=>null,query:async()=>{throw Error('wrong pilot must not query users');}})};
  assert.deepEqual(await processIncoming(db,{whatsappAssistantReady:true,whatsappPilotPhone:'+15550000999'},[event],undefined,instant,d),[]);
  assert.deepEqual(d,{pilot_mismatch:1});
});
test('signed sample reports mismatch, diagnostic disabled produces no log; bad signature is rejected',async()=>{
  const payload=envelope('123',[message]);
  const rawBody=Buffer.from(JSON.stringify(payload)),secret='test-only-secret';
  const signature='sha256='+createHmac('sha256',secret).update(rawBody).digest('hex');
  const db={transaction:async f=>f({one:async()=>null})};
  const logs=[],saved=console.info;
  console.info=(...args)=>logs.push(args.join(' '));
  try{
    for(const enabled of [false,true]){
      let handler;
      const app={get(){},post(_path,fn){handler=fn;}};
      registerWhatsAppWebhooks(app,db,{whatsappAppSecret:secret,whatsappDiagnostics:enabled,whatsappAssistantReady:true,whatsappPhoneId:'456'});
      const out=[];
      await handler({body:payload,rawBody,headers:{'x-hub-signature-256':signature}},{json:v=>out.push(v)});
      assert.deepEqual(out,[{ok:true}]);
      if(!enabled)assert.deepEqual(logs,[]);
      else{
        assert.equal(logs.length,1);
        assert.deepEqual(JSON.parse(logs[0].slice('[ADM WA] '.length)),{stage:'complete',status_events:0,phone_id_mismatch:1});
        await assert.rejects(handler({body:payload,rawBody,headers:{}},{json(){throw Error('must not succeed');}}),{status:403});
        assert.equal(logs.length,2);
        assert.ok(logs[1].includes('signature_rejected'));
        assert.ok(logs.every(x=>!x.includes(message.from)&&!x.includes(message.text.body)&&!x.includes(secret)));
      }
    }
  }finally{console.info=saved;}
});
