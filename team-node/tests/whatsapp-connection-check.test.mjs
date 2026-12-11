import test from 'node:test';
import assert from 'node:assert/strict';
import {checkWhatsAppConnection} from '../src/whatsapp-connection-check.mjs';

test('manual WhatsApp check reads only the selected sender and exposes no secret',async()=>{
  const config={whatsappToken:'test-only-token',whatsappPhoneId:'12345',whatsappGraphVersion:'v24.0'};
  const verified=await checkWhatsAppConnection(config,async(url,options)=>{
    assert.equal(url,'https://graph.facebook.com/v24.0/12345?fields=id');
    assert.equal(options.method,'GET');
    assert.equal(options.redirect,'error');
    return Response.json({id:'12345'});
  });
  assert.deepEqual(verified,{status:'verified'});
  assert.deepEqual(await checkWhatsAppConnection(config,async()=>new Response(null,{status:401})),{status:'rejected'});
  assert.deepEqual(await checkWhatsAppConnection(config,async()=>Response.json({id:'678'})),{status:'unavailable'});
  assert.deepEqual(await checkWhatsAppConnection({}),{status:'not_configured'});
});
