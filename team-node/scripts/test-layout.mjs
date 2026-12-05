import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
const root=new URL('../public/',import.meta.url);
const server=createServer(async(req,res)=>{
  const path=new URL(req.url,'http://localhost').pathname;
  if(path.startsWith('/api/')){
    const data=path==='/api/me'?{user:{id:'fixture',name:'Test Worker',role:'employee',preferredLanguage:'tr'}}:{records:[],projects:[],entries:[],receipts:[],leaves:[],absences:[],signatures:[]};
    res.setHeader('content-type','application/json');res.end(JSON.stringify(data));return;
  }
  const file=path==='/'?'index.html':path.slice(1);
  try{const data=await readFile(new URL(file,root));res.setHeader('content-type',file.endsWith('.js')?'text/javascript':file.endsWith('.css')?'text/css':file.endsWith('.png')?'image/png':'text/html');res.end(data);}
  catch{res.statusCode=404;res.end();}
});
await new Promise(r=>server.listen(0,'127.0.0.1',r));
const browser=await chromium.launch({headless:true});
try{
 for(const viewport of [{width:360,height:740},{width:384,height:800},{width:412,height:850},{width:1280,height:800}]){
  const page=await browser.newPage({viewport});
  await page.goto('http://127.0.0.1:'+server.address().port);
  await page.locator('.staff-layout').waitFor();
  const geometry=()=>page.evaluate(()=>{
    const rect=n=>{const r=n.getBoundingClientRect();return [r.x,r.y,r.width,r.height].map(v=>Math.round(v*10)/10);};
    return Object.fromEntries(['.app-header','.bottom-nav','.staff-heading','.staff-period','.staff-stats','.nav-item'].map(s=>[s,[...document.querySelectorAll(s)].slice(0,s==='.nav-item'?4:1).map(rect)]));
  });
  const first=await geometry();
  for(const tab of ['hours','weekly','monthly','calendar']){
    await page.locator('[data-tab="'+tab+'"]').click();
    assert.deepEqual(await geometry(),first,JSON.stringify({viewport,tab}));
  }
  const days=await page.locator('.calendar-day').count();
  assert.ok(days>=28&&days<=31);
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
  await page.close();
 }
}finally{await browser.close();await new Promise(r=>server.close(r));}
