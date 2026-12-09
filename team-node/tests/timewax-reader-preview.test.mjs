import test from 'node:test';
import assert from 'node:assert/strict';
import {parseReaderPreviewConfig} from '../src/timewax-reader-preview.mjs';
test('reader preview requires explicit HTTPS origin, independent key hash and two exact distinct sources',()=>{
  const base={ADM_PUBLIC_URL:'https://example.test',ADM_TIMEWAX_READER_PREVIEW_ENABLED:'1',
    ADM_TIMEWAX_READER_PREVIEW_ORIGIN:'chrome-extension://'+'a'.repeat(32),
    ADM_TIMEWAX_READER_PREVIEW_TOKEN_SHA256:'b'.repeat(64),
    ADM_TIMEWAX_READER_PREVIEW_MAPPINGS:JSON.stringify([{source:'ADM Synthetic A',userId:'c'.repeat(32)},{source:'ADM Synthetic B',userId:'d'.repeat(32)}])};
  assert.equal(parseReaderPreviewConfig({}).enabled,false);
  assert.equal(parseReaderPreviewConfig(base).enabled,true);
  for(const change of [{ADM_PUBLIC_URL:'http://localhost'},{ADM_TIMEWAX_READER_PREVIEW_ORIGIN:'*'},
    {ADM_TIMEWAX_READER_PREVIEW_TOKEN_SHA256:'secret'},{ADM_TIMEWAX_READER_PREVIEW_MAPPINGS:'[]'},
    {ADM_TIMEWAX_READER_PREVIEW_MAPPINGS:JSON.stringify([{source:'ADM Synthetic A',userId:'c'.repeat(32)},{source:'adm synthetic a',userId:'d'.repeat(32)}])},
    {ADM_TIMEWAX_READER_PREVIEW_ENABLED:'true'}])assert.throws(()=>parseReaderPreviewConfig({...base,...change}));
});
