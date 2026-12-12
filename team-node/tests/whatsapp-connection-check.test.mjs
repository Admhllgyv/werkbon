import test from 'node:test';
import assert from 'node:assert/strict';
import {checkWhatsAppConnection} from '../src/whatsapp-connection-check.mjs';

test('manual WhatsApp check reads only the selected sender and exposes no secret',async()=>{
  const config={whatsappToken:'test-only-token',whatsappPhoneId:'12345',whatsappGraphVersion:'v24.0'};
  const verified=await checkWhatsAppConnection(config,async(url,options)=>{
    assert.equal(url,'https://graph.facebook.com/v24.0/12345?fields=id,display_phone_number');
    assert.equal(options.method,'GET');
    assert.equal(options.redirect,'error');
    return Response.json({id:'12345',display_phone_number:'+1 (555) 010-0987',other:'never exposed'});
  });
  assert.deepEqual(verified,{status:'verified',senderNumber:'+15550100987'});
  assert.deepEqual(await checkWhatsAppConnection(config,async()=>new Response(null,{status:401})),{status:'rejected'});
  assert.deepEqual(await checkWhatsAppConnection(config,async()=>Response.json({id:'678'})),{status:'unavailable'});
  assert.deepEqual(await checkWhatsAppConnection({}),{status:'not_configured'});
});
