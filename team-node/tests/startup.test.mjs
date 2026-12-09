import test from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import net from 'node:net';
import {once} from 'node:events';
import {hasTestDb,testDatabase} from './helpers.mjs';

async function unusedPort() {
  const server=net.createServer();server.listen(0,'127.0.0.1');await once(server,'listening');
  const port=server.address().port;await new Promise(r=>server.close(r));return port;
}
function start(config,port,extra={}) {
  return spawn(process.execPath,['server.mjs'],{cwd:new URL('..',import.meta.url),env:{...process.env,
    ADM_DB_URL:'',DB_HOST:config.dbHost,DB_PORT:String(config.dbPort),DB_USER:config.dbUser,DB_PASSWORD:config.dbPassword,DB_NAME:config.dbName,
    ADM_PUBLIC_URL:`http://127.0.0.1:${port}`,ADM_INSECURE_LOCAL_COOKIES:'1',PORT:String(port),
    ADM_BOOTSTRAP_USERNAME:'startup_admin',ADM_BOOTSTRAP_NAME:'Synthetic Startup',ADM_BOOTSTRAP_PASSWORD:'Startup-Test-Pass-42',
    ADM_OUTBOUND_ENABLED:'0',...extra},stdio:['ignore','pipe','pipe']});
}
function ready(child) {
  return new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(new Error('Startup timeout')),15000);
    let output='';
    child.stdout.on('data',data=>{output+=data;if(output.includes('ADM Ekip hazır.')){clearTimeout(timer);resolve();}});
    child.once('exit',code=>{clearTimeout(timer);reject(new Error(`Startup exited ${code}`));});
  });
}
async function stop(child) {
  if(child.exitCode!==null)return;
  const done=once(child,'exit');child.kill('SIGTERM');await done;
}
test('real entrypoint bootstraps once, serves portal, and restart does not reset password', {skip:!hasTestDb},async t=>{
  const {db,config}=await testDatabase(t);const port=await unusedPort();
  let child=start(config,port);t.after(()=>stop(child));await ready(child);
  const health=await (await fetch(`http://127.0.0.1:${port}/health`)).json();
  assert.equal(health.status,'ok');assert.equal(health.ocrAvailable,true);assert.equal(health.whatsappConfigured,false);
  const page=await fetch('http://127.0.0.1:'+port+'/');
  assert.equal(page.status,200);const html=await page.text();assert.match(html,/ADM/);
  assert.match(html,/src="\/staff-ui\.js(?:\?[^"]*)?"/);
  assert.ok(html.indexOf('/staff-ui.js')<html.indexOf('/app.js'));
  for(const [asset,pattern] of [['app.js',/calendar:staffCalendar,weekly:staffWeekly,monthly:staffMonthly/],['staff-ui.js',/function staffCalendar\(/],['styles.css',/\.calendar-day/],['runtime-check.js',/startup-diagnostic/]]){
    const response=await fetch('http://127.0.0.1:'+port+'/'+asset);
    assert.equal(response.status,200,asset);
    assert.match(await response.text(),pattern,asset);
  }
  for (const [asset,pattern] of [['privacy.html',/Privacy policy/],['data-deletion.html',/Data deletion instructions/],['legal.css',/scroll-margin-top/]]) {
    const response=await fetch('http://127.0.0.1:'+port+'/'+asset);
    assert.equal(response.status,200,asset);
    const content=await response.text();
    assert.match(content,pattern,asset);
    if(asset.endsWith('.html')) {
      assert.match(response.headers.get('content-type'),/text\/html/);
      assert.match(content,/mailto:info@admtechnics\.be/);
      for(const lang of ['nl','en','tr'])assert.ok(content.includes('id="'+lang+'" lang="'+lang+'"'));
      assert.doesNotMatch(content,/ADM_BOOTSTRAP_PASSWORD|WHATSAPP_TOKEN/);
    }
  }
  for(const asset of ['.env','package.json','src/config.mjs']) {
    assert.equal((await fetch('http://127.0.0.1:'+port+'/'+asset)).status,404,asset);
  }
  await stop(child);
  child=start(config,port,{ADM_BOOTSTRAP_PASSWORD:'Different-Password-99'});await ready(child);
  const login=await fetch(`http://127.0.0.1:${port}/api/login`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:'startup_admin',password:'Startup-Test-Pass-42'})});
  assert.equal(login.status,200);
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM users')).n),1);
  await stop(child);
});
test('first startup refuses example bootstrap placeholder', {skip:!hasTestDb},async t=>{
  const {db,config}=await testDatabase(t);const port=await unusedPort();
  const child=start(config,port,{ADM_BOOTSTRAP_PASSWORD:'REPLACE_WITH_A_UNIQUE_LONG_PASSWORD'});t.after(()=>stop(child));
  const [code]=await once(child,'exit');assert.equal(code,1);
  assert.equal(Number((await db.one('SELECT COUNT(*) AS n FROM users')).n),0);
});


