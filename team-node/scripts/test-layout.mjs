import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
const root=new URL('../public/',import.meta.url);
const fixtureRows=[
  {projectId:'one',projectCode:'E260001',projectCity:'Groningen',projectName:'Test site',workDate:'2026-08-12',start:'07:00',end:'15:45',breakMinutes:45,status:'approved',rateCents:1600,kind:'apk',sourceId:'a'},
  {projectId:'one',projectCode:'E260001',projectCity:'Groningen',projectName:'Test site',workDate:'2026-08-13',start:'07:00',end:'16:00',breakMinutes:45,status:'approved',rateCents:1600,kind:'apk',sourceId:'b'},
  {projectId:'two',projectCode:'E260001',projectCity:'Antwerpen',projectName:'A different long project name',workDate:'2026-08-05',start:'07:00',end:'15:45',breakMinutes:45,status:'approved',rateCents:1600,kind:'apk',sourceId:'c'}
];
const server=createServer(async(req,res)=>{
  const path=new URL(req.url,'http://localhost').pathname;
  if(path.startsWith('/api/')){
    const lang=req.headers['x-test-language']||'tr';
    const data=path==='/api/me'?{user:{id:'fixture',name:'Test Worker',role:'employee',preferredLanguage:lang}}:
      path==='/api/worker-report'?{rateCents:1600,records:fixtureRows}:
      {records:[],projects:[],entries:[],receipts:[],leaves:[],absences:[],signatures:[]};
    res.setHeader('content-type','application/json');res.end(JSON.stringify(data));return;
  }
  const file=path==='/'?'index.html':path.slice(1);
  try{const data=await readFile(new URL(file,root));res.setHeader('content-type',file.endsWith('.js')?'text/javascript':file.endsWith('.css')?'text/css':file.endsWith('.png')?'image/png':'text/html');res.end(data);}
  catch{res.statusCode=404;res.end();}
});
await new Promise(r=>server.listen(0,'127.0.0.1',r));
let browser;
try{
 browser=await chromium.launch({headless:true});
 const cases=[
   ...[{width:320,height:640},{width:360,height:640},{width:360,height:740},{width:384,height:800},{width:412,height:850},{width:1280,height:800}].map(viewport=>({viewport,lang:'tr'})),
   ...['nl','ro','en','fr','de','bg'].map(lang=>({viewport:{width:360,height:740},lang}))
 ];
 for(const {viewport,lang} of cases){
  const page=await browser.newPage({viewport,extraHTTPHeaders:{'x-test-language':lang},locale:lang,timezoneId:'Europe/Brussels'});
  const errors=[];page.on('pageerror',e=>errors.push(e.message));
  const signedPeriods=[],posted=[];
  await page.route('**/api/period-signatures**',async route=>{
    const request=route.request(),url=new URL(request.url()),q=url.searchParams;
    if(url.pathname.endsWith('/preview')){
      const startDate=q.get('startDate'),endDate=q.get('endDate'),projectId=q.get('projectId');
      const rows=fixtureRows.filter(r=>r.projectId===projectId&&r.workDate>=startDate&&r.workDate<=endDate).map(({workDate,start,end,breakMinutes})=>({workDate,start,end,breakMinutes}));
      return route.fulfill({json:{snapshot:{workerId:'fixture',workerName:'Test Worker',projectId,projectCode:'E260001',projectName:'Test site',projectCity:'Groningen',startDate,endDate,workRows:rows},previous:null,previewHash:'mock-'+startDate}});
    }
    if(request.method()==='POST'){
      const p=request.postDataJSON();posted.push(p);
      const workRows=fixtureRows.filter(r=>r.projectId===p.projectId&&r.workDate>=p.startDate&&r.workDate<=p.endDate).map(({workDate,start,end,breakMinutes})=>({workDate,start,end,breakMinutes}));
      signedPeriods.push({id:'signed-'+posted.length,...p,workRows,valid:true,superseded:false,revision:1});
      return route.fulfill({json:{ok:true,id:'signed-'+posted.length,revision:1}});
    }
    return route.fulfill({json:{signatures:signedPeriods}});
  });
  await page.clock.setFixedTime(new Date('2026-08-13T12:00:00Z'));
  await page.goto('http://127.0.0.1:'+server.address().port);
  await page.locator('.staff-layout').waitFor();
  const geometry=()=>page.evaluate(()=>{
    const rect=n=>{const r=n.getBoundingClientRect();return [r.x,r.y,r.width,r.height].map(v=>Math.round(v*10)/10);};
    return Object.fromEntries(['.app-header','.bottom-nav','.staff-heading','.staff-period','.staff-page > .staff-stats','.nav-item','.nav-item svg','.nav-item span','.staff-page > .staff-stats .staff-stat'].map(s=>[s,[...document.querySelectorAll(s)].map(rect)]));
  });
  const first=await geometry();
  const actionGeometry=()=>page.locator('.staff-actions').first().evaluate(n=>Array.from(n.children,c=>{const r=c.getBoundingClientRect();return [r.x,r.y,r.width,r.height];}));
  const calendarActions=await actionGeometry();
  const periodGeometry=()=>page.locator('.staff-period-nav').evaluate(n=>Array.from(n.querySelectorAll('.icon-button,.staff-period-center,.staff-period-center svg'),c=>{
    const r=c.getBoundingClientRect();return [r.x,r.y,r.width,r.height].map(v=>Math.round(v*10)/10);
  }));
  const calendarPeriod=await periodGeometry();
  const assertEqualTracks=async()=>{
    const result=await page.locator('.nav-item').evaluateAll(nodes=>nodes.map(n=>{const r=n.getBoundingClientRect();return {width:r.width,height:r.height,top:r.top};}));
    assert.equal(result.length,4);
    for(const slot of result){assert.ok(Math.abs(slot.width-result[0].width)<.1,'Four equal nav widths');assert.equal(slot.height,result[0].height);assert.equal(slot.top,result[0].top);}
    const tiles=await page.locator('.staff-page > .staff-stats > .staff-stat').evaluateAll(nodes=>nodes.map(n=>{const r=n.getBoundingClientRect();return {w:r.width,h:r.height,y:r.y};}));
    assert.ok(Math.abs(tiles[0].w-tiles[1].w)<.1,'Two equal summary widths');
    assert.equal(tiles[0].h,tiles[1].h);assert.equal(tiles[0].y,tiles[1].y);
  };
  await assertEqualTracks();
  for(const tab of ['hours','weekly','monthly','calendar','monthly','weekly','hours','calendar']){
    await page.locator('[data-tab="'+tab+'"]').click();
    assert.deepEqual(await geometry(),first,JSON.stringify({viewport,lang,tab}));
    assert.equal(await page.locator('.nav-item[aria-current="page"]').count(),1);
    await assertEqualTracks();
    if(tab!=='hours')assert.deepEqual(await periodGeometry(),calendarPeriod,'Period arrows and icon slots align across calendar, weekly and monthly');
    if(tab==='hours'){
      assert.deepEqual(await actionGeometry(),calendarActions,'Calendar and hours actions must align');
      assert.ok(await page.locator('.staff-work').count()>0,'Hours fixtures must render');
      await page.locator('.staff-actions .button').last().click();
      assert.equal(await page.locator('.staff-page').getAttribute('data-page'),'receipts');
      await page.locator('[data-tab="hours"]').click();
    }
    if(['weekly','monthly'].includes(tab))assert.ok(await page.locator('.staff-project').count()>0);
    const clipping=await page.locator('.staff-page > .staff-stats strong').evaluateAll(nodes=>nodes.map(n=>({text:n.textContent,scroll:n.scrollWidth,width:n.clientWidth})).filter(n=>n.scroll>n.width+1));
    assert.deepEqual(clipping,[],'Summary numeric text must fit its slot');
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'No horizontal document overflow');
  }
  const days=await page.locator('.calendar-day').count();
  assert.equal(days,31,'Six-row August calendar');
  const fit=await page.locator('.staff-calendar-card').evaluate(n=>{
    const calendar=n.getBoundingClientRect(),nav=document.querySelector('.bottom-nav').getBoundingClientRect();
    return {bottom:calendar.bottom,limit:nav.top};
  });
  assert.ok(fit.bottom<=fit.limit+1,JSON.stringify({viewport,lang,fit}));
  await page.locator('[data-tab="weekly"]').click();
  const project=page.locator('.staff-project').first();
  const signPeriod=async(day)=>{
    await project.locator('.staff-sign-trigger').click();
    const picker=page.locator('.modal');
    await picker.locator('[name=signatureStart]').fill(day);
    await picker.locator('[name=signatureEnd]').fill(day);
    await picker.locator('.staff-sign-preview-button').click();
    await page.locator('.client-sign-preview').waitFor();
    assert.equal(await page.locator('.client-sign-preview article').count(),1,'Only selected date in signer preview');
    assert.equal(await page.locator('#app').evaluate(n=>n.inert),true,'Employee page inaccessible during signing');
    assert.equal(await page.locator('.client-sign-preview').locator('.staff-stats').count(),0,'No wage tiles in signing preview');
    assert.equal(await page.locator('.client-sign-preview').locator('.staff-report-day').count(),0);
    await page.locator('.modal [name=signer]').fill('Synthetic supervisor');
    const pad=page.locator('.signature-pad');
    await pad.scrollIntoViewIfNeeded();
    const rect=await pad.boundingBox();
    await page.mouse.move(rect.x+rect.width*.2,rect.y+rect.height*.5);await page.mouse.down();
    await page.mouse.move(rect.x+rect.width*.7,rect.y+rect.height*.3,{steps:5});await page.mouse.up();
    await page.locator('.staff-sign-submit').click();
    await page.locator('.modal').waitFor({state:'detached'});
    await page.waitForFunction(count=>document.querySelector('.staff-sign-history summary')?.textContent.endsWith('('+count+')'),posted.length);
    assert.equal(await page.locator('#app').evaluate(n=>n.inert),false);
  };
  await signPeriod('2026-08-12');
  assert.equal(posted[0].projectId,'one');assert.equal(posted[0].startDate,'2026-08-12');assert.equal(posted[0].endDate,'2026-08-12');
  assert.equal(posted[0].previewHash,'mock-2026-08-12');assert.match(posted[0].imageBase64,/^data:image\/png;base64,/);
  await signPeriod('2026-08-13');
  assert.equal(posted[1].startDate,'2026-08-13');assert.equal(posted[1].endDate,'2026-08-13');
  await project.locator('.staff-sign-history summary').click();
  assert.equal(await project.locator('.staff-sign-history-row').count(),2);
  assert.match(await project.locator('.staff-sign-coverage strong').textContent(),/16.*15.*\/.*16.*15/,'No double counting of signed hours');
  await page.locator('[data-tab="monthly"]').click();
  assert.ok(await page.locator('.staff-sign-trigger').count()>=2,'Signing accessible from monthly view');
  await page.locator('[data-tab="hours"]').click();
  assert.ok(await page.locator('.staff-sign-trigger').count()>=1,'Signing accessible from hours');
  assert.deepEqual(errors,[]);
  console.log('PASS geometry, controls, six-row calendar, receipts and separate signature periods',viewport,lang);
  await page.close();
 }
}finally{await browser?.close();await new Promise(r=>server.close(r));}
