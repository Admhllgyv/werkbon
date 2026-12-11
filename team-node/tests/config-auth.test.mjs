import test from 'node:test';
import assert from 'node:assert/strict';
import {configFromEnv,validateServerConfig} from '../src/config.mjs';
import {passwordHash,passwordValid,tokenHash} from '../src/auth.mjs';
import {connectionOptions} from '../src/db.mjs';

test('secure configuration defaults disable all outbound messages',()=>{
  const config=configFromEnv({});
  assert.equal(config.outboundEnabled,false);assert.equal(config.whatsappReady,false);
  assert.equal(config.secureCookies,true);assert.equal(config.trustProxy,0);
  assert.equal(config.ocrTimeoutMs,45000);
  assert.throws(()=>validateServerConfig(config),/ADM_PUBLIC_URL/);
});
test('public URL and proxy settings fail closed',()=>{
  for(const url of ['http://example.test','https://user:password@example.test','https://example.test/hidden','https://example.test?x=1'])
    assert.throws(()=>configFromEnv({ADM_PUBLIC_URL:url}));
  assert.throws(()=>configFromEnv({ADM_PUBLIC_URL:'https://example.test',ADM_INSECURE_LOCAL_COOKIES:'1'}));
  assert.equal(configFromEnv({ADM_PUBLIC_URL:'http://127.0.0.1:8000',ADM_INSECURE_LOCAL_COOKIES:'1'}).secureCookies,false);
  assert.throws(()=>configFromEnv({ADM_TRUST_PROXY_HOPS:'true'}));
  assert.throws(()=>configFromEnv({ADM_SESSION_DAYS:'500'}));
});
test('WhatsApp needs explicit provider version, credentials and enabled switch',()=>{
  const values={ADM_PUBLIC_URL:'https://example.test',ADM_OUTBOUND_ENABLED:'1',WHATSAPP_TOKEN:'fake',WHATSAPP_PHONE_ID:'123456789',WHATSAPP_REMINDER_TEMPLATE:'example'};
  assert.equal(configFromEnv(values).whatsappReady,false);
  assert.equal(configFromEnv({...values,WHATSAPP_GRAPH_VERSION:'v27.0'}).whatsappReady,true);
});
test('password verification is scrypt, salted, bounded and compatible with padded legacy format',async()=>{
  const password='Synthetic-Long-Pass-42';
  const first=await passwordHash(password),second=await passwordHash(password);
  assert.notEqual(first,second);assert.equal(await passwordValid(password,first),true);
  assert.equal(await passwordValid('incorrect',first),false);
  const padded=first.split('$').map((p,i)=>i?Buffer.from(p,'base64url').toString('base64url').padEnd(i===1?24:44,'='):p).join('$');
  assert.equal(await passwordValid(password,padded),true);
  for(const value of ['bad','scrypt$x$x','scrypt$'+ 'A'.repeat(100)+'$xx']) assert.equal(await passwordValid(password,value),false);
  await assert.rejects(passwordHash('seven77'));
  assert.equal(await passwordValid('abcdefgh',await passwordHash('abcdefgh')),true);
  assert.equal(await passwordValid('x'.repeat(257),first),false);
  assert.match(tokenHash('token'),/^[a-f0-9]{64}$/);
});
test('MySQL connection options reject injected parameters and preserve literal passwords',()=>{
  const cfg=configFromEnv({ADM_DB_URL:'mysql://user:p%40ss%3Aword@127.0.0.1:3306/adm_test'});
  const result=connectionOptions(cfg);
  assert.equal(result.password,'p@ss:word');assert.equal(result.multipleStatements,false);
  assert.throws(()=>connectionOptions(configFromEnv({ADM_DB_URL:'mysql://user:pass@localhost/db?multipleStatements=true'})));
});


test('language-specific template settings require both a name and a matching language code',()=>{
  const vals={ADM_PUBLIC_URL:'https://example.test',ADM_OUTBOUND_ENABLED:'1',WHATSAPP_TOKEN:'fake',WHATSAPP_PHONE_ID:'123456789',WHATSAPP_GRAPH_VERSION:'v27.0'};
  assert.throws(()=>configFromEnv({...vals,WHATSAPP_REMINDER_TEMPLATE_RO:'adm_ro'}));
  assert.throws(()=>configFromEnv({...vals,WHATSAPP_REMINDER_TEMPLATE_RO:'adm_ro',WHATSAPP_REMINDER_LANGUAGE_RO:'tr'}));
  const result=configFromEnv({...vals,WHATSAPP_REMINDER_TEMPLATE_RO:'adm_ro',WHATSAPP_REMINDER_LANGUAGE_RO:'ro'});
  assert.equal(result.whatsappReady,true);
  assert.deepEqual(result.whatsappLocaleTemplates.ro,{name:'adm_ro',language:'ro'});
});

test('multi-recipient scope is explicit, bounded and fail-closed; old single pilot still works',()=>{
  const vals={ADM_PUBLIC_URL:'https://example.test',ADM_WHATSAPP_ASSISTANT_ENABLED:'1',WHATSAPP_TOKEN:'fake',WHATSAPP_PHONE_ID:'123456789',WHATSAPP_GRAPH_VERSION:'v27.0',WHATSAPP_APP_SECRET:'test',WHATSAPP_VERIFY_TOKEN:'test',WHATSAPP_PILOT_PHONE:'+32470000001'};
  assert.equal(configFromEnv(vals).whatsappAssistantReady,true);
  assert.equal(configFromEnv({...vals,WHATSAPP_PILOT_PHONES:'+32470000002, +32470000003'}).whatsappAssistantReady,true);
  for(const list of ['invalid','+32470000001,','+32470000001,+32470000001',Array.from({length:6},(_,i)=>'+3247000000'+i).join(',')]){
    assert.equal(configFromEnv({...vals,WHATSAPP_PILOT_PHONES:list}).whatsappAssistantReady,false);
  }
  assert.equal(configFromEnv({...vals,ADM_WHATSAPP_ASSISTANT_ENABLED:'0'}).whatsappAssistantReady,false);
});