test('v4 entry CHECK upgrades without deleting saved data and can restart safely',{skip:!hasTestDb},async t=>{
  const {db}=await testDatabase(t);
  const [[version]]=await db.pool.query('SELECT VERSION() AS version');
  const drop=/mariadb/i.test(version.version)?'DROP CONSTRAINT':'DROP CHECK';
  await db.pool.query("ALTER TABLE entries "+drop+" entries_status_allowed, ADD CONSTRAINT legacy_entry_status CHECK(status IN ('draft','submitted','rejected','approved','imported'))");
  await db.execute('DELETE FROM schema_versions WHERE version>=5');
  await db.execute("INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(4,'2026-12-01T00:00:00.000Z')");
  const uid=await db.createAdmin('migration-owner','Synthetic owner','Migration-test-password-2026');
  await db.execute("INSERT INTO projects(id,code,name) VALUES('p','TEST','Test')");
  await db.execute("INSERT INTO entries(id,client_id,user_id,work_date,project_id,`start`,`end`,break_minutes,note,status,created_at,updated_at) VALUES('entry','client',?,'2026-12-01','p','07:00','15:45',45,'keep me','submitted','2026-12-01','2026-12-01')",[uid]);
  await db.init();await db.init();
  assert.equal((await db.one("SELECT note FROM entries WHERE id='entry'")).note,'keep me');
  await db.execute("UPDATE entries SET status='cancelled' WHERE id='entry'");
  assert.equal((await db.one("SELECT status FROM entries WHERE id='entry'")).status,'cancelled');
});

test('v18 workflow CHECK expands to leave decisions without modifying queued work',{skip:!hasTestDb},async t=>{
  const {db}=await testDatabase(t);
  const [[version]]=await db.pool.query('SELECT VERSION() AS version');
  const drop=/mariadb/i.test(version.version)?'DROP CONSTRAINT':'DROP CHECK';
  await db.pool.query("ALTER TABLE workflow_notifications "+drop+" workflow_event_allowed, ADD CONSTRAINT old_workflow_event CHECK(event IN ('returned','approved','cancelled'))");
  await db.execute('DELETE FROM schema_versions WHERE version>=19');
  await db.execute("INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(18,'2026-12-08T00:00:00.000Z')");
  const owner=await db.createAdmin('migration-owner','Synthetic owner','Migration-test-password-2026');
  const insert=(id,event)=>db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,'source',1,?,?,'pending','2026-12-08','2026-12-08')",
    [id.repeat(64),owner,event,'f'.repeat(64)]);
  await insert('a','approved');
  await assert.rejects(insert('b','leave_approved'));
  await db.init();await db.init();
  await insert('b','leave_approved');
  assert.deepEqual(await db.query('SELECT event,status FROM workflow_notifications ORDER BY id'),[
    {event:'approved',status:'pending'},{event:'leave_approved',status:'pending'},
  ]);
  await assert.rejects(insert('c','unknown_event'));
});

for(const [versionNumber,existingEvent,nextEvent] of [[19,'leave_approved','leave_requested'],[20,'leave_requested','received']]){
test(`named v${versionNumber} workflow CHECK adds ${nextEvent} and keeps ${existingEvent}`,{skip:!hasTestDb},async t=>{
  const {db}=await testDatabase(t);
  const [[version]]=await db.pool.query('SELECT VERSION() AS version');
  const drop=/mariadb/i.test(version.version)?'DROP CONSTRAINT':'DROP CHECK';
  await db.pool.query("ALTER TABLE workflow_notifications "+drop+" workflow_event_allowed");
  const pastEvents=versionNumber===20?",'leave_requested'":"";
  await db.pool.query("ALTER TABLE workflow_notifications ADD CONSTRAINT workflow_event_allowed CHECK(event IN ('returned','approved','cancelled','leave_approved','leave_rejected'"+pastEvents+"))");
  await db.execute('DELETE FROM schema_versions WHERE version>?',[versionNumber]);
  await db.execute("INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(?,'2026-12-08T00:00:00.000Z')",[versionNumber]);
  const owner=await db.createAdmin('migration-owner','Synthetic owner','Migration-test-password-2026');
  const insert=(id,event)=>db.execute("INSERT INTO workflow_notifications(id,user_id,entry_id,entry_revision,event,recipient_hash,status,created_at,updated_at) VALUES(?,?,'source',1,?,?,'pending','2026-12-08','2026-12-08')",
    [id.repeat(64),owner,event,'f'.repeat(64)]);
  await insert('a',existingEvent);
  await assert.rejects(insert('b',nextEvent));
  await db.init();await db.init();
  await insert('b',nextEvent);
  assert.deepEqual((await db.query('SELECT event FROM workflow_notifications ORDER BY id')).map(row=>row.event),
    [existingEvent,nextEvent]);
  await assert.rejects(insert('c','unknown_event'));
});
}


