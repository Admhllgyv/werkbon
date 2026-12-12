import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile, mkdir } from 'node:fs/promises';
const root=new URL('../public/',import.meta.url);
const screenshotDir=new URL('../layout-screenshots/',import.meta.url);await mkdir(screenshotDir,{recursive:true});
const fixtureProjects=[{id:'one',code:'E260001',city:'Groningen',name:'Kruidvat Groningen',customerName:'Synthetic customer',signatureRequired:true},{id:'two',code:'E260002',city:'Antwerpen',name:'Antwerpen IPXL',customerName:'Synthetic optional customer',signatureRequired:false}];
const fixtureRows=[
  {projectId:'one',projectCode:'E260001',projectCity:'Groningen',projectName:'Kruidvat Groningen',projectCustomerName:'Synthetic customer',signatureRequired:true,workDate:'2026-08-12',start:'07:00',end:'15:45',breakMinutes:45,status:'imported',rateCents:1600,earnedCents:12800,kind:'werkbon',sourceId:'a'},
  {projectId:'one',projectCode:'E260001',projectCity:'Groningen',projectName:'Kruidvat Groningen',projectCustomerName:'Synthetic customer',signatureRequired:true,workDate:'2026-08-13',start:'07:00',end:'16:00',breakMinutes:45,status:'submitted',rateCents:1600,kind:'site',sourceId:'team:b'},
  {projectId:'two',projectCode:'E260001',projectCity:'Antwerpen',projectName:'Antwerpen IPXL',projectCustomerName:'Synthetic optional customer',signatureRequired:false,workDate:'2026-08-05',start:'07:00',end:'15:45',breakMinutes:45,status:'imported',rateCents:1600,earnedCents:12800,kind:'werkbon',sourceId:'c'}
];
const fixtureReceipts=[
  {id:'receipt-day',workerId:'fixture',projectId:'one',receiptDate:'2026-08-13',createdAt:'2026-08-13T10:00:00Z',amount:12.50,confirmed:true,status:'approved'},
  {id:'receipt-other-day',workerId:'fixture',projectId:'one',receiptDate:'2026-08-12',createdAt:'2026-08-12T10:00:00Z',amount:18,confirmed:true,status:'approved'},
  {id:'receipt-other-worker',workerId:'other',projectId:'one',receiptDate:'2026-08-13',createdAt:'2026-08-13T10:00:00Z',amount:25,confirmed:true,status:'approved'}
];
const fixtureLeaves=[
  {id:'leave-rejected',userId:'fixture',startDate:'2026-08-06',endDate:'2026-08-06',kind:'leave',status:'rejected',revision:2,
    clientId:'test-leave-rejected',note:'Synthetic employee note',decisionNote:'Synthetic manager decline'},
  {id:'leave-approved',userId:'fixture',startDate:'2026-08-07',endDate:'2026-08-07',kind:'leave',status:'approved',revision:2,
    clientId:'test-leave-approved',decisionNote:'Synthetic manager approval'},
  {id:'leave-other',userId:'other',startDate:'2026-08-06',endDate:'2026-08-06',kind:'leave',status:'approved',revision:2,
    decisionNote:'Synthetic other account note'},
];
const server=createServer(async(req,res)=>{
  const path=new URL(req.url,'http://localhost').pathname;
  if(path.startsWith('/api/')){
    const lang=req.headers['x-test-language']||'tr';
    const data=path==='/api/projects'?{projects:fixtureProjects}:path==='/api/me'?{user:{id:'fixture',name:'Test Worker',role:'employee',preferredLanguage:lang},settings:{workDefaults:{start:'06:30',end:'16:00',breakMinutes:50}}}:
      path==='/api/worker-report'?{rateCents:1600,records:fixtureRows}:
      path==='/api/calendar'?{leaves:fixtureLeaves,absences:[]}:
      path==='/api/receipts'?{receipts:fixtureReceipts}:
      path==='/api/entries'?{entries:[{...fixtureRows[1],id:'b',revision:1,workerId:'fixture'}]}:
      {records:[],projects:[],entries:[],receipts:[],leaves:[],absences:[],signatures:[]};
    res.setHeader('content-type','application/json');res.end(JSON.stringify(data));return;
  }
  const file=path==='/'?'index.html':path.slice(1);
  try{const data=await readFile(new URL(file,root));res.setHeader('content-type',file.endsWith('.js')?'text/javascript':file.endsWith('.css')?'text/css':file.endsWith('.png')?'image/png':'text/html');res.end(data);}
  catch{res.statusCode=404;res.end();}
});
await new Promise(r=>server.listen(0,'127.0.0.1',r));
async function capturePortal(page,name){
  // A rendered route may recreate the header image; wait until that exact
  // image is decoded so the visual acceptance artifact never omits the logo.
  const logo=page.locator('.app-header .brand img');
  await logo.waitFor({state:'visible'});
  await page.waitForFunction(()=>{const img=document.querySelector('.app-header .brand img');return img?.complete&&img.naturalWidth>0;});
  await logo.evaluate(img=>img.decode());
  await page.screenshot({path:new URL(name,screenshotDir).pathname});
}
async function checkStaffSheet(page,viewport){
  const result=await page.locator('.staff-modal-backdrop .modal').evaluate(node=>{
    const r=node.getBoundingClientRect(),head=node.querySelector('.modal-head'),body=node.querySelector('.modal-body');
    return {w:r.width,y:r.y,bottom:r.bottom,header:head.getBoundingClientRect().bottom,body:body.getBoundingClientRect().top,
      inert:document.querySelector('#app').inert,close:head.querySelector('button').getBoundingClientRect().width};
  });
  assert.equal(result.inert,true);
  assert.equal(result.header,result.body);
  assert.equal(result.close,44);
  assert.equal(result.w,viewport.width<650?viewport.width-20:470);
  assert.ok(result.y>=10&&result.bottom<=viewport.height-10);
}
async function checkStaffFooter(page,{scroll=false}={}){
  const footer=await page.locator('.modal > .staff-sheet-footer').evaluate(node=>{
    const body=node.previousElementSibling,before=node.getBoundingClientRect();
    const original=body.scrollTop;
    body.scrollTop=body.scrollHeight;
    const result={
      fixed:before.top===node.getBoundingClientRect().top,
      adjacent:body.getBoundingClientRect().bottom===before.top,
      scrollable:body.scrollTop>0,
      buttons:[...node.querySelectorAll('button')].map(button=>{
        const bounds=button.getBoundingClientRect();
        return {width:bounds.width,height:bounds.height,associated:button.type!=='submit'||button.form?.parentElement===body};
      }),
    };
    body.scrollTop=original;
    return result;
  });
  assert.ok(footer.fixed&&footer.adjacent);
  if(scroll)assert.ok(footer.scrollable,'Form must scroll independently of its buttons');
  assert.ok(footer.buttons.every(button=>button.height>=44&&button.associated));
  if(footer.buttons.length>1)assert.equal(footer.buttons[0].width,footer.buttons[1].width);
}
let browser;
try{
 browser=await chromium.launch({headless:true,executablePath:process.env.ADM_TEST_CHROMIUM||undefined});
 const cases=[
   ...[{width:320,height:640},{width:360,height:640},{width:360,height:740},{width:384,height:800},{width:393,height:820},{width:412,height:850},{width:1280,height:800}].map(viewport=>({viewport,lang:'tr'})),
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
  if([320,393].includes(viewport.width)){
    const narrow=viewport.width===320;
    const inset=narrow?9:15;
    assert.deepEqual(first['.app-header'][0],[0,0,viewport.width,narrow?70:80]);
    assert.deepEqual(first['.staff-heading'][0],[inset,narrow?81:95,viewport.width-2*inset,45]);
    assert.deepEqual(first['.staff-period'][0],[inset,narrow?138:152,viewport.width-2*inset,52]);
    assert.deepEqual(first['.staff-page > .staff-stats'][0],[inset,narrow?200:214,viewport.width-2*inset,66]);
    const navHeight=narrow?69:73;
    assert.deepEqual(first['.bottom-nav'][0],[0,viewport.height-navHeight,viewport.width,navHeight]);
    assert.equal(first['.nav-item'][0][3],narrow?51:55);
  }
  const periodGeometry=()=>page.locator('.staff-period-nav').evaluate(n=>Array.from(n.querySelectorAll('.icon-button,.staff-period-center,.staff-period-center svg'),c=>{
    const r=c.getBoundingClientRect();return [r.x,r.y,r.width,r.height].map(v=>Math.round(v*10)/10);
  }));
  const calendarPeriod=await periodGeometry();
  const assertEqualTracks=async()=>{
    const result=await page.locator('.nav-item').evaluateAll(nodes=>nodes.map(n=>{const r=n.getBoundingClientRect();return {width:r.width,height:r.height,top:r.top};}));
    assert.equal(result.length,3);
    for(const slot of result){assert.ok(Math.abs(slot.width-result[0].width)<.1,'Three equal nav widths');assert.equal(slot.height,result[0].height);assert.equal(slot.top,result[0].top);}
    const tiles=await page.locator('.staff-page > .staff-stats > .staff-stat').evaluateAll(nodes=>nodes.map(n=>{const r=n.getBoundingClientRect();return {w:r.width,h:r.height,y:r.y};}));
    assert.ok(Math.abs(tiles[0].w-tiles[1].w)<.1,'Two equal summary widths');
    assert.equal(tiles[0].h,tiles[1].h);assert.equal(tiles[0].y,tiles[1].y);
  };
  await assertEqualTracks();
  for(const tab of ['weekly','monthly','calendar','monthly','weekly','calendar']){
    await page.locator('[data-tab="'+tab+'"]').click();
    assert.deepEqual(await geometry(),first,JSON.stringify({viewport,lang,tab}));
    assert.equal(await page.locator('.nav-item[aria-current="page"]').count(),1);
    await assertEqualTracks();
    assert.deepEqual(await periodGeometry(),calendarPeriod,'Period arrows and icon slots align across calendar, weekly and monthly');
    if(['weekly','monthly'].includes(tab))assert.ok(await page.locator('.staff-project').count()>0);
    const clipping=await page.locator('.staff-page > .staff-stats strong').evaluateAll(nodes=>nodes.map(n=>({text:n.textContent,scroll:n.scrollWidth,width:n.clientWidth})).filter(n=>n.scroll>n.width+1));
    assert.deepEqual(clipping,[],'Summary numeric text must fit its slot');
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'No horizontal document overflow');
  }
  if(lang==='tr'&&viewport.width===384){
    for(const tab of ['calendar','weekly','monthly']){
      await page.locator('[data-tab="'+tab+'"]').click();
      await capturePortal(page,'portal-'+tab+'.png');
    }
    await page.locator('[data-tab="calendar"]').click();
  }
  await page.locator('[data-tab="monthly"]').click();
  assert.equal(await page.locator('[data-report-week]').count(),6);
  await page.locator('[data-report-week="2026-08-10"]').click();
  await page.locator('[data-week-day="2026-08-13"]').waitFor();
  assert.ok(await page.locator('[data-week-day="2026-08-13"]').evaluate(day=>
    Boolean(day.closest('.staff-period-list').compareDocumentPosition(document.querySelector('.staff-project'))&Node.DOCUMENT_POSITION_FOLLOWING)),
    'Weekly days precede project cards');
  assert.equal(await page.locator('[data-week-day]').count(),7);
  if(lang==='tr'){
    const totals=page.locator('.staff-page > .staff-stats strong');
    assert.equal(await totals.first().textContent(),'8 sa','Weekly total excludes the pending portal submission');
    assert.match(await totals.last().textContent(),/128,00/,'Weekly earnings use the APK hours');
  }
  await page.locator('[data-week-day="2026-08-13"]').click();
  assert.equal(await page.locator('.modal .staff-day-project h2').textContent(),'Groningen Kruidvat');
  await page.keyboard.press('Escape');
  await page.locator('[data-tab="calendar"]').click();
  const days=await page.locator('.calendar-day').count();
  assert.equal(days,31,'Six-row August calendar');
  // Larger touch targets may require vertical scroll on small phones, not a smaller font.
  const daySizes=await page.locator('.calendar-day').evaluateAll(nodes=>nodes.map(n=>n.getBoundingClientRect().height));
  assert.ok(daySizes.every(h=>h===daySizes[0]&&h>=48),'Calendar cells have equal, larger touch targets');
  const navBefore=await page.locator('.bottom-nav').boundingBox();
  // Exercise the actual scrolling container, even if the browser regards the clipped
  // grid item as already visible through an ancestor. Measure the viewport as well.
  const dayVisible=await page.locator('.calendar-day').last().evaluate(n=>{
    const pane=document.querySelector('.staff-page');
    const before=n.getBoundingClientRect(),p=pane.getBoundingClientRect();
    if(before.bottom>p.bottom||before.top<p.top){
      pane.scrollTop+=before.top-p.top-(pane.clientHeight-before.height)/2;
    }
    const r=n.getBoundingClientRect(),after=pane.getBoundingClientRect(),nav=document.querySelector('.bottom-nav').getBoundingClientRect();
    return {visible:r.top>=Math.max(0,after.top)-1&&r.bottom<=Math.min(innerHeight,after.bottom,nav.top)+1,
      day:[r.top,r.bottom],pane:[after.top,after.bottom],nav:nav.top,scroll:pane.scrollTop,
      scrollHeight:pane.scrollHeight,clientHeight:pane.clientHeight};
  });
  assert.ok(dayVisible.visible,'Last calendar day is reachable via internal scroll: '+JSON.stringify({viewport,lang,...dayVisible}));
  await page.locator('.calendar-day').last().click();
  assert.equal(await page.locator('.modal').count(),1,'Last day opens its detail sheet after scrolling');
  await page.keyboard.press('Escape');
  await page.locator('.staff-page').evaluate(n=>n.scrollTop=0);
  assert.deepEqual(await page.locator('.bottom-nav').boundingBox(),navBefore,'Bottom nav stays fixed');
  assert.equal(await page.locator('[data-tab="hours"]').count(),0);
  const cells=await page.locator('.calendar-day:has(.calendar-hours:not(:empty))').evaluateAll(nodes=>nodes.map(n=>{
    const d=n.querySelector('.calendar-date-number').getBoundingClientRect(),h=n.querySelector('.calendar-hours').getBoundingClientRect(),r=n.getBoundingClientRect();
    return {separate:d.bottom<=h.top+.1,fit:h.bottom<=r.bottom&&h.left>=r.left-.1&&h.right<=r.right+.1};
  }));
  assert.ok(cells.length>0&&cells.every(c=>c.separate&&c.fit),'Date and hours must not overlap');
  assert.equal(await page.locator('[data-date="2026-08-12"] .calendar-hours').textContent(),'8h');
  assert.equal(await page.locator('[data-date="2026-08-13"] .calendar-hours').textContent(),'');
  await page.locator('[data-date="2026-08-13"]').click();
  assert.equal(await page.locator('.modal .staff-day-project h2').textContent(),'Groningen Kruidvat');
  await checkStaffSheet(page,viewport);
  const dayActionSizes=await page.locator('.modal .staff-day-paired button').evaluateAll(buttons=>
    buttons.map(button=>{const r=button.getBoundingClientRect();return [r.width,r.height,r.y];}));
  assert.equal(dayActionSizes.length,2);
  assert.ok(Math.abs(dayActionSizes[0][0]-dayActionSizes[1][0])<0.1);
  assert.equal(dayActionSizes[0][2],dayActionSizes[1][2]);
  assert.ok(dayActionSizes.every(([,height])=>height>=44));
  assert.deepEqual(await page.locator('.staff-day-receipt-list li').evaluateAll(rows=>rows.map(r=>r.dataset.receiptId)),['receipt-day']);
  if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-day-detail.png');
  await page.locator('.modal .staff-work .entry-actions button').last().click();
  await checkStaffSheet(page,viewport);
  await checkStaffFooter(page);
  assert.ok(await page.locator('.modal-heading p').isVisible());
  assert.ok(await page.locator('.modal .notice.amber').isVisible());
  if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-delete-confirm.png');
  await page.locator('.modal-actions button').first().click();
  await page.locator('.modal .staff-day-project').waitFor();
  if(lang==='tr')assert.equal(await page.locator('.modal .staff-work .status').textContent(),'Onay bekliyor');
  assert.equal(await page.locator('.modal .staff-sign-trigger').count(),1);
  assert.ok(await page.locator('.modal .staff-sign-coverage').count()>0);
  if(lang==='tr'&&[320,393].includes(viewport.width)){
    await page.locator('.modal .staff-work .entry-actions button').first().click();
    await checkStaffFooter(page);
    assert.equal(await page.locator('.modal h2').textContent(),'Çalışmayı düzenle');
    assert.equal(await page.locator('.modal-heading p').textContent(),'13 Ağustos Perşembe');
    assert.equal(await page.locator('.modal [name="projectId"]').inputValue(),'one');
    assert.equal(await page.locator('.modal [name="start"]').inputValue(),'07:00');
    await capturePortal(page,`portal-work-edit-${viewport.width}.png`);
    await page.locator('.modal-actions button[type="button"]').click();
    await page.locator('.modal .staff-day-project').waitFor();
  }
  await page.locator('.modal .staff-day-work-button').click();
  await checkStaffSheet(page,viewport);
  await checkStaffFooter(page,{scroll:viewport.width===320});
  if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-work-form.png');
  const select=page.locator('.modal select[name="projectId"]');
  assert.equal(await select.inputValue(),'','New work must not inherit previous project');
  const customer=page.locator('.modal select[name="customer"]');
  assert.equal(await customer.inputValue(),'');
  assert.equal(await select.isDisabled(),true);
  if(lang==='tr')assert.equal(await select.locator('option').textContent(),'Önce müşteri seç');
  assert.equal(await page.locator('.modal input[name="workDate"]').count(),0);
  assert.equal(await page.locator('.modal input[name="start"]').inputValue(),'06:30');
  assert.equal(await page.locator('.modal input[name="end"]').inputValue(),'16:00');
  assert.equal(await page.locator('.modal select[name="breakMinutes"]').inputValue(),'50');
  await page.locator('.modal select[name="breakMinutes"]').selectOption('60');
  await customer.selectOption('Synthetic customer');
  assert.deepEqual(await select.locator('option').allTextContents().then(x=>x.slice(1)),['Groningen Kruidvat']);
  await select.selectOption('one');
  const requiredText=await page.locator('.staff-project-policy').textContent();
  await customer.selectOption('Synthetic optional customer');
  assert.deepEqual(await select.locator('option').allTextContents().then(x=>x.slice(1)),['Antwerpen IPXL']);
  await select.selectOption('two');
  assert.notEqual(await page.locator('.staff-project-policy').textContent(),requiredText);
  await page.locator('.modal-actions button[type="button"]').click();
  await page.locator('.modal .staff-day-project').waitFor();
  await page.keyboard.press('Escape');
  assert.equal(await page.locator('.staff-calendar-quick,.calendar-controls').count(),0);
  assert.equal(await page.locator('.calendar-week-row.current-week').getAttribute('data-week'),'2026-08-10');
  assert.equal(await page.locator('.staff-week-project').count(),1);
  await page.locator('[data-calendar-project="one"]').click();
  assert.equal(await page.locator('.modal [data-project-work-day="2026-08-13"]').count(),1);
  assert.equal(await page.locator('.modal [data-project-work-day]').count(),2);
  await page.keyboard.press('Escape');
  await page.locator('[data-date="2026-08-17"]').click();
  assert.equal(await page.locator('.calendar-week-row.current-week').getAttribute('data-week'),'2026-08-10');
  assert.equal(await page.locator('.today-mark').getAttribute('data-date'),'2026-08-13');
  await page.keyboard.press('Escape');
  await page.locator('[data-date="2026-08-06"]').click();
  await checkStaffSheet(page,viewport);
  const leave=page.locator('.staff-day-leave');
  assert.equal(await leave.count(),1);
  assert.equal(await leave.getAttribute('data-leave-id'),'leave-rejected');
  assert.equal(await leave.locator('.staff-leave-decision-note p').textContent(),'Synthetic manager decline');
  assert.match(await leave.locator('.status').getAttribute('class'),/\bdanger\b/);
  assert.equal(await page.locator('.staff-day-work-button').isEnabled(),true,'Declined leave does not block work');
  if(lang==='tr'&&[320,393].includes(viewport.width)){
    if(viewport.width===393)await capturePortal(page,'portal-leave-decision.png');
    await leave.locator('.staff-day-paired button').first().click();
    await checkStaffSheet(page,viewport);
    await checkStaffFooter(page);
    assert.equal(await page.locator('.modal h2').textContent(),'İzni düzenle');
    assert.equal(await page.locator('.modal [name="start"]').inputValue(),'2026-08-06');
    assert.equal(await page.locator('.modal [name="note"]').inputValue(),'Synthetic employee note');
    await capturePortal(page,`portal-leave-edit-${viewport.width}.png`);
    await page.locator('.staff-sheet-footer button').first().click();
    await leave.waitFor();
    await page.getByRole('button',{name:'İzin talebi',exact:true}).click();
    await checkStaffFooter(page);
    assert.equal(await page.locator('.modal h2').textContent(),'İzin talebi');
    assert.equal(await page.locator('.modal [name="end"]').inputValue(),'2026-08-06');
    await capturePortal(page,`portal-leave-create-${viewport.width}.png`);
    await page.locator('.staff-sheet-footer button').first().click();
    await leave.waitFor();
  }
  await page.keyboard.press('Escape');
  await page.locator('[data-date="2026-08-07"]').click();
  assert.equal(await leave.getAttribute('data-leave-id'),'leave-approved');
  assert.equal(await leave.locator('.staff-leave-decision-note p').textContent(),'Synthetic manager approval');
  assert.equal(await page.locator('.staff-day-work-button').isDisabled(),true,'Approved leave still blocks work');
  await page.keyboard.press('Escape');
  await page.locator('[data-date="2026-08-13"]').click();
  await page.locator('.modal .staff-day-receipt-button').click();
  await checkStaffSheet(page,viewport);
  if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-receipts.png');
  const receiptRows=page.locator('.modal .staff-receipt-row');
  assert.deepEqual(await receiptRows.evaluateAll(rows=>rows.map(row=>row.dataset.receiptId)),['receipt-day']);
  assert.equal(await receiptRows.locator('button').count(),1,'Approved receipt can be viewed but not edited or deleted');
  assert.ok(await receiptRows.locator('button').evaluate(n=>n.getBoundingClientRect().height>=44));
  const receiptImage=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aLuoAAAAASUVORK5CYII=','base64');
  await page.route('**/api/receipts/receipt-day/image?original=1',route=>route.fulfill({contentType:'image/png',body:receiptImage}));
  await receiptRows.locator('button').click();
  assert.match(await page.locator('.modal .receipt-preview').getAttribute('src'),/receipt-day\/image\?original=1$/);
  assert.equal(await page.locator('.modal input').count(),0,'Preview is read-only');
  if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-receipt-preview.png');
  await page.locator('.staff-sheet-footer button').click();
  await page.locator('.modal .staff-day-receipt-add').click();
  assert.equal(await page.locator('.modal .staff-day-receipt-add').getAttribute('aria-expanded'),'true');
  await page.route('**/api/receipts/new-receipt/image',route=>route.fulfill({contentType:'image/png',body:receiptImage}));
  await page.route('**/api/receipts',async route=>{
    if(route.request().method()==='POST'){
      assert.ok(route.request().postDataJSON().imageBase64,'Receipt image uploaded');
      return route.fulfill({json:{receipt:{id:'new-receipt',workerId:'fixture',amount:12.50,receiptDate:'',status:'draft',revision:1}}});
    }
    return route.fulfill({json:{receipts:fixtureReceipts}});
  });
  const [chooser]=await Promise.all([page.waitForEvent('filechooser'),page.locator('.modal .upload-actions button').last().click()]);
  await chooser.setFiles({name:'test.png',mimeType:'image/png',buffer:receiptImage});
  await page.locator('.modal input[name="receiptDate"]').waitFor();
  assert.equal(await page.locator('.modal input[name="receiptDate"]').inputValue(),'2026-08-13','Selected day pre-fills receipt date when OCR has no date');
  assert.equal(await page.locator('.modal .notice.amber').count(),1,'The selected day must not be presented as an OCR date');
  assert.deepEqual(await page.locator('.modal .form-grid [name]').evaluateAll(nodes=>nodes.map(node=>node.name)),
    ['projectId','amount','category','receiptDate']);
  const disclosure=page.locator('.modal .receipt-photo-disclosure');
  assert.equal(await disclosure.locator('img').isVisible(),false);
  await disclosure.locator('summary').click();
  await disclosure.locator('img').waitFor({state:'visible'});
  assert.match(await disclosure.locator('img').getAttribute('src'),/new-receipt\/image$/);
  await disclosure.locator('summary').click();
  if(lang==='tr'&&viewport.width===393){
    assert.equal(await page.locator('.modal h2').textContent(),'Fiş ekle');
    await capturePortal(page,'portal-receipt-create.png');
  }
  await page.locator('.modal-actions .button.danger').click();
  await checkStaffSheet(page,viewport);
  await page.locator('.modal-actions .button').first().click();
  await page.locator('.modal .staff-day-receipt-add').waitFor();
  await page.unroute('**/api/receipts');
  await page.keyboard.press('Escape');
  await page.locator('[data-tab="calendar"]').click();
  await page.locator('[data-tab="weekly"]').click();
  const project=page.locator('.staff-project').first();
  const signPeriod=async(day)=>{
    await project.locator('.staff-sign-trigger').click();
    const picker=page.locator('.modal');
    await checkStaffFooter(page);
    assert.equal(await picker.locator('.staff-sheet-footer button').count(),2);
    await picker.locator('[name=signatureStart]').fill(day);
    await picker.locator('[name=signatureEnd]').fill(day);
    const summary=picker.locator('.staff-sign-range-summary');
    assert.equal(await summary.locator('.staff-sign-range-row').count(),2,'One selected shift and its total');
    assert.match(await summary.textContent(),/07:00/);
    if(lang==='tr'&&[320,393].includes(viewport.width)&&posted.length===0)await capturePortal(page,`portal-signature-range-${viewport.width}.png`);
    await picker.locator('.staff-sign-preview-button').click();
    await page.locator('.client-sign-preview').waitFor();
    await checkStaffSheet(page,viewport);
    await checkStaffFooter(page);
    if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-signature.png');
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
  const requiredMonthly=page.locator('.staff-project').filter({hasText:'Groningen Kruidvat'});
  const optionalMonthly=page.locator('.staff-project').filter({hasText:'Antwerpen IPXL'});
  assert.equal(await requiredMonthly.count(),1,'Required project exists in monthly view');
  assert.equal(await optionalMonthly.count(),1,'Optional project exists in monthly view');
  assert.equal(await requiredMonthly.locator('.staff-sign-trigger').count(),1,'Required project is signable from monthly view');
  assert.equal(await optionalMonthly.locator('.staff-sign-trigger').count(),0,'Optional project does not request signature');
  await requiredMonthly.locator('.staff-sign-trigger').click();
  assert.equal(await page.locator('.modal [name=signatureStart]').count(),1,'Monthly signing opens the period picker');
  await page.keyboard.press('Escape');
  await page.locator('[data-tab="calendar"]').click();
  await page.locator('[data-date="2026-08-13"]').click();
  assert.ok(await page.locator('.modal .staff-sign-trigger').count()>=1,'Signing accessible from calendar day');
  await page.keyboard.press('Escape');
  await page.locator('.profile-button').click();
  await checkStaffSheet(page,viewport);
  const detail=key=>page.locator(`[data-profile-field="${key}"] strong`);
  assert.match(await detail('rate').textContent(),/16/);
  assert.equal(await detail('shift').textContent(),'06:30 – 16:00');
  assert.equal(await detail('customers').textContent(),'Synthetic customer, Synthetic optional customer');
  assert.ok(await detail('customers').evaluate(n=>n.scrollWidth<=n.clientWidth));
  assert.notEqual(await detail('timewax').textContent(),'profileUnavailable','Access status is translated');
  if(lang==='tr'&&viewport.width===393){
    await page.waitForFunction(()=>!document.querySelector('#notifications .toast'));
    await capturePortal(page,'portal-profile.png');
  }
  await page.keyboard.press('Escape');
  if(lang==='tr'&&viewport.width===393){
    const locked={...fixtureRows[1],status:'imported'};
    await page.route('**/api/worker-report',route=>route.fulfill({json:{rateCents:1600,records:[locked]}}));
    await page.route('**/api/entries',route=>route.fulfill({json:{entries:[{...locked,id:'b',revision:3}]}}));
    const requests=[];
    await page.route('**/api/correction-requests',route=>{
      if(route.request().method()==='POST'){
        const request={...route.request().postDataJSON(),targetRevision:3,state:'pending'};
        requests.push(request);
        return route.fulfill({json:{request}});
      }
      return route.fulfill({json:{requests}});
    });
    await page.locator('.header-actions .icon-button').first().click();
    await page.locator('[data-date="2026-08-13"]').click();
    await page.getByRole('button',{name:'Düzeltme talebi',exact:true}).click();
    await checkStaffSheet(page,viewport);
    await checkStaffFooter(page);
    assert.ok(await page.locator('.modal .notice.amber').isVisible());
    assert.equal(await page.locator('.modal-heading p').textContent(),'13 Ağustos Perşembe');
    await capturePortal(page,'portal-correction-request.png');
    await page.locator('.modal textarea[name="reason"]').fill('Synthetic correction explanation');
    await page.locator('.modal button[type="submit"]').click();
    await page.getByText('Talep bekliyor',{exact:true}).waitFor();
    assert.deepEqual(requests[0],{targetType:'work',targetId:'b',revision:3,action:'edit',
      reason:'Synthetic correction explanation',targetRevision:3,state:'pending'});
    await page.keyboard.press('Escape');
    let withdrawn=false;
    const currentWork=()=>({...fixtureRows[1],status:withdrawn?'cancelled':'submitted'});
    await page.route('**/api/worker-report',route=>route.fulfill({json:{rateCents:1600,records:[currentWork()]}}));
    await page.route('**/api/entries',route=>route.fulfill({json:{entries:[{...currentWork(),id:'b',revision:withdrawn?5:4}]}}));
    await page.route('**/api/entries/b',async route=>{
      assert.equal(route.request().method(),'DELETE');
      assert.deepEqual(route.request().postDataJSON(),{revision:4});
      withdrawn=true;
      await route.fulfill({json:{ok:true}});
    });
    await page.locator('.header-actions .icon-button').first().click();
    await page.locator('[data-date="2026-08-13"]').click();
    await page.locator('.staff-work').getByRole('button',{name:'Kaydı geri çek'}).click();
    await page.locator('.staff-sheet-footer .danger').click();
    await page.locator('.staff-day-work-button').waitFor();
    assert.equal(withdrawn,true);
    assert.equal(await page.locator('.modal .staff-work .status').textContent(),'İptal edildi');
    assert.equal(await page.locator('.modal .staff-work button,.modal .staff-sign-trigger').count(),0);
    await page.keyboard.press('Escape');
  }
  assert.deepEqual(errors,[]);
  console.log('PASS geometry, controls, six-row calendar, receipts and separate signature periods',viewport,lang);
  await page.close();
 }
 // Test authorized view separately so the existing three-tab design assertions remain intact.
 for(const {viewport,lang} of [{viewport:{width:320,height:640},lang:'tr'},{viewport:{width:393,height:820},lang:'tr'},
   {viewport:{width:360,height:740},lang:'nl'},{viewport:{width:1280,height:800},lang:'en'}]){
   const page=await browser.newPage({viewport,extraHTTPHeaders:{'x-test-language':lang},locale:lang,timezoneId:'Europe/Brussels'});
   let permitted=true;const errors=[],requests=[];
   page.on('pageerror',e=>errors.push(e.message));
   await page.route('**/api/me',route=>route.fulfill({json:{user:{id:'fixture',name:'Test Worker',role:'employee',preferredLanguage:lang},settings:{timewaxAvailable:permitted}}}));
   await page.route('**/api/timewax?*',route=>{
     const q=new URL(route.request().url()).searchParams;
     requests.push(route.request().method());
     return permitted?route.fulfill({json:{source:'Timewax',start:q.get('start'),end:q.get('end'),
       fetchedAt:'2026-08-13T10:00:00Z',
       events:q.get('start')==='2026-08-10'?[{title:'Synthetic Timewax plan',startDate:'2026-08-13',endDate:'2026-08-13',endAtDate:'2026-08-13',startTime:'07:00',endTime:'15:45',allDay:false},{title:'Synthetic second plan',startDate:'2026-08-13',endDate:'2026-08-13',endAtDate:'2026-08-13',allDay:true}]:[]}}):
       route.fulfill({status:403,json:{detail:'Access revoked'}});
   });
   await page.clock.setFixedTime(new Date('2026-08-13T12:00:00Z'));
   await page.goto('http://127.0.0.1:'+server.address().port);
   await page.locator('[data-tw-date="2026-08-13"]').waitFor();
   assert.equal(await page.locator('[data-tw-date]').count(),7);
   assert.equal(await page.locator('[data-tw-date="2026-08-10"]').count(),1);
   if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-timewax.png');
   assert.deepEqual(await page.locator('.nav-item').evaluateAll(ns=>ns.map(n=>n.dataset.tab)),['timewax','calendar','weekly','monthly']);
   assert.equal(await page.locator('.nav-item[aria-current="page"]').getAttribute('data-tab'),'timewax');
   await page.locator('.profile-button').click();
   const timewaxStatus=page.locator('[data-profile-field="timewax"] strong');
   const enabledStatus=await timewaxStatus.textContent();
   assert.notEqual(enabledStatus,'profileAvailable');
   await page.keyboard.press('Escape');
   const geometry=()=>page.locator('.nav-item').evaluateAll(ns=>ns.map(n=>{const r=n.getBoundingClientRect();return [r.x,r.y,r.width,r.height];}));
   const first=await geometry();
   for(const rect of first){assert.ok(Math.abs(rect[2]-first[0][2])<.1);assert.equal(rect[1],first[0][1]);assert.equal(rect[3],first[0][3]);}
   await page.locator('[data-tw-date="2026-08-13"]').click();
   await checkStaffSheet(page,viewport);
   await checkStaffFooter(page);
   assert.deepEqual(await page.locator('.modal .timewax-event h3').allTextContents(),['Synthetic Timewax plan','Synthetic second plan']);
   assert.equal(await page.locator('.modal .timewax-event').first().locator('.staff-profile-detail').count(),3,'Timed plan includes its source time');
   assert.equal(await page.locator('.modal .timewax-event').last().locator('.staff-profile-detail').count(),2,'Date-only plan does not invent a time');
   assert.doesNotMatch(await page.locator('.modal .modal-body').textContent(),/\[object HTMLElement\]/);
   assert.equal(await page.locator('.modal input,.modal textarea,.modal select,.modal .staff-sign-trigger').count(),0);
   if(lang==='tr')await capturePortal(page,`portal-timewax-day-${viewport.width}.png`);
   await page.locator('.modal .staff-sheet-footer button').click();
   await page.locator('.staff-period-nav .icon-button').last().click();
   await page.locator('[data-tw-date="2026-08-17"]').waitFor();
   assert.equal(await page.locator('.timewax-event').count(),0);
   await page.locator('[data-tw-date="2026-08-17"]').click();
   assert.equal(await page.locator('.modal .timewax-event').count(),0);
   assert.equal(await page.locator('.modal .modal-body p').count(),1);
   await page.keyboard.press('Escape');
   for(const tab of ['calendar','weekly','monthly','timewax']){
     await page.locator('[data-tab="'+tab+'"]').click();
     assert.deepEqual(await geometry(),first);
   }
   await page.locator('[data-tab="calendar"]').click();
   assert.equal(await page.locator('[data-date="2026-08-13"]').count(),1,'Independent ADM month');
   await page.locator('[data-tab="timewax"]').click();
   await page.locator('[data-tw-date="2026-08-17"]').waitFor();
   permitted=false;
   await page.locator('.header-actions .icon-button').first().click();
   await page.locator('[data-tab="timewax"]').waitFor({state:'detached'});
   assert.equal(await page.locator('.nav-item').count(),3);
   assert.equal(await page.locator('.nav-item[aria-current="page"]').getAttribute('data-tab'),'calendar');
   await page.locator('.profile-button').click();
   assert.notEqual(await timewaxStatus.textContent(),enabledStatus,'Profile follows revoked Timewax access');
   await page.keyboard.press('Escape');
   assert.ok(requests.length>0&&requests.every(method=>method==='GET'));
   assert.deepEqual(errors,[]);
   console.log('PASS Timewax isolation, read-only day, four equal tabs, revocation',viewport,lang);
   await page.close();
 }
 // Explicit observation discovery: same approved tabs, separate endpoint,
 // retained and unknown statuses, no fallback to authoritative legacy data.
 for(const {viewport,lang} of [{viewport:{width:320,height:640},lang:'tr'},{viewport:{width:393,height:820},lang:'tr'},
   {viewport:{width:1280,height:800},lang:'en'},{viewport:{width:360,height:740},lang:'nl'}]){
   const page=await browser.newPage({viewport,extraHTTPHeaders:{'x-test-language':lang},locale:lang,timezoneId:'Europe/Brussels'});
   let permitted=true,broken=false;const errors=[],requests=[];
   page.on('pageerror',e=>errors.push(e.message));
   await page.route('**/api/me',route=>route.fulfill({json:{user:{id:'fixture',name:'Test Worker',role:'employee',preferredLanguage:lang},settings:{timewaxAvailable:permitted,timewaxObservationAvailable:permitted}}}));
   await page.route('**/api/timewax?*',route=>{requests.push('legacy');return route.fulfill({status:500,json:{detail:'Unexpected fallback'}});});
   await page.route('**/api/timewax-observation?*',route=>{
     requests.push(route.request().method());
     const q=new URL(route.request().url()).searchParams,first=q.get('start'),last=q.get('end');
     if(!permitted)return route.fulfill({status:403,json:{detail:'Access revoked'}});
     const covered=first==='2026-08-10',seen='2026-08-13T11:55:00.000Z',old='2026-08-13T10:00:00.000Z';
     const days=Array.from({length:7},(_,i)=>({date:new Date(Date.parse(first+'T00:00:00Z')+i*86400000).toISOString().slice(0,10),
       status:covered&&i<6?(i===4?'stale':'partial'):'unknown',lastObservedAt:covered&&i<6?(i===4?old:seen):null}));
     const events=covered?[{date:'2026-08-13',code:'E123456',title:'Synthetic observed site',lastSeenAt:seen,notSeenInLatest:false,stale:false},
       {date:'2026-08-13',code:null,title:'Synthetic retained service',lastSeenAt:old,notSeenInLatest:true,stale:true}]:[];
     return route.fulfill({json:{source:'Timewax',mode:'browser-observation',complete:broken,start:first,end:last,
       fetchedAt:covered?seen:null,days,events}});
   });
   await page.clock.setFixedTime(new Date('2026-08-13T12:00:00Z'));
   await page.goto('http://127.0.0.1:'+server.address().port);
   const day=page.locator('[data-tw-date="2026-08-13"]');
   await day.waitFor();
   assert.deepEqual(await page.locator('.nav-item').evaluateAll(ns=>ns.map(n=>n.dataset.tab)),['timewax','calendar','weekly','monthly']);
   assert.equal(await day.getAttribute('data-tw-coverage'),'partial');
   assert.equal(await page.locator('[data-tw-date="2026-08-14"]').getAttribute('data-tw-coverage'),'stale');
   assert.equal(await page.locator('[data-tw-date="2026-08-16"]').getAttribute('data-tw-coverage'),'unknown');
   assert.match(await day.textContent(),/E123456/);
   if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-timewax-observation.png');
   await day.click();await checkStaffSheet(page,viewport);await checkStaffFooter(page);
   assert.equal(await page.locator('.modal .timewax-event').count(),2);
   assert.equal(await page.locator('.modal [data-tw-event-warning]').count(),1);
   assert.equal(await page.locator('.modal .timewax-event .staff-profile-detail').count(),6);
   assert.equal(await page.locator('.modal input,.modal textarea,.modal select,.modal .staff-sign-trigger').count(),0);
   if(lang==='tr'&&viewport.width===393)await capturePortal(page,'portal-timewax-observation-day.png');
   await page.keyboard.press('Escape');
   await page.locator('[data-tw-date="2026-08-16"]').click();
   assert.equal(await page.locator('.modal [data-tw-day-status="unknown"]').count(),1);
   assert.equal(await page.locator('.modal .timewax-event').count(),0);
   await page.keyboard.press('Escape');
   await page.locator('.staff-period-nav .icon-button').last().click();
   await page.locator('[data-tw-date="2026-08-17"][data-tw-coverage="unknown"]').waitFor();
   assert.equal(await page.locator('[data-tw-coverage="unknown"]').count(),7);
   await page.locator('[data-tab="calendar"]').click();
   assert.equal(await page.locator('[data-date="2026-08-13"]').count(),1);
   broken=true;await page.locator('[data-tab="timewax"]').click();
   await page.locator('.timewax-content button').waitFor();
   assert.equal(await page.locator('[data-tw-date]').count(),0,'Invalid complete claim must fail closed');
   broken=false;permitted=false;
   await page.locator('.header-actions .icon-button').first().click();
   await page.locator('[data-tab="timewax"]').waitFor({state:'detached'});
   assert.ok(requests.length>0&&requests.every(x=>x==='GET'));
   assert.deepEqual(errors,[]);
   console.log('PASS partial Timewax coverage, retained service, no fallback or writes, revocation',viewport,lang);
   await page.close();
 }
}finally{await browser?.close();await new Promise(r=>server.close(r));}
