import test from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import vm from 'node:vm';
const staff=await readFile(new URL('../public/staff-ui.js',import.meta.url),'utf8');
const app=await readFile(new URL('../public/app.js',import.meta.url),'utf8');
function context(language='ro'){
  const ctx=vm.createContext({state:{user:{preferredLanguage:language}},navigator:{language},Intl,Date,money:n=>String(n),workMinutes:r=>r.minutes});
  vm.runInContext(staff,ctx);return ctx;
}
test('all seven employee languages include receipt and start-only controls',()=>{
  const ctx=context();
  const result=vm.runInContext('Object.entries(STAFF_COPY).map(([lang,copy])=>({lang,missing:STAFF_EXTRA_KEYS.filter(key=>!copy[key])}))',ctx);
  for(const item of result)assert.equal(item.missing.length,0,item.lang);
  assert.equal(vm.runInContext("st('receipts')",ctx),'Bonurile mele');
  assert.equal(vm.runInContext("st('saveStart')",ctx),'Salvează doar începutul');
});
test('only APK-confirmed work contributes to employee earnings',()=>{
  const ctx=context('en');
  const confirmed={end:'15:45',minutes:480,rateCents:2400,earnedCents:16000,status:'imported',kind:'werkbon'};
  ctx.rows=[confirmed,
    {end:'16:00',minutes:500,rateCents:2000,status:'submitted',kind:'site'},
    {end:'16:00',minutes:500,rateCents:2000,status:'approved',kind:'site'},
    {end:'16:00',minutes:500,rateCents:2000,status:'imported',kind:'site'},
    {end:'16:00',minutes:500,rateCents:2000,status:'rejected',kind:'site'},
    {end:null,minutes:0,rateCents:null,status:'draft',kind:'site'}];
  assert.equal(vm.runInContext('staffEarnings(rows)',ctx),'160');
  assert.equal(vm.runInContext('staffActualMinutes(rows)',ctx),480);
  ctx.rows=[{...confirmed,earnedCents:null}];
  assert.equal(vm.runInContext('staffEarnings(rows)',ctx),'—');
});
test('calendar day opens the day-scoped receipt renderer and preserves start-only saving',()=>{
  assert.match(app,/api\('\/api\/receipts'\)/);
  assert.match(app,/state\.receipts=values\[6\]/);
  assert.match(app,/if\(state\.page==='receipts'\)/);
  const calls=[];
  const ctx=context('en');
  const body={append(...nodes){calls.push(nodes.at(-1).children[0].label);}};
  ctx.showModal=(_title,render)=>render(body);
  ctx.el=(_tag,_attrs,...children)=>({children,append(){}});
  ctx.button=(label,run)=>({label,run,setAttribute(){}});
  ctx.ownDayReceipts=day=>{calls.push(day);return [];};
  vm.runInContext("staffDate = day=>day; staffDayReceipts('2026-08-13')",ctx);
  assert.deepEqual(calls,['2026-08-13','Back to day']);
  assert.match(staff,/\(\)=>staffDayReceipts\(day\)/);
  assert.match(app,/function renderReceipts\(main,day=null\)/);
  assert.match(app,/receiptDate===day/);
  assert.match(app,/chooseReceipt\(false,day\)/);
  assert.match(app,/end:startOnly\?null:end\.input\.value\|\|null/);
  assert.match(app,/dataset\.action='start-only'/);
});