test('schema 27 receipt status check migrates without removing existing rows',{skip:!hasTestDb},async t=>{
  const {db}=await testDatabase(t);
  const [[version]]=await db.pool.query('SELECT VERSION() AS version');
  const drop=/mariadb/i.test(version.version)?'DROP CONSTRAINT':'DROP CHECK';
  await db.pool.query('ALTER TABLE receipts '+drop+" receipts_status_allowed, ADD CONSTRAINT receipts_old_status CHECK(status IN ('draft','submitted','approved','imported'))");
  await db.execute('DELETE FROM schema_versions WHERE version>=28');
  await db.execute("INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(27,'2026-12-08T00:00:00.000Z')");
  const owner=await db.createAdmin('receipt-migration-owner','Synthetic owner','Migration-test-password-2026');
  const rid='a'.repeat(32),stamp='2026-12-08T00:00:00.000Z';
  await db.execute("INSERT INTO receipts(id,user_id,ocr_text,status,filename,mime_type,created_at,updated_at) VALUES(?,?,'','draft','synthetic.jpg','image/jpeg',?,?)",[rid,owner,stamp,stamp]);
  await assert.rejects(db.execute("UPDATE receipts SET status='cancelled' WHERE id=?",[rid]));
  await db.init();await db.init();
  assert.equal((await db.one('SELECT status FROM receipts WHERE id=?',[rid])).status,'draft');
  await db.execute("UPDATE receipts SET status='cancelled' WHERE id=?",[rid]);
  assert.equal((await db.one('SELECT status FROM receipts WHERE id=?',[rid])).status,'cancelled');
  await assert.rejects(db.execute("UPDATE receipts SET status='unknown' WHERE id=?",[rid]));
});

test('schema 28 receipt correction state migrates idempotently and keeps journal entries',{skip:!hasTestDb},async t=>{
  const {db}=await testDatabase(t);
  const [[version]]=await db.pool.query('SELECT VERSION() AS version');
  const drop=/mariadb/i.test(version.version)?'DROP CONSTRAINT':'DROP CHECK';
  await db.pool.query('ALTER TABLE receipt_corrections '+drop+" receipt_correction_state_allowed, ADD CONSTRAINT receipt_correction_old_state CHECK(state IN ('prepared','completed'))");
  await db.execute('DELETE FROM schema_versions WHERE version>=29');
  await db.execute("INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(28,'2026-12-09T00:00:00.000Z')");
  const owner=await db.createAdmin('receipt-journal-owner','Synthetic owner','Migration-test-password-2026');
  const rid='b'.repeat(32),op='c'.repeat(32),stamp='2026-12-09T00:00:00.000Z';
  await db.execute("INSERT INTO receipts(id,user_id,ocr_text,status,filename,mime_type,created_at,updated_at) VALUES(?,?,'','draft','synthetic.jpg','image/jpeg',?,?)",[rid,owner,stamp,stamp]);
  await db.execute("INSERT INTO receipt_corrections VALUES(?,?,1,'edit','{}','{}','prepared',?,?,?)",[op,rid,owner,stamp,stamp]);
  await assert.rejects(db.execute("UPDATE receipt_corrections SET state='abandoned' WHERE id=?",[op]));
  await db.init();await db.init();
  assert.equal((await db.one('SELECT state FROM receipt_corrections WHERE id=?',[op])).state,'prepared');
  await db.execute("UPDATE receipt_corrections SET state='abandoned' WHERE id=?",[op]);
  assert.equal((await db.one('SELECT state FROM receipt_corrections WHERE id=?',[op])).state,'abandoned');
  await assert.rejects(db.execute("UPDATE receipt_corrections SET state='unknown' WHERE id=?",[op]));
});
