import test from 'node:test';
import assert from 'node:assert/strict';
import {buildAssistantMessage,extractIncoming,sendAssistantReply} from '../src/whatsapp-assistant.mjs';
import {copyFor} from '../src/whatsapp-copy.mjs';
const phone='+15550000123',phoneId='123456789',nonce='a'.repeat(32);
const buttons=language=>['confirm','edit','cancel'].map(action=>({id:'adm:'+nonce+':'+action,title:copyFor(language)[action]}));
test('all seven language button sets fit official interactive API and contain no visible codes',()=>{
  for(const lang of ['tr','nl','ro','en','fr','de','bg']){
    const b=buttons(lang),message=buildAssistantMessage(phone,'07:00–15:45',b);
    assert.equal(message.type,'interactive');
    assert.equal(message.interactive.type,'button');
    assert.deepEqual(message.interactive.action.buttons,b.map(reply=>({type:'reply',reply})));
    assert.ok(b.every(x=>x.title.length<=20&&!/\d/.test(x.title)));
    assert.doesNotMatch(copyFor(lang).confirmHelp,/\d{6}/);
  }
  assert.equal(buildAssistantMessage(phone,'Hi').type,'text');
  assert.throws(()=>buildAssistantMessage(phone,'x'.repeat(1025),buttons('tr')));
  assert.throws(()=>buildAssistantMessage(phone,'Hi',[buttons('tr')[0],buttons('tr')[0],buttons('tr')[2]]));
  assert.throws(()=>buildAssistantMessage(phone,'Hi',buttons('tr').map(b=>({...b,title:'x'.repeat(21)}))));
});
test('extract only a signed-webhook compatible reply button ID, never visible title or template callback',()=>{
  const now=new Date('2026-12-05T12:00:00Z');
  const common={id:'synthetic',from:phone.slice(1),timestamp:String(now.getTime()/1000)};
  const button=buttons('tr')[0].id;
  const messages=[
    {...common,type:'interactive',interactive:{type:'button_reply',button_reply:{id:button,title:'Cancel'}}},
    {...common,id:'text',type:'text',text:{body:button}},
    {...common,id:'bad',type:'interactive',interactive:{type:'button_reply',button_reply:{id:'confirm',title:'Onayla'}}},
    {...common,id:'template',type:'button',button:{payload:button,text:'Onayla'}},
    {...common,id:'list',type:'interactive',interactive:{type:'list_reply',list_reply:{id:button}}}
  ];
  const payload={object:'whatsapp_business_account',entry:[{changes:[{field:'messages',value:{messaging_product:'whatsapp',metadata:{phone_number_id:phoneId},messages}}]}]};
  const diagnostics={};const events=extractIncoming(payload,phoneId,now,diagnostics);
  assert.equal(events.length,2);
  assert.equal(events[0].buttonId,button);assert.equal(events[0].text,'');
  assert.equal(events[1].buttonId,undefined);assert.equal(events[1].text,button);
  assert.equal(diagnostics.unsupported_interactive,2);assert.equal(diagnostics.unsupported_text,1);
});
test('reply sender builds interactive POST and refuses non-pilot or uncertain delivery',async()=>{
  const config={whatsappAssistantReady:true,whatsappPilotPhone:phone,whatsappGraphVersion:'v27.0',whatsappPhoneId:phoneId,whatsappToken:'test-only'};
  let captured;
  await sendAssistantReply(config,phone,'Check shift',{buttons:buttons('en'),fetchImpl:async(url,options)=>{
    captured={url,payload:JSON.parse(options.body),headers:options.headers};
    return {ok:true,json:async()=>({messages:[{id:'synthetic-id'}]})};
  }});
  assert.equal(captured.url,'https://graph.facebook.com/v27.0/'+phoneId+'/messages');
  assert.equal(captured.headers.authorization,'Bearer test-only');
  assert.equal(captured.payload.type,'interactive');
  assert.equal(captured.payload.interactive.action.buttons.length,3);
  await assert.rejects(sendAssistantReply(config,'+15550000444','Hi',{fetchImpl:async()=>{throw new Error('Must not call');}}),/not ready/);
  await assert.rejects(sendAssistantReply(config,phone,'Hi',{fetchImpl:async()=>({ok:false})}),/uncertain/);
});

test('explicit list overrides legacy pilot and provider diagnostics contain only safe numeric codes',async()=>{
  const other='+15550000444',legacy='+15550000555';
  const config={whatsappAssistantReady:true,whatsappPilotPhone:legacy,whatsappPilotPhones:phone+','+other,whatsappGraphVersion:'v27.0',whatsappPhoneId:phoneId,whatsappToken:'test-only'};
  for(const recipient of [phone,other])await sendAssistantReply(config,recipient,'Hi',{fetchImpl:async(_url,options)=>{
    assert.equal(JSON.parse(options.body).to,recipient.slice(1));return {ok:true,json:async()=>({messages:[{id:'synthetic'}]})};
  }});
  await assert.rejects(sendAssistantReply(config,legacy,'Hi',{fetchImpl:async()=>assert.fail('wrong recipient')}),/not ready/);
  await assert.rejects(sendAssistantReply(config,phone,'Hi',{fetchImpl:async()=>({ok:false,status:400,json:async()=>({error:{code:10,error_subcode:463,message:'private provider details'}})})}),error=>{
    assert.equal(error.httpStatus,400);assert.equal(error.metaCode,10);assert.equal(error.metaSubcode,463);
    assert.doesNotMatch(error.message,/private provider details/);return true;
  });
});
