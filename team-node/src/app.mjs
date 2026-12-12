import express from 'express';
import { createHash, randomBytes } from 'node:crypto';
import path from 'node:path';
import { readFile } from 'node:fs/promises';
import { passwordHash, passwordValid, tokenHash, newId, nowIso, normalizeUsername, validUsername } from './auth.mjs';
import { parseReceipt, recognizeImage, ocrAvailable } from './ocr.mjs';
import { cancelObsolete, listReminders, reminderJson } from './reminders.mjs';
import { DEFAULT_SCOPE, effectiveReminderSchedule, listScheduleSettings, reminderScheduleView, saveReminderSchedule } from './reminder-settings.mjs';
import {clockMinutes} from './reminder-schedule.mjs';
import { registerWhatsAppWebhooks, reminderTemplate } from './whatsapp.mjs';
import {pilotPhones} from './whatsapp-scope.mjs';
import {activeCompanyWhatsApp,companyWhatsAppSenders,verifyCompanySender,selectCompanySender} from './company-whatsapp.mjs';
import {checkWhatsAppConnection} from './whatsapp-connection-check.mjs';
import {registerManagerAppLinks} from './manager-app-links.mjs';
import {listTemplateDrafts,saveTemplateDraft,templateDraftSchema} from './whatsapp-template-library.mjs';
import {effectiveWhatsAppWindow,readWhatsAppWindow,saveWhatsAppWindow,whatsappWindowSchema} from './whatsapp-window.mjs';
import {readWeeklyMissing,saveWeeklyMissing,weeklyMissingSchema} from './weekly-missing.mjs';
import {listDeliveryTestRecipients,listCompanyMessageRecipients,prepareDeliveryTest,deliverExplicitWhatsApp,recordDeliveryTest,readDeliveryTest,closeUnusedPhoneConflict} from './whatsapp-delivery-test.mjs';
import {readManagerSummaries,saveManagerSummary,managerSummarySchema,readLinkedManagerSummary} from './manager-summary.mjs';
import {readWhatsAppEventSettings,saveWhatsAppEventSettings,whatsAppEventSettingsSchema} from './whatsapp-event-settings.mjs';
import {parseCustomerWorkflows,replaceCustomerWorkflows,projectWorkflowMap} from './customer-workflows.mjs';
import {enqueueWorkflowNotification,workflowReady,workflowTemplate,workReceivedReady,workReceivedTemplate,recordWorkSubmission,recordManagerWork,managerWorkReady,managerWorkTemplate,managerMissingReady,managerMissingTemplate,leaveDecisionReady,leaveDecisionTemplate,
  weeklyMissingReady,weeklyMissingTemplate,correctionRequestReady,correctionRequestTemplate,signatureReceivedReady,signatureReceivedTemplate,
  leaveRequestReady,leaveRequestTemplate,leaveRequestRecipientReady,cancelPendingWorkNotices,managerSummariesEnabled,managerSummaryReady,managerSummaryRecipientReady,publishInvoiceReady} from './workflow-notifications.mjs';
import { registerPeopleApis } from './people.mjs';
import {customerAccess,updateCustomerAccess} from './customer-access.mjs';
import {timewaxAvailable,timewaxAccounts,updateTimewaxAccess,readTimewaxPlanning} from './timewax.mjs';
import {timewaxPilotActive,pilotSnapshot,savePilotSnapshot,pilotSaveSchema,readPilotPlanning} from './timewax-pilot.mjs';
import {READER_PREVIEW_PATH,previewOrigin,authorizePreview,inspectReaderPreview} from './timewax-reader-preview.mjs';
import {OBSERVATION_READER_PATH,observationOrigin,authorizeObservationReader,ingestReaderObservation,readReaderObservation,observationMappedIds} from './timewax-observation-reader.mjs';
import {scanBestellingMail,downloadBestellingPdf} from './bestelling-mail.mjs';
import {setBestellingPolicies,alertConfigured} from './bestelling-alerts.mjs';
import { pendingCorrection,prepareCorrection,completeCorrection,guardCorrectedSnapshot,decodeCorrection } from './work-corrections.mjs';
import {parseWorkMirror,mirrorApkWork,assertLegacyWorkProtocol} from './apk-work-mirror.mjs';
import {receiptCorrectionSchema,receiptCorrectionLookup,prepareReceiptCorrection,completeReceiptCorrection,pendingReceiptCorrection,abandonReceiptCorrection,readReceiptCorrection} from './receipt-corrections.mjs';
import {receiptReconciliation} from './receipt-reconciliation.mjs';
import {staffCorrectionSchemas,listStaffCorrections,pendingStaffCorrection,requestStaffCorrection,decideStaffCorrection} from './staff-corrections.mjs';
import { checkWorkOverlap, validateReviewWork } from './entry-review.mjs';
import { activeRequest, listRequests, mapRequest, cancelRequest } from './whatsapp-work.mjs';
import {parseWorkerDefaults,publishWorkerDefaults,readWorkerDefaults} from './worker-defaults.mjs';
import { fail, body, schemas, validDate, minute, requirePhone, requireDays, nonBlank, amountCents, boolQuery, todayAmsterdam, userJson, automaticImport,entryJson, receiptJson, allowedProject, employeeProjectAllowed, owned, assign, mapRows } from './api-support.mjs';

const MUTATIONS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
const DUMMY_HASH = 'scrypt$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=';

function sessionCookie(req) {
  const cookies = String(req.headers.cookie || '').split(';');
  for (const raw of cookies) {
    const pair = raw.trim();
    if (pair.startsWith('adm_session=')) {
      try { return decodeURIComponent(pair.slice(12)); } catch { return ''; }
    }
  }
  return '';
}
function sessionToken(req) {
  const header = req.headers.authorization;
  if (header !== undefined) {
    if (typeof header !== 'string' || !/^Bearer [A-Za-z0-9_-]+$/.test(header)) fail(401, 'Lütfen giriş yapın.');
    return header.slice(7);
  }
  return sessionCookie(req);
}

export function createApp({ db, config = db.config, recognize = recognizeImage, assistantSender, bestellingFetch=globalThis.fetch, timewaxFetch=globalThis.fetch,whatsappCheckFetch=globalThis.fetch,whatsappTestFetch=globalThis.fetch }) {
  const app = express();
  app.disable('x-powered-by');
  // Only trust explicitly configured proxy hops/ranges. Never trust arbitrary X-Forwarded-For.
  if (config.trustProxy !== undefined && config.trustProxy !== false) app.set('trust proxy', config.trustProxy);
  app.locals.db = db; app.locals.config = config;

  const whatsappReady = () => typeof config.whatsappReady === 'function' ? config.whatsappReady() : !!config.whatsappReady;
  app.use((req, res, next) => {
    res.set({ 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'same-origin', 'X-Frame-Options': 'DENY', 'Content-Security-Policy': "default-src 'self'; img-src 'self' data: blob:; style-src 'self'; script-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'" });
    if (req.path.startsWith('/api/') || req.path.startsWith('/webhooks/')) res.set('Cache-Control', 'no-store');
    // Only the two isolated Timewax reader routes have dedicated exact-origin
    // and token guards. All normal mutation/CSRF checks stay intact.
    if (MUTATIONS.has(req.method)&&!(req.method==='POST'&&[READER_PREVIEW_PATH,OBSERVATION_READER_PATH].includes(req.path))) {
      const origin = req.headers.origin;
      if (origin) {
        try {
          const expected = new URL(config.publicUrl || `${req.protocol}://${req.get('host')}`).origin;
          if (new URL(origin).origin !== expected || origin === 'null') fail(403, 'Bu kaynaktan işlem kabul edilmiyor.');
        } catch { return next(Object.assign(new Error('Bu kaynaktan işlem kabul edilmiyor.'), { status: 403 })); }
      }
      if (sessionCookie(req) && !/^Bearer [A-Za-z0-9_-]+$/.test(req.headers.authorization || '') && req.headers['x-requested-with'] !== 'XMLHttpRequest') return next(Object.assign(new Error('İstek doğrulanamadı. Sayfayı yenileyin.'), { status: 403 }));
    }
    next();
  });
  app.options(READER_PREVIEW_PATH,(req,res)=>{
    previewOrigin(req,res,config);
    if(req.headers['access-control-request-method']!=='POST')fail(403,'Aktarim testi yontemi gecersiz.');
    const requested=String(req.headers['access-control-request-headers']||'').toLowerCase().split(',').map(s=>s.trim()).filter(Boolean);
    if(requested.some(s=>!['authorization','content-type'].includes(s)))fail(403,'Aktarim testi basligi gecersiz.');
    res.set('Access-Control-Allow-Methods','POST').set('Access-Control-Allow-Headers','Authorization, Content-Type').status(204).end();
  });
  // Authenticate before parsing a small dedicated body. No application session.
  app.post(READER_PREVIEW_PATH,(req,res,next)=>{
    authorizePreview(req,res,config);next();
  },express.json({limit:65536,strict:true,inflate:false}),async(req,res)=>{
    const settings=authorizePreview(req,res,config);
    const result=await db.transaction(async c=>{
      await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
      return inspectReaderPreview(c,settings,req.body);
    });
    res.json(result);
  });
  app.options(OBSERVATION_READER_PATH,(req,res)=>{
    observationOrigin(req,res,config);
    if(req.headers['access-control-request-method']!=='POST')fail(403,'Gözlem kayıt yöntemi geçersiz.');
    const requested=String(req.headers['access-control-request-headers']||'').toLowerCase().split(',').map(s=>s.trim()).filter(Boolean);
    if(requested.some(s=>!['authorization','content-type'].includes(s)))fail(403,'Gözlem kayıt başlığı geçersiz.');
    res.set('Access-Control-Allow-Methods','POST').set('Access-Control-Allow-Headers','Authorization, Content-Type').status(204).end();
  });
  app.post(OBSERVATION_READER_PATH,(req,res,next)=>{
    authorizeObservationReader(req,res,config);
    if(!req.is('application/json')||Object.keys(req.query).length)fail(422,'Gözlem kaydı JSON olmalı.');
    next();
  },express.json({limit:160000,strict:true,inflate:false}),async(req,res)=>{
    const authorization=authorizeObservationReader(req,res,config);
    res.json(await ingestReaderObservation(db,authorization,req.body));
  });
  app.use(express.json({ limit: 12000000, strict: true, inflate: false, verify(req, _res, buffer) { if (req.path === '/webhooks/whatsapp') req.rawBody = Buffer.from(buffer); } }));

  async function getUser(req, c = db, adminOnly = false) {
    const token = sessionToken(req);
    if (!token || token.length > 256) fail(401, 'Lütfen giriş yapın.');
    const user = await c.one('SELECT u.* FROM users u JOIN sessions s ON s.user_id=u.id WHERE s.hash=? AND s.expires_at>? AND u.active=1', [tokenHash(token), nowIso()]);
    if (!user) fail(401, 'Oturum süresi doldu. Yeniden giriş yapın.');
    if (adminOnly && user.role !== 'admin') fail(403, 'Bu işlem yöneticiye ait.');
    // Administrative actions may only be performed by the authenticated Android APK
    // using a Bearer session, never through an employee's browser cookie.
    if (adminOnly && !/^Bearer [A-Za-z0-9_-]+$/.test(req.headers.authorization || '')) fail(403, 'Yönetim işlemleri yalnızca Werkbon uygulamasından yapılır.');
    return user;
  }
  async function mutate(req, adminOnly, operation) {
    // Serialized domain writes cover overlap detection, approval revisions, last-admin
    // protection and attachment ownership across multiple Node workers/cron processes.
    return db.transaction(async c => {
      await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
      const user = await getUser(req, c, adminOnly);
      return operation(c, user);
    });
  }
  function read(method, url, adminOnly, operation) {
    app[method](url, async (req, res) => {
      const user = await getUser(req, db, adminOnly);
      res.json(await operation(req, user));
    });
  }
  function write(method, url, schema, adminOnly, operation) {
    app[method](url, async (req, res) => {
      await getUser(req, db, adminOnly);
      const payload = body(req.body ?? {}, schema);
      res.json(await mutate(req, adminOnly, (c, user) => operation(req, payload, c, user)));
    });
  }

  // Read-only provider requests: authenticated APK admins only; no external I/O while holding a DB lock.
  const mailNames={type:'array',max:100,items:{type:'string',min:1,max:200}};
  write('put','/api/admin/invoice-ready',{keys:{type:'array',max:40,items:{type:'string',min:64,max:64}}},true,async(_req,p,c,admin)=>{
    if(p.keys.some(k=>!/^[a-f0-9]{64}$/.test(k))||new Set(p.keys).size!==p.keys.length)fail(422,'Fatura taslak kimlikleri geçersiz.');
    return publishInvoiceReady(c,config,admin,p.keys);
  });
  write('put','/api/admin/bestelling-mail/policies',{customerNames:mailNames},true,async(_req,p,c,admin)=>{
    const changed=await setBestellingPolicies(c,admin,p.customerNames);
    if(changed)await db.audit(c,admin.id,'bestelling_mail_policy_updated',admin.id,{customers:p.customerNames.length});
    return {ok:true,alertsConfigured:alertConfigured(config)&&admin.username===config.bestellingOwnerUsername};
  });
  read('get','/api/admin/bestelling-mail/alerts',true,async(_req,admin)=>{
    const rows=await db.query('SELECT status,COUNT(*) AS n FROM bestelling_mail_alerts WHERE user_id=? GROUP BY status',[admin.id]);
    return {configured:alertConfigured(config)&&admin.username===config.bestellingOwnerUsername,counts:Object.fromEntries(rows.map(r=>[r.status,Number(r.n)]))};
  });
  app.post('/api/admin/bestelling-mail/scan',async(req,res)=>{
    await getUser(req,db,true);
    const p=body(req.body,{customerNames:mailNames});
    res.json(await scanBestellingMail(config,p.customerNames,{fetchImpl:bestellingFetch}));
  });
  app.post('/api/admin/bestelling-mail/pdf',async(req,res)=>{
    await getUser(req,db,true);
    const p=body(req.body,{customerNames:mailNames,messageId:{type:'string',min:1,max:120},partId:{type:'string',min:0,max:40}});
    const pdf=await downloadBestellingPdf(config,p.customerNames,p.messageId,p.partId,{fetchImpl:bestellingFetch});
    res.type('application/pdf').set('Content-Disposition','attachment; filename="bestelling.pdf"').send(pdf);
  });

  app.get('/health', async (_req, res) => {
    await db.one('SELECT 1 AS available');
    res.json({ status: 'ok', service: 'adm-team', version: '1.0.0', runtime: 'node-mysql', ocrAvailable: await ocrAvailable(config), whatsappConfigured: whatsappReady() });
  });

  app.post('/api/login', async (req, res) => {
    const payload = body(req.body, schemas.login);
    const ip = req.ip || req.socket.remoteAddress || 'unknown';
    const cutoff = new Date(Date.now() - 15 * 60000).toISOString();
    const precheck = await db.one('SELECT COUNT(*) AS count FROM login_attempts WHERE ip=? AND created_at>=?', [ip, cutoff]);
    if (Number(precheck.count) >= 10) fail(429, 'Çok sayıda giriş denemesi. 15 dakika sonra tekrar deneyin.');
    const observed = await db.one('SELECT * FROM users WHERE username=?', [normalizeUsername(payload.username)]);
    const valid = await passwordValid(payload.password, observed?.password_hash || DUMMY_HASH);
    const result = await db.transaction(async c => {
      await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
      await c.execute('DELETE FROM login_attempts WHERE created_at<?', [cutoff]);
      const attempts = await c.one('SELECT COUNT(*) AS count FROM login_attempts WHERE ip=?', [ip]);
      if (Number(attempts.count) >= 10) fail(429, 'Çok sayıda giriş denemesi. 15 dakika sonra tekrar deneyin.');
      const row = observed && await c.one('SELECT * FROM users WHERE id=?', [observed.id]);
      if (!valid || !row?.active || row.password_hash !== observed.password_hash) {
        await c.execute('INSERT INTO login_attempts(ip,created_at) VALUES(?,?)', [ip, nowIso()]);
        return null; // Commit the failed attempt before raising an authentication error.
      }
      await c.execute('DELETE FROM login_attempts WHERE ip=?', [ip]);
      const token = randomBytes(48).toString('base64url');
      const expires = new Date(Date.now() + config.sessionDays * 86400000).toISOString();
      await c.execute('DELETE FROM sessions WHERE expires_at<?', [nowIso()]);
      await c.execute('INSERT INTO sessions(hash,user_id,expires_at) VALUES(?,?,?)', [tokenHash(token), row.id, expires]);
      return { token, user: await userJson(c, row) };
    });
    if (!result) fail(401, 'Kullanıcı adı veya şifre yanlış.');
    res.cookie('adm_session', result.token, { httpOnly: true, secure: config.secureCookies, sameSite: 'strict', maxAge: config.sessionDays * 86400000, path: '/' });
    res.json(result);
  });

  app.post('/api/logout', async (req, res) => {
    await mutate(req, false, c => c.execute('DELETE FROM sessions WHERE hash=?', [tokenHash(sessionToken(req))]));
    res.clearCookie('adm_session', { path: '/', httpOnly: true, secure: config.secureCookies, sameSite: 'strict' }).json({ ok: true });
  });
  read('get', '/api/me', false, async (_req, user) => {
    const managementOnly=user.role==='admin'&&!await db.one('SELECT 1 FROM apk_worker_links WHERE user_id=?',[user.id]);
    const day=todayAmsterdam(), window=await effectiveWhatsAppWindow(db,day);
    const defaults=await readWorkerDefaults(db,user.id);
    const {schedule,timing,preview}=reminderScheduleView(
      await effectiveReminderSchedule(db,managementOnly?DEFAULT_SCOPE:user.id,day),managementOnly?undefined:defaults??undefined,window);
    const question=phase=>preview?preview[phase].find(event=>event.kind==='question')?.time??null:
      schedule[phase].slice(0,2).find(clock=>{
        const minute=clockMinutes(clock);
        return minute>=window.start&&minute<window.end;
      })??null;
    const planningAvailable=await timewaxAvailable(db,config,user);
    return {user:await userJson(db,user),settings:{whatsappConfigured:whatsappReady(),timezone:'Europe/Amsterdam',
      workdays:typeof user.work_days==='string'?JSON.parse(user.work_days):user.work_days,
      startReminder:question('start'),endReminder:question('end'),reminderSchedule:schedule,reminderPreview:preview,retryMinutes:timing?.retryMinutes??30,
      automaticCalling:false,ocrAvailable:await ocrAvailable(config),timewaxAvailable:planningAvailable,timewaxObservationAvailable:planningAvailable&&observationMappedIds(config).includes(user.id),workDefaults:defaults}};
  });
  // Recheck authentication and access after provider I/O.
  async function timewaxView(req,adminOnly){
    const viewer=await getUser(req,db,adminOnly);
    if(!adminOnly&&Object.hasOwn(req.query,'workerId'))fail(422,'Timewax hesabı değiştirilemez.');
    const id=adminOnly?req.query.workerId:viewer.id;
    if(typeof id!=='string'||!/^[a-f0-9]{32}$/.test(id))fail(422,'Timewax hesabı geçersiz.');
    const authorize=async()=>{
      const currentViewer=await getUser(req,db,adminOnly);
      if(currentViewer.id!==viewer.id)fail(403,'Timewax oturumu değişti.');
      const worker=await db.one('SELECT * FROM users WHERE id=?',[id]);
      if(!worker||adminOnly&&(worker.role!=='employee'&&worker.id!==viewer.id)||!await timewaxAvailable(db,config,worker))
        fail(403,'Bu hesap için Timewax erişimi açık değil.');
    };
    await authorize();
    const result=timewaxPilotActive(config)?await readPilotPlanning(db,config,id,req.query.start,req.query.end):
      await readTimewaxPlanning(config,id,req.query.start,req.query.end,timewaxFetch);
    await authorize();
    return result;
  }
  read('get','/api/timewax',false,req=>timewaxView(req,false));
  read('get','/api/admin/timewax',true,req=>timewaxView(req,true));
  // New partial observation contract is explicit. Old reviewed/Google
  // planning routes are not silently replaced or interpreted as complete.
  async function observationView(req,adminOnly){
    const keys=Object.keys(req.query).sort().join(',');
    if(keys!==(adminOnly?'end,start,workerId':'end,start'))
      fail(422,'Timewax gözlem sorgusu geçersiz.');
    return mutate(req,adminOnly,(c,viewer)=>readReaderObservation(c,config,viewer,
      adminOnly?req.query.workerId:viewer.id,req.query.start,req.query.end));
  }
  read('get','/api/timewax-observation',false,req=>observationView(req,false));
  read('get','/api/admin/timewax-observation',true,req=>observationView(req,true));
  read('get','/api/admin/timewax-pilot/:id',true,req=>mutate(req,true,(c,admin)=>pilotSnapshot(c,config,admin,req.params.id,req.query.weekStart)));
  write('put','/api/admin/timewax-pilot/:id',pilotSaveSchema,true,(req,p,c,admin)=>savePilotSnapshot(c,db,config,admin,req.params.id,p));
  read('get','/api/admin/timewax-access',true,(_req,user)=>timewaxAccounts(db,config,user.id));
  write('put','/api/admin/timewax-access',{changes:{type:'array',max:100,items:{type:'object',schema:{
    userId:{type:'string',min:32,max:32},enabled:{type:'boolean'},expectedEnabled:{type:'boolean'}
  }}}},true,(_req,p,c,admin)=>updateTimewaxAccess(c,db,config,admin,p.changes));
  write('put', '/api/profile', schemas.profile, false, async (_req, payload, c, user) => {
    const language = payload.preferredLanguage ?? user.preferred_language ?? 'tr';
    if (!['tr','nl','ro','en','fr','de','bg'].includes(language)) fail(422, 'Dil seçimi geçersiz.');
    const optIn = payload.whatsappOptIn ?? !!user.whatsapp_opt_in;
    if (optIn && !user.phone) fail(422, 'Yöneticiniz önce telefon numaranızı tanımlamalı.');
    await c.execute('UPDATE users SET whatsapp_opt_in=?,preferred_language=? WHERE id=?',
      [Number(optIn),language,user.id]);
    if (!optIn || language !== user.preferred_language) await c.execute('DELETE FROM whatsapp_sessions WHERE user_id=?',[user.id]);
    await db.audit(c, user.id, 'profile_updated', user.id, {language, consent:optIn});
    return { user: await userJson(c, await c.one('SELECT * FROM users WHERE id=?', [user.id])) };
  });
  read('get', '/api/projects', false, async (_req,user) => {
    const projects=await db.query("SELECT p.*,COALESCE(l.customer_name,'') AS customerName FROM projects p LEFT JOIN apk_project_links l ON l.project_id=p.id WHERE p.active=1 ORDER BY p.city,p.name,p.id");
    const policies=await projectWorkflowMap(db);
    const visible=[];
    for(const p of projects)if(user.role==='admin'||await employeeProjectAllowed(db,user.id,p.id))visible.push(p);
    return {projects:visible.map(p=>({...p,signatureRequired:policies.get(p.id)?Boolean(Number(policies.get(p.id).signature_required)):null}))};
  });
  read('get', '/api/entries', false, async (_req, user) => ({ entries: await mapRows(db, 'SELECT * FROM entries WHERE user_id=? ORDER BY work_date DESC,`start` DESC LIMIT 1000', [user.id], entryJson) }));

  async function saveEntry(req, payload, c, user, excludeRequestId='', auditActor=user.id) {
    validDate(payload.workDate);
    const begin = minute(payload.start), finish = payload.end ? minute(payload.end) : null;
    if (!['draft', 'submitted'].includes(payload.status)) fail(422, 'Kayıt durumu geçersiz.');
    if (finish !== null && (finish <= begin || finish - begin <= payload.breakMinutes)) fail(422, 'Bitiş başlangıçtan sonra olmalı; mola çalışma süresinden az olmalı. Geceyi aşan çalışmayı günlere ayırın.');
    if (payload.status === 'submitted' && finish === null) fail(422, 'Göndermek için bitiş saati gerekli.');
    payload.end = payload.end || null;
    const old = req.params.id ? await owned(c, 'entries', req.params.id, user) : null;
    const workerId = old ? old.user_id : user.id;
    if (old && ['approved', 'imported', 'cancelled'].includes(old.status)) fail(409, 'Onaylanmış, aktarılmış veya iptal edilmiş kayıt değiştirilemez.');
    if (old && old.revision !== payload.revision) fail(409, 'Kayıt değişti. Güncel kaydı yeniden açın.');
    if (old && old.client_id !== payload.clientId) fail(409, 'Kayıt kimliği değiştirilemez.');
    if(!old||old.project_id!==payload.projectId)await allowedProject(c, user, payload.projectId, workerId);
    if (await c.one('SELECT 1 FROM absences WHERE user_id=? AND work_date=?', [workerId, payload.workDate])) fail(409, 'Bu gün çalışılmıyor olarak işaretli. Önce bu işareti kaldırın.');
    if (await c.one("SELECT 1 FROM leave_requests WHERE user_id=? AND status='approved' AND start_date<=? AND end_date>=? LIMIT 1", [workerId,payload.workDate,payload.workDate])) fail(409, 'Onaylı izin gününe saat girilemez. Yöneticinizle görüşün.');
    if (!old) {
      const duplicate = await c.one('SELECT * FROM entries WHERE user_id=? AND client_id=?', [workerId, payload.clientId]);
      if (duplicate) {
        const left = [duplicate.work_date, duplicate.project_id, duplicate.start, duplicate.end, duplicate.break_minutes, duplicate.note];
        const right = [payload.workDate, payload.projectId, payload.start, payload.end, payload.breakMinutes, payload.note];
        const previousReceipts = (await c.query('SELECT receipt_id FROM entry_receipts WHERE entry_id=? ORDER BY receipt_id', [duplicate.id])).map(r => r.receipt_id);
        if (JSON.stringify(left) !== JSON.stringify(right) || JSON.stringify(previousReceipts) !== JSON.stringify([...new Set(payload.receiptIds)].sort())) fail(409, 'Aynı gönderim kimliği farklı bilgilerle kullanıldı.');
        return { entry: await entryJson(c, duplicate) };
      }
    }
    await checkWorkOverlap(c,workerId,payload.workDate,payload.start,payload.end,req.params.id||'',excludeRequestId);
    const receiptIds = [...new Set(payload.receiptIds)];
    for (const rid of receiptIds) {
      const receipt = await c.one('SELECT * FROM receipts WHERE id=? AND user_id=?', [rid, workerId]);
      if (!receipt || receipt.status==='cancelled') fail(422, 'Fiş bu çalışana ait değil veya iptal edilmiş.');
      if(await pendingReceiptCorrection(c,rid))fail(409,'Fiş için yönetici düzeltmesi sürüyor.');
      if (payload.status === 'submitted' && !receipt.confirmed) fail(422, 'Göndermeden önce fiş tutarı ve tarihi doğrulanmalı.');
      const linked = await c.one('SELECT entry_id FROM entry_receipts WHERE receipt_id=?', [rid]);
      if (linked && linked.entry_id !== req.params.id) fail(409, 'Fiş başka bir kayda bağlı.');
    }
    const eid = req.params.id || newId(), stamp = nowIso();
    if (old) {
      await c.execute('UPDATE entries SET work_date=?,project_id=?,`start`=?,`end`=?,break_minutes=?,note=?,status=?,revision=revision+1,rejection_reason=?,updated_at=? WHERE id=?', [payload.workDate, payload.projectId, payload.start, payload.end, payload.breakMinutes, payload.note, payload.status, '', stamp, eid]);
      await c.execute('DELETE FROM entry_receipts WHERE entry_id=?', [eid]);
    } else await c.execute('INSERT INTO entries(id,client_id,user_id,work_date,project_id,`start`,`end`,break_minutes,note,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)', [eid, payload.clientId, workerId, payload.workDate, payload.projectId, payload.start, payload.end, payload.breakMinutes, payload.note, payload.status, stamp, stamp]);
    for (const rid of receiptIds) await c.execute('INSERT INTO entry_receipts(entry_id,receipt_id) VALUES(?,?)', [eid, rid]);
    await cancelObsolete(c, workerId, payload.workDate);
    if (old && old.work_date !== payload.workDate) await cancelObsolete(c, workerId, old.work_date);
    await db.audit(c, auditActor, 'entry_saved', eid, { status: payload.status });
    const saved=await c.one('SELECT * FROM entries WHERE id=?', [eid]);
    if(user.role==='employee'&&user.id===auditActor){
      await recordWorkSubmission(c,config,old,saved,stamp);
      await recordManagerWork(c,config,old,saved,stamp);
    }
    return { entry: await entryJson(c, saved) };
  }
  async function cancelWork(c,row,actor,reason,action){
    const stamp=nowIso();
    const receiptIds=(await c.query('SELECT receipt_id FROM entry_receipts WHERE entry_id=?',[row.id])).map(link=>link.receipt_id);
    await c.execute("UPDATE entries SET status='cancelled',rejection_reason=?,revision=revision+1,updated_at=? WHERE id=?",[reason,stamp,row.id]);
    // Release receipt links so receipts can be reused; keep images and record the old links.
    await c.execute('DELETE FROM entry_receipts WHERE entry_id=?',[row.id]);
    await cancelPendingWorkNotices(c,row.id,stamp);
    await db.audit(c,actor.id,action,row.id,{reason,priorStatus:row.status,receiptIds});
    return c.one('SELECT * FROM entries WHERE id=?',[row.id]);
  }
  write('post', '/api/entries', schemas.entry, false, saveEntry);
  write('delete', '/api/entries/:id', schemas.revision, false, async (req,p,c,user)=>{
    const old = await owned(c,'entries',req.params.id,user);
    if(old.revision!==p.revision)fail(409,'Kayıt değişti. Güncel kaydı yeniden açın.');
    const withdraw=old.status==='submitted'&&user.role==='employee'&&old.user_id===user.id;
    if(withdraw){
      await cancelWork(c,old,user,'','entry_withdrawn');
      return {ok:true};
    }
    if(!['draft','rejected'].includes(old.status)) fail(409,'Onaylanmış, aktarılmış veya iptal edilmiş saat silinemez; yöneticiden düzeltme isteyin.');
    await c.execute('DELETE FROM entry_receipts WHERE entry_id=?',[old.id]);
    await c.execute('DELETE FROM entries WHERE id=?',[old.id]);
    await db.audit(c,user.id,'entry_deleted',old.id);
    return {ok:true};
  });
  write('put', '/api/entries/:id', schemas.entry, false, saveEntry);
  write('post', '/api/absence', schemas.day, false, async (_req, p, c, u) => {
    validDate(p.workDate);
    if (await activeRequest(c,u.id,p.workDate)||await c.one("SELECT 1 FROM entries WHERE user_id=? AND work_date=? AND status<>'cancelled'", [u.id, p.workDate])) fail(409, 'Çalışma kaydı olan gün çalışılmıyor olarak işaretlenemez.');
    await c.execute('INSERT IGNORE INTO absences(user_id,work_date,created_at) VALUES(?,?,?)', [u.id, p.workDate, nowIso()]);
    await cancelObsolete(c, u.id, p.workDate); await db.audit(c, u.id, 'day_off', p.workDate);
    return { ok: true };
  });
  write('delete', '/api/absence/:workDate', schemas.empty, false, async (req, _p, c, u) => {
    validDate(req.params.workDate);
    await c.execute('DELETE FROM absences WHERE user_id=? AND work_date=?', [u.id, req.params.workDate]);
    await db.audit(c, u.id, 'day_off_cleared', req.params.workDate);
    return { ok: true };
  });
  write('post', '/api/snooze', schemas.snooze, false, async (_req, p, c, u) => {
    validDate(p.workDate);
    if (p.workDate !== todayAmsterdam()) fail(422, 'Erteleme yalnızca bugün için kullanılabilir.');
    if (!['start', 'end'].includes(p.phase) || ![30, 60, 120].includes(p.minutes)) fail(422, 'Erteleme süresi veya türü geçersiz.');
    const until = new Date(Date.now() + p.minutes * 60000).toISOString();
    await c.execute('INSERT INTO snoozes(user_id,work_date,phase,until_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE until_at=VALUES(until_at)', [u.id, p.workDate, p.phase, until]);
    await cancelObsolete(c, u.id, p.workDate);
    return { ok: true, until };
  });
  read('get', '/api/day-status', false, async (req, user) => {
    const date = validDate(req.query.date);
    return { date, off: !!await db.one('SELECT 1 FROM absences WHERE user_id=? AND work_date=?', [user.id, date]), snoozes: (await db.query('SELECT * FROM snoozes WHERE user_id=? AND work_date=?', [user.id, date])).map(r => ({ phase: r.phase, until: r.until_at })), entries: await mapRows(db, 'SELECT * FROM entries WHERE user_id=? AND work_date=? ORDER BY `start`', [user.id, date], entryJson) };
  });

  read('get', '/api/receipts', false, async (_req, user) => ({ receipts: await mapRows(db, 'SELECT * FROM receipts WHERE user_id=? ORDER BY created_at DESC LIMIT 500', [user.id], receiptJson) }));
  app.post('/api/receipts', async (req, res) => {
    await getUser(req);
    const p = body(req.body, schemas.upload);
    if (!['image/jpeg', 'image/png', 'image/webp'].includes(p.mimeType)) fail(422, 'JPEG, PNG veya WEBP fotoğraf gönderin.');
    if (p.imageBase64.length % 4 !== 0 || !/^[A-Za-z0-9+/]*={0,2}$/.test(p.imageBase64)) fail(422, 'Fotoğraf verisi okunamadı.');
    const raw = Buffer.from(p.imageBase64, 'base64');
    if (raw.toString('base64') !== p.imageBase64) fail(422, 'Fotoğraf verisi okunamadı.');
    if (!raw.length || raw.length > 8000000) fail(413, 'Fotoğraf en fazla 8 MB olmalı.');
    let result;
    try { result = await recognize(raw, config); }
    catch (error) { if (error.status || error.statusCode) throw error; fail(422, 'Fotoğraf okunamadı. JPEG, PNG veya WEBP fotoğraf gönderin.'); }
    if (!Buffer.isBuffer(result.normalized) || !result.normalized.length || result.normalized.length > 8000000) fail(422, 'Fiş görüntüsü hazırlanamadı.');
    const item = await mutate(req, false, async (c, user) => {
      const rid = newId(), stamp = nowIso();
      const cents = result.amount !== null && result.amount !== undefined ? amountCents(result.amount) : null;
      const date = result.receiptDate ? validDate(result.receiptDate) : null;
      await c.execute('INSERT INTO receipts(id,user_id,amount_cents,receipt_date,ocr_text,filename,mime_type,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)', [rid, user.id, cents, date, String(result.ocrText || '').slice(0, 100000), rid + '.jpg', 'image/jpeg', stamp, stamp]);
      for (const [kind, data, mime] of [['original', raw, result.originalMimeType], ['normalized', result.normalized, 'image/jpeg']]) {
        if (!['image/jpeg', 'image/png', 'image/webp'].includes(mime)) fail(422, 'Fotoğraf biçimi geçersiz.');
        await c.execute('INSERT INTO receipt_files(receipt_id,kind,mime_type,data,sha256) VALUES(?,?,?,?,?)', [rid, kind, mime, data, createHash('sha256').update(data).digest('hex')]);
      }
      const receipt = await receiptJson(c, await c.one('SELECT * FROM receipts WHERE id=?', [rid]));
      receipt.warnings = result.warnings || [];
      await db.audit(c, user.id, 'receipt_uploaded', rid);
      return receipt;
    });
    res.json({ receipt: item });
  });
  write('put', '/api/receipts/:id', schemas.receipt, false, async (req, p, c, user) => {
    validDate(p.receiptDate); const cents = amountCents(p.amount), category = nonBlank(p.category);
    const old = await owned(c, 'receipts', req.params.id, user);
    if (['approved', 'imported', 'cancelled'].includes(old.status)) fail(409, 'Onaylanmış veya iptal edilmiş fiş değiştirilemez.');
    if (old.revision !== p.revision) fail(409, 'Fiş değişti. Güncel fişi yeniden açın.');
    if(old.project_id!==p.projectId)await allowedProject(c, user, p.projectId, old.user_id);
    await c.execute("UPDATE receipts SET amount_cents=?,receipt_date=?,project_id=?,category=?,confirmed=1,needs_review=0,status='submitted',revision=revision+1,updated_at=? WHERE id=?", [cents, p.receiptDate, p.projectId, category, nowIso(), old.id]);
    await db.audit(c, user.id, 'receipt_confirmed', old.id);
    return { receipt: await receiptJson(c, await c.one('SELECT * FROM receipts WHERE id=?', [old.id])) };
  });
  write('delete', '/api/receipts/:id', schemas.revision, false, async (req, p, c, user) => {
    const receipt=await owned(c,'receipts',req.params.id,user);
    if(receipt.user_id!==user.id)fail(404,'Fiş bulunamadı.');
    if(receipt.revision!==p.revision||receipt.status!=='draft'||Number(receipt.confirmed)||
      await c.one('SELECT 1 FROM entry_receipts WHERE receipt_id=?',[receipt.id])) {
      fail(409,'Yalnızca henüz gönderilmemiş ve çalışma kaydına bağlanmamış taslak fiş silinebilir.');
    }
    await c.execute('DELETE FROM receipt_files WHERE receipt_id=?',[receipt.id]);
    await c.execute('DELETE FROM receipts WHERE id=?',[receipt.id]);
    await db.audit(c,user.id,'receipt_draft_deleted',receipt.id);
    return {ok:true};
  });
  app.get('/api/receipts/:id/image', async (req, res) => {
    const user = await getUser(req); await owned(db, 'receipts', req.params.id, user);
    const kind = boolQuery(req.query.original) ? 'original' : 'normalized';
    const file = await db.one('SELECT mime_type,data,sha256 FROM receipt_files WHERE receipt_id=? AND kind=?', [req.params.id, kind]);
    if (!file) fail(404, 'Fiş fotoğrafı bulunamadı.');
    if (!Buffer.isBuffer(file.data) || createHash('sha256').update(file.data).digest('hex') !== file.sha256) fail(503, 'Fiş fotoğrafı doğrulanamadı. Yöneticinize bildirin.');
    res.type(file.mime_type).set('Cache-Control', 'no-store').send(file.data);
  });

  read('get', '/api/admin/users', true, async () => ({ users: await mapRows(db, 'SELECT u.*,l.source_worker AS apk_source_worker FROM users u LEFT JOIN apk_worker_links l ON l.user_id=u.id ORDER BY u.name,u.id', [], async(c,u)=>({...await userJson(c,u),apkSourceWorker:u.apk_source_worker||''})) }));
  // A local person may be archived only against its exact previously bound account.
  // Never infer identity from display name; keep historic account links and work.
  write('put','/api/admin/apk-worker-deactivate',{userId:{type:'string',min:1,max:100},name:{type:'string',min:1,max:100}},true,async(_req,p,c,admin)=>{
    const row=await c.one('SELECT u.id,u.role,u.active,l.source_worker FROM users u JOIN apk_worker_links l ON l.user_id=u.id WHERE u.id=?',[p.userId]);
    if(!row||row.source_worker!==p.name)fail(409,'Çalışan hesabı eşleşmesi doğrulanamadı.');
    if(row.role==='admin'&&row.active&&Number((await c.one("SELECT COUNT(*) AS count FROM users WHERE role='admin' AND active=1")).count)<=1)
      fail(409,'Son etkin yönetici kaldırılamaz.');
    await c.execute('UPDATE users SET active=0 WHERE id=?',[row.id]);
    await c.execute('DELETE FROM sessions WHERE user_id=?',[row.id]);
    await c.execute('DELETE FROM whatsapp_sessions WHERE user_id=?',[row.id]);
    await db.audit(c,admin.id,'apk_worker_deactivated',row.id);
    return {ok:true,userId:row.id,active:false};
  });
  app.post('/api/admin/users', async (req, res) => {
    await getUser(req, db, true);
    const p = body(req.body, schemas.user);
    if (!['admin', 'employee'].includes(p.role)) fail(422, 'Rol geçersiz.');
    const username=normalizeUsername(p.username);
    if (!validUsername(username)) fail(422, 'Kullanıcı adı geçersiz.');
    const name = nonBlank(p.name), phone = requirePhone(p.phone), days = requireDays(p.workDays), hash = await passwordHash(p.password);
    const result = await mutate(req, true, async (c, admin) => {
      const uid = newId();
      await c.execute('INSERT INTO users(id,username,name,password_hash,role,phone,work_days,created_at) VALUES(?,?,?,?,?,?,?,?)', [uid, username, name, hash, p.role, phone, days, nowIso()]);
      await assign(c, uid, p.projectIds); await db.audit(c, admin.id, 'user_created', uid);
      return { user: await userJson(c, await c.one('SELECT * FROM users WHERE id=?', [uid])) };
    });
    res.json(result);
  });
  app.put('/api/admin/users/:id', async (req, res) => {
    await getUser(req, db, true);
    const p = body(req.body, schemas.userUpdate);
    const preparedHash = p.password ? await passwordHash(p.password) : null;
    res.json(await mutate(req, true, async (c, admin) => {
      const old = await c.one('SELECT * FROM users WHERE id=?', [req.params.id]);
      if (!old) fail(404, 'Çalışan bulunamadı.');
      const role = p.role ?? old.role, active = p.active ?? !!old.active;
      const username=p.username===undefined?old.username:normalizeUsername(p.username);
      if(!validUsername(username))fail(422,'Kullanıcı adı geçersiz.');
      if (!['admin', 'employee'].includes(role)) fail(422, 'Rol geçersiz.');
      if (old.role === 'admin' && old.active && (role !== 'admin' || !active)) {
        if (Number((await c.one("SELECT COUNT(*) AS count FROM users WHERE role='admin' AND active=1")).count) <= 1) fail(409, 'Son etkin yönetici kaldırılamaz.');
      }
      const phone = requirePhone(p.phone ?? old.phone);
      const recordedConsent=p.whatsappConsentPhone!==undefined;
      if(recordedConsent){
        // The manager records real permission already obtained, only for the
        // exact saved number of an APK-linked staff account.
        if(p.whatsappOptIn!==true||!active||
           !phone||phone!==old.phone||p.whatsappConsentPhone!==phone||
           !await c.one('SELECT 1 FROM apk_worker_links WHERE user_id=?',[old.id]))
          fail(422,'İletişim izni için bağlı çalışanı ve kayıtlı telefon numarasını doğrulayın.');
      }
      if(p.whatsappOptIn===true&&old.id!==admin.id&&!recordedConsent)
        fail(403,'Çalışan izni doğrulanmadan bildirim açılamaz.');
      const language = p.preferredLanguage ?? old.preferred_language ?? 'tr';
      if (!['tr','nl','ro','en','fr','de','bg'].includes(language)) fail(422,'Dil seçimi geçersiz.');
      let consent = p.whatsappOptIn ?? !!old.whatsapp_opt_in;
      if (phone !== old.phone || !phone) consent = false;
      await c.execute('UPDATE users SET username=?,name=?,role=?,active=?,phone=?,work_days=?,whatsapp_opt_in=?,preferred_language=?,password_hash=? WHERE id=?', [username, nonBlank(p.name ?? old.name), role, Number(active), phone, p.workDays ? requireDays(p.workDays) : old.work_days, Number(consent), language, preparedHash || old.password_hash, old.id]);
      if (!consent || !active || phone !== old.phone || role !== old.role || language !== old.preferred_language) await c.execute('DELETE FROM whatsapp_sessions WHERE user_id=?',[old.id]);
      if (p.projectIds) await assign(c, old.id, p.projectIds);
      if (preparedHash || !active || role !== old.role || (username!==old.username && old.id!==admin.id)) {
        await c.execute('DELETE FROM sessions WHERE user_id=?', [old.id]);
      } else if (username!==old.username) {
        // Keep only the authenticated session that renamed its own account.
        await c.execute('DELETE FROM sessions WHERE user_id=? AND hash<>?', [old.id,tokenHash(sessionToken(req))]);
      }
      if(recordedConsent&&consent)
        await db.audit(c,admin.id,'whatsapp_consent_recorded',old.id,{method:'employee_permission_recorded_by_manager',phoneHash:tokenHash(phone)});
      await db.audit(c, admin.id, 'user_updated', old.id);
      return { user: await userJson(c, await c.one('SELECT * FROM users WHERE id=?', [old.id])) };
    }));
  });
  write('post', '/api/admin/assignments', schemas.assignments, true, async (_req, p, c, admin) => {
    if (!await c.one('SELECT 1 FROM users WHERE id=?', [p.workerId])) fail(404, 'Çalışan bulunamadı.');
    await assign(c, p.workerId, p.projectIds); await db.audit(c, admin.id, 'assignments_updated', p.workerId);
    return { ok: true };
  });
  // Assignment UI is admin-APK only. Use the same serialized domain lock for
  // a consistent read and compare-and-save, without introducing a schema migration.
  read('get','/api/admin/users/:id/customer-access',true,async(req)=>db.transaction(async c=>{
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    await getUser(req,c,true);
    return customerAccess(c,req.params.id);
  }));
  write('put','/api/admin/users/:id/customer-access',{
    revision:{type:'string',min:64,max:64},
    selectedKeys:{type:'array',max:500,items:{type:'string',min:1,max:220}}
  },true,async(req,p,c,admin)=>{
    const result=await updateCustomerAccess(c,req.params.id,p.revision,p.selectedKeys);
    if(result.changed)await db.audit(c,admin.id,'customer_access_updated',req.params.id,{groups:p.selectedKeys.length});
    return result.snapshot;
  });
  write('post', '/api/admin/projects', schemas.project, true, async (_req, p, c, admin) => {
    const id = newId();
    await c.execute('INSERT INTO projects(id,code,name,city) VALUES(?,?,?,?)', [id, nonBlank(p.code), nonBlank(p.name), p.city.trim()]);
    await db.audit(c, admin.id, 'project_created', id);
    return { project: await c.one('SELECT * FROM projects WHERE id=?', [id]) };
  });
  write('put', '/api/admin/projects/:id', schemas.project, true, async (req, p, c, admin) => {
    if (!await c.one('SELECT 1 FROM projects WHERE id=?', [req.params.id])) fail(404, 'Proje bulunamadı.');
    await c.execute('UPDATE projects SET code=?,name=?,city=? WHERE id=?', [nonBlank(p.code), nonBlank(p.name), p.city.trim(), req.params.id]);
    await db.audit(c, admin.id, 'project_updated', req.params.id);
    return { project: await c.one('SELECT * FROM projects WHERE id=?', [req.params.id]) };
  });
  // Only the manager's authenticated APK writes company-owned catalog and payroll data.
  // Never accept a rate or a claimed worker identity from a public employee session.
  // Read authoritative historical identities before constructing the APK snapshot.
  // This is a read-only admin bearer endpoint; no payroll or worker data is returned.
  read('get','/api/admin/apk-project-links',true,async()=>{
    const rows=await db.query('SELECT l.source_key,l.project_id,l.customer_name,p.code,p.name,p.city,p.active FROM apk_project_links l JOIN projects p ON p.id=l.project_id ORDER BY l.source_key LIMIT 10001');
    if(rows.length>10000)fail(422,'Proje bağlantı listesi çok büyük.');
    return {links:rows.map(r=>({sourceKey:r.source_key,projectId:r.project_id,customerName:r.customer_name,code:r.code,name:r.name,city:r.city,active:Number(r.active)===1}))};
  });

  function parsePreviousProject(input){
    if(input===undefined)return null;
    if(!input||typeof input!=='object'||Array.isArray(input)||Object.keys(input).length!==3||
      !['code','name','customerName'].every(key=>typeof input[key]==='string')||
      !input.code.trim()||input.code.length>80||!input.name.trim()||input.name.length>200||input.customerName.length>200)
      fail(422,'Önceki proje kimliği geçersiz.');
    return {code:input.code.trim(),name:input.name.trim(),customerName:input.customerName.trim()};
  }

  async function upsertApkProjects(c,projects,strictProjectIdentity,stamp,completeCatalog=false,automatic=false){
    const projectIdentity=(code,customer,name)=>JSON.stringify([code,customer,name].map(v=>String(v||'').trim().toUpperCase()));
      const projectIds = new Map();
      const boundProjects = strictProjectIdentity ? await c.query('SELECT l.source_key,l.project_id,l.customer_name,p.code,p.name FROM apk_project_links l JOIN projects p ON p.id=l.project_id') : [];
      const boundByKey = new Map(boundProjects.map(r=>[r.source_key,r]));
      const boundByIdentity = new Map();
      for(const row of boundProjects){
        const identity=projectIdentity(row.code,row.customer_name,row.name);
        const keys=boundByIdentity.get(identity)||[];keys.push(row.source_key);boundByIdentity.set(identity,keys);
      }
      for (const p of projects) {
        if(strictProjectIdentity){
          const identity=projectIdentity(p.code,p.customerName,p.name),old=boundByKey.get(p.sourceKey);
          const previous=p.previousIdentity;
          if(old&&projectIdentity(old.code,old.customer_name,old.name)!==identity){
            if(!previous||projectIdentity(previous.code,previous.customerName,previous.name)!==
                projectIdentity(old.code,old.customer_name,old.name))
              fail(409,'Proje bağlantısı değişmiş. Portal kayıtları korunuyor; yeniden eşitleyin.');
            if(old.code.trim().toUpperCase()!==p.code.trim().toUpperCase()){
              const other=await c.one('SELECT id FROM projects WHERE UPPER(TRIM(code))=? AND id<>? LIMIT 1',
                [p.code.trim().toUpperCase(),old.project_id]);
              if(other)fail(409,'Yeni proje kodu portaldaki başka bir kayda ait.');
            }
          }else if(!old&&previous)fail(409,'Düzenlenen projenin portal bağlantısı bulunamadı.');
          const linked=boundByIdentity.get(identity)||[];
          if(linked.length>1||(linked.length===1&&linked[0]!==p.sourceKey))
            fail(409,'Proje bağlantısı değişti veya belirsiz. Eski kayıtlar korunuyor; yeniden eşitleyin.');
        }
        const old = await c.one('SELECT project_id FROM apk_project_links WHERE source_key=?', [p.sourceKey]);
        let id = old?.project_id;
        if (!id) {
          const existing = await c.query('SELECT id FROM projects WHERE code=? AND name=? AND city=?', [p.code,p.name,p.city]);
          if(strictProjectIdentity&&existing.length>1)fail(409,'Sunucuda aynı proje adına ait birden fazla kayıt var. Bağlantıyı kontrol edin.');
          const reusable = existing.length === 1 &&
            !await c.one('SELECT source_key FROM apk_project_links WHERE project_id=?', [existing[0].id]);
          id = reusable ? existing[0].id : newId();
          if (!reusable) {
            await c.execute('INSERT INTO projects(id,code,name,city,active) VALUES(?,?,?,?,1)', [id,p.code,p.name,p.city]);
          }
          await c.execute('INSERT INTO apk_project_links(source_key,project_id,customer_name,updated_at) VALUES(?,?,?,?)',
            [p.sourceKey,id,p.customerName,stamp]);
        } else {
          await c.execute('UPDATE apk_project_links SET customer_name=?,updated_at=? WHERE source_key=?', [p.customerName,stamp,p.sourceKey]);
        }
        await c.execute('UPDATE projects SET code=?,name=?,city=?,active=? WHERE id=?', [p.code,p.name,p.city,p.active===false?0:1,id]);
        projectIds.set(p.sourceKey,id);
      }
    if(completeCatalog){
      // This is the complete APK catalog; preserve all old project IDs, hours and signatures.
      // Only their ability to accept new work is retired.
      const current=new Set(projectIds.values());
      const omitted=(await c.query('SELECT id FROM projects WHERE active=1 FOR UPDATE')).filter(row=>!current.has(row.id));
      if(automatic&&omitted.length)fail(409,'Otomatik eşitleme etkin portal projelerini kaldıramaz. Proje listesini kontrol edin.');
      for(const row of omitted)await c.execute('UPDATE projects SET active=0 WHERE id=?',[row.id]);
    }
    return projectIds;
  }
  // Project publication is independent of wage/worker mapping and never deletes APK work.
  write('post','/api/admin/apk-worker-account',{
    name:{type:'string',min:1,max:100},username:{type:'string',min:2,max:64,codePoints:true},
    password:{type:'string',min:8,max:256,codePoints:true},phone:{type:'string',min:0,max:30,default:''},
    role:{type:'string',min:1,max:20,default:'employee'},
    rateCents:{type:'integer',min:0,max:10000000},
    recoverUserId:{type:'string',min:1,max:100,optional:true},
  },true,async(_req,p,c,admin)=>{
    const name=nonBlank(p.name),username=normalizeUsername(p.username),phone=requirePhone(p.phone),role=p.role;
    if(!validUsername(username)||!['admin','employee'].includes(role))fail(422,'Kullanıcı adı geçersiz.');
    const existing=await c.one('SELECT * FROM users WHERE username=?',[username]);
    const link=await c.one('SELECT user_id,source_worker FROM apk_worker_links WHERE source_worker=?',[name]);
    if(p.recoverUserId!==undefined){
      if(!existing||existing.id!==p.recoverUserId||existing.role!=='employee'||(link&&link.user_id!==existing.id))
        fail(409,'Mevcut çalışan hesabı doğrulanamadı.');
      const old=await c.one('SELECT source_worker FROM apk_worker_links WHERE user_id=?',[existing.id]);
      if(old&&old.source_worker!==name)fail(409,'Bu hesap eski çalışan kaydına bağlı. Önce eski çalışanı geri açın.');
      if(phone!==existing.phone)fail(409,'Kayıtlı telefon değişti. Hesap bilgilerini yenileyin.');
      const stamp=nowIso();
      await c.execute('UPDATE users SET active=1,password_hash=?,whatsapp_opt_in=0 WHERE id=?',[await passwordHash(p.password),existing.id]);
      await c.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE rate_cents=VALUES(rate_cents),updated_at=VALUES(updated_at)',[existing.id,name,p.rateCents,stamp]);
      await c.execute('DELETE FROM sessions WHERE user_id=?',[existing.id]);
      await c.execute('DELETE FROM whatsapp_sessions WHERE user_id=?',[existing.id]);
      await db.audit(c,admin.id,'apk_worker_account_recovered',existing.id);
      return {user:await userJson(c,await c.one('SELECT * FROM users WHERE id=?',[existing.id]))};
    }
    if(existing||link){
      if(existing?.role===role&&Number(existing.active)===1&&link?.user_id===existing.id&&link.source_worker===name&&
        existing.phone===phone&&await passwordValid(p.password,existing.password_hash))
        return {user:await userJson(c,existing)};
      fail(409,'Kullanıcı adı veya çalışan için mevcut bir hesap var. Aynı işlem yeniden deneniyorsa önceki bilgileri kullanın.');
    }
    const id=newId(),stamp=nowIso();
    await c.execute("INSERT INTO users(id,username,name,role,password_hash,phone,work_days,created_at) VALUES(?,?,?,?,?,?,?,?)",
      [id,username,name,role,await passwordHash(p.password),phone,JSON.stringify([0,1,2,3,4,5]),stamp]);
    await c.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?)',[id,name,p.rateCents,stamp]);
    await db.audit(c,admin.id,'apk_worker_account_created',id);
    return {user:await userJson(c,await c.one('SELECT * FROM users WHERE id=?',[id]))};
  });
  write('put','/api/admin/apk-worker-rates',{workers:{type:'array',max:100,items:{type:'object',schema:{name:{type:'string',min:1,max:100},userId:{type:'string',min:1,max:100},rateCents:{type:'integer',min:0,max:10000000}}}}},true,async(_req,p,c,admin)=>{
    const seen=new Set(),names=new Set(),stamp=nowIso();
    for(const w of p.workers){
      if(seen.has(w.userId)||names.has(w.name)||!w.name.trim()||w.name!==w.name.trim())fail(422,'Çalışan bağlantısı tekrarlı veya geçersiz.');
      seen.add(w.userId);names.add(w.name);
      const user=await c.one('SELECT id,active FROM users WHERE id=?',[w.userId]);
      const old=await c.one('SELECT source_worker FROM apk_worker_links WHERE user_id=?',[w.userId]);
      if(!user||(!user.active&&old?.source_worker!==w.name))fail(422,'Çalışan hesabı bulunamadı veya kapalı yeni bağlantı.');
      const other=await c.one('SELECT user_id FROM apk_worker_links WHERE source_worker=?',[w.name]);
      if(old&&old.source_worker!==w.name||other&&other.user_id!==w.userId)fail(409,'Çalışan bağlantısı değişmiş.');
      await c.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE rate_cents=VALUES(rate_cents),updated_at=VALUES(updated_at)',[w.userId,w.name,w.rateCents,stamp]);
    }
    await db.audit(c,admin.id,'apk_worker_rates_updated',admin.id,{workers:p.workers.length});
    return {ok:true,workers:p.workers.length};
  });
  app.put('/api/admin/apk-project-catalog',async(req,res)=>{
    const input=req.body;
    if(!input||typeof input!=='object'||Array.isArray(input)||!Array.isArray(input.projects)||input.projects.length>1000||
      input.strictProjectIdentity!==true||input.catalogComplete!==true||!Array.isArray(input.customerWorkflows)||
      input.automatic!==undefined&&typeof input.automatic!=='boolean')fail(422,'Tam APK proje listesi gerekli.');
    const clean=(v,max,optional=false)=>{
      if(optional&&(v===null||v===undefined||v===''))return '';
      if(typeof v!=='string'||!v.trim()||v.length>max)fail(422,'Proje bilgisi geçersiz.');
      return v.trim();
    };
    const projects=input.projects.map(p=>{
      if(!p||typeof p!=='object')fail(422,'Proje bilgisi geçersiz.');
      const sourceKey=clean(p.sourceKey,64);
      if(!/^[a-f0-9]{64}$/.test(sourceKey))fail(422,'Proje kimliği geçersiz.');
      if(p.active!==undefined&&typeof p.active!=='boolean')fail(422,'Proje aktiflik bilgisi geçersiz.');
      return {sourceKey,code:clean(p.code,80),name:clean(p.name,200),city:clean(p.city,100,true),customerName:clean(p.customerName,200,true),active:p.active!==false,previousIdentity:parsePreviousProject(p.previousIdentity)};
    });
    const identities=projects.map(p=>JSON.stringify([p.code,p.customerName,p.name].map(v=>v.toUpperCase())));
    if(new Set(projects.map(p=>p.sourceKey)).size!==projects.length||new Set(identities).size!==projects.length)fail(422,'Proje kimliği tekrarlı.');
    const customerWorkflows=parseCustomerWorkflows(input.customerWorkflows);
    const result=await mutate(req,true,async(c,admin)=>{
      const stamp=nowIso(),ids=await upsertApkProjects(c,projects,true,stamp,true,input.automatic===true);
      await replaceCustomerWorkflows(c,customerWorkflows,stamp,input.automatic===true);
      await db.audit(c,admin.id,'apk_project_catalog_synced',admin.id,{projects:projects.length});
      return {ok:true,projects:projects.length,projectLinks:[...ids].map(([sourceKey,id])=>({sourceKey,id}))};
    });
    res.json(result);
  });

  app.put('/api/admin/apk-work-mirror',async(req,res)=>{
    await getUser(req,db,true);
    const input=parseWorkMirror(req.body);
    res.json(await mutate(req,true,(c,admin)=>mirrorApkWork(c,db,admin,input,config)));
  });
  app.put('/api/admin/apk-sync', async (req, res) => {
    await getUser(req, db, true);
    const input = req.body;
    if (!input || typeof input !== 'object' || Array.isArray(input) ||
        !Array.isArray(input.workers) || !Array.isArray(input.projects) || !Array.isArray(input.work) ||
        input.automatic!==undefined&&typeof input.automatic!=='boolean' ||
        input.workers.length > 100 || input.projects.length > 1000 || input.work.length > 10000) {
      fail(422, 'APK senkronizasyon listeleri geçersiz veya çok büyük.');
    }
    const label = (v, max) => {
      if (typeof v !== 'string' || !v.trim() || v.length > max) fail(422, 'Senkronizasyon metni geçersiz.');
      return v.trim();
    };
    const nullable = (v, max) => {
      if (v === undefined || v === null || v === '') return '';
      return label(v, max);
    };
    const unique = (values, message) => {
      if (values.length !== new Set(values).size) fail(422, message);
    };
    const strictProjectIdentity = input.strictProjectIdentity === true;
    const customerWorkflows=parseCustomerWorkflows(input.customerWorkflows);
    const projectIdentity = (code,customer,name) => JSON.stringify([code,customer,name].map(v=>String(v||'').trim().toUpperCase()));
    const workers = input.workers.map(w => {
      if (!w || !Number.isInteger(w.rateCents) || w.rateCents < 0 || w.rateCents > 10000000) fail(422, 'Çalışan ücreti geçersiz.');
      return { name:label(w.name, 100), userId:label(w.userId, 100), rateCents:w.rateCents,workDefaults:parseWorkerDefaults(w.workDefaults) };
    });
    const projects = input.projects.map(p => {
      if (!p||p.active!==undefined&&typeof p.active!=='boolean') fail(422, 'Proje bilgisi geçersiz.');
      return { sourceKey:label(p.sourceKey, 128), code:label(p.code, 80),
        name:label(p.name, 200), city:nullable(p.city, 100), customerName:nullable(p.customerName, 200), active:p.active!==false,previousIdentity:parsePreviousProject(p.previousIdentity) };
    });
    const work = input.work.map(w => {
      if (!w || !Number.isInteger(w.breakMinutes) || w.breakMinutes < 0 || w.breakMinutes > 720) fail(422, 'Mola geçersiz.');
      if(w.rateCents!==undefined&&(!Number.isInteger(w.rateCents)||w.rateCents<0||w.rateCents>10000000))fail(422,'Tarihli ücret geçersiz.');
      const result = { sourceId:label(w.sourceId, 128), workerName:label(w.workerName, 100),rateCents:w.rateCents,
        projectKey:label(w.projectKey, 128), workDate:validDate(w.workDate),
        start:label(w.start, 5), end:label(w.end, 5), breakMinutes:w.breakMinutes };
      if (minute(result.end) <= minute(result.start) ||
          minute(result.end) - minute(result.start) <= result.breakMinutes) fail(422, 'Çalışma saati geçersiz.');
      return result;
    });
    unique(workers.map(w => w.name), 'Aynı çalışan birden fazla gönderilemez.');
    unique(workers.map(w => w.userId), 'Bir kullanıcıya iki farklı çalışan bağlanamaz.');
    unique(projects.map(p => p.sourceKey), 'Aynı proje iki kez gönderilemez.');
    if(strictProjectIdentity){
      if(projects.some(p=>!/^[a-f0-9]{64}$/.test(p.sourceKey)))fail(422,'Proje kimliği geçersiz.');
      unique(projects.map(p=>projectIdentity(p.code,p.customerName,p.name)), 'Aynı proje kimliği iki kez gönderilemez.');
    }
    unique(work.map(w => w.sourceId), 'Aynı çalışma kaynağı iki kez gönderilemez.');
    const projectKeys = new Set(projects.map(p => p.sourceKey));
    const workerNames = new Set(workers.map(w => w.name));
    for (const w of work) if (!projectKeys.has(w.projectKey) || !workerNames.has(w.workerName)) fail(422, 'Çalışmanın çalışanı veya projesi listede yok.');
    const outcome = await mutate(req, true, async (c, admin) => {
      await assertLegacyWorkProtocol(c);
      const stamp = nowIso();
      for (const w of workers) {
        const user = await c.one('SELECT id,active FROM users WHERE id=?', [w.userId]);
        const old = await c.one('SELECT source_worker FROM apk_worker_links WHERE user_id=?', [w.userId]);
        if (!user||(!user.active&&old?.source_worker!==w.name)) fail(422, 'Bir çalışan hesabı bulunamadı veya yeni bağlantı için kapalı.');
        if (old && old.source_worker !== w.name) fail(409, 'Kullanıcı başka bir Werkbon çalışanına bağlı. Eşleştirmeyi kontrol edin.');
        const other = await c.one('SELECT user_id FROM apk_worker_links WHERE source_worker=?', [w.name]);
        if (other && other.user_id !== w.userId) fail(409, 'Werkbon çalışanı başka bir hesaba bağlı. Eşleştirmeyi kontrol edin.');
        await c.execute('INSERT INTO apk_worker_links(user_id,source_worker,rate_cents,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE rate_cents=VALUES(rate_cents),updated_at=VALUES(updated_at)',
          [w.userId,w.name,w.rateCents,stamp]);
        await publishWorkerDefaults(c,w.userId,w.workDefaults,stamp);
      }
      const projectIds=await upsertApkProjects(c,projects,strictProjectIdentity,stamp,strictProjectIdentity&&input.catalogComplete===true,input.automatic===true);
      await replaceCustomerWorkflows(c,customerWorkflows,stamp,input.automatic===true);
      // Preserve submitted/unapproved web work. APK snapshots are replaceable,
      // and the transaction rolls back on ANY error.
      // Keep original wage snapshots for existing source IDs when hourly rates change.
      const previous = await c.query('SELECT source_id,user_id,rate_cents FROM apk_work');
      const included=new Set(workers.map(w=>w.userId));
      if(previous.some(r=>!included.has(r.user_id)))fail(409,'Geçmişi olan çalışan aktarım listesinde yok. Eski kayıtlar korunuyor.');
      const historicalRates = new Map(previous.map(r => [r.source_id,r.rate_cents]));
      await c.execute('DELETE FROM apk_work');
      const userIds = new Map(workers.map(w => [w.name,w.userId]));
      const rates = new Map(workers.map(w => [w.name,w.rateCents]));
      await guardCorrectedSnapshot(c,work,userIds,projectIds);
      for (const w of work) {
        await c.execute('INSERT INTO apk_work(source_id,user_id,project_id,work_date,`start`,`end`,break_minutes,rate_cents,updated_at) VALUES(?,?,?,?,?,?,?,?,?)',
          [w.sourceId,userIds.get(w.workerName),projectIds.get(w.projectKey),w.workDate,w.start,w.end,w.breakMinutes,historicalRates.get(w.sourceId) ?? w.rateCents ?? rates.get(w.workerName),stamp]);
      }
      await db.audit(c, admin.id, 'apk_catalog_synced', admin.id, { workers: workers.length, projects: projects.length, work: work.length });
      return { ok:true, workers:workers.length, projects:projects.length, work:work.length, projectLinks: [...projectIds].map(([sourceKey, id]) => ({sourceKey, id})) };
    });
    res.json(outcome);
  });

  // Logged-in employees can read only their own rate, hours and earnings.
  read('get', '/api/worker-report', false, async (_req, user) => {
    const link = await db.one('SELECT rate_cents FROM apk_worker_links WHERE user_id=?', [user.id]);
    const snapshot = await db.query('SELECT a.source_id,a.work_date,a.`start`,a.`end`,a.break_minutes,a.rate_cents,a.earned_cents,a.project_id,p.code AS project_code,p.name AS project_name,p.city AS project_city FROM apk_work a JOIN projects p ON p.id=a.project_id WHERE a.user_id=? ORDER BY a.work_date DESC,a.`start` DESC LIMIT 10000', [user.id]);
    const site = await db.query('SELECT e.id,e.work_date,e.`start`,e.`end`,e.break_minutes,e.status,e.approved_by,e.approved_at,e.rejection_reason,e.project_id,p.code AS project_code,p.name AS project_name,p.city AS project_city FROM entries e JOIN projects p ON p.id=e.project_id WHERE e.user_id=? ORDER BY e.work_date DESC,e.`start` DESC LIMIT 2000', [user.id]);
    const reflected=new Map();
    for(const a of await db.query("SELECT DISTINCT a.entity_id,a.action FROM audit a JOIN entries e ON e.id=a.entity_id WHERE e.user_id=? AND a.action IN ('apk_owner_work_received','apk_owner_work_changed')",[user.id])){
      reflected.set(a.entity_id,reflected.get(a.entity_id)===true||a.action==='apk_owner_work_changed');
    }
    const importedIds = new Set(snapshot.map(r => r.source_id).filter(id => id.startsWith('team:')).map(id => id.slice(5)));
    const matchingWork = new Set(snapshot.map(r => [r.work_date,r.project_id,r.start,r.end,r.break_minutes].join('|')));
    const records = snapshot.map(r => ({ sourceId:r.source_id,workDate:r.work_date,start:r.start,end:r.end,
      breakMinutes:r.break_minutes,rateCents:r.rate_cents,earnedCents:r.earned_cents,projectCode:r.project_code,projectName:r.project_name,
      projectCity:r.project_city,projectId:r.project_id,status:'imported',kind:'werkbon' }));
    for (const r of site) if (r.status==='cancelled'||(!importedIds.has(r.id) && !matchingWork.has([r.work_date,r.project_id,r.start,r.end,r.break_minutes].join('|')))) records.push({
      sourceId:'team:' + r.id,workDate:r.work_date,start:r.start,end:r.end,breakMinutes:r.break_minutes,
      rateCents:link ? link.rate_cents : null,projectCode:r.project_code,projectName:r.project_name,
      projectCity:r.project_city,projectId:r.project_id,status:r.status,rejectionReason:r.rejection_reason,kind:r.status==='imported'&&reflected.has(r.id)?'werkbon':'site'
    });
    const policies=await projectWorkflowMap(db);
    const customerNames=new Map((await db.query('SELECT project_id,customer_name FROM apk_project_links')).map(r=>[r.project_id,r.customer_name]));
    const siteAuto=new Map(site.map(r=>[r.id,automaticImport(r)]));
    for(const record of records){
      if(record.sourceId.startsWith('team:')&&reflected.get(record.sourceId.slice(5))===true)record.apkAdjusted=true;
      const policy=policies.get(record.projectId);
      record.projectCustomerName=customerNames.get(record.projectId)||'';
      if(record.kind==='site')record.automaticImport=siteAuto.get(record.sourceId.slice(5))===true;
      record.signatureRequired=policy?Boolean(Number(policy.signature_required)):null;
    }
    records.sort((a,b) => b.workDate.localeCompare(a.workDate) || b.start.localeCompare(a.start));
    return { rateCents:link ? link.rate_cents : null, records, unmapped:await listRequests(db,{userId:user.id}) };
  });

  read('get','/api/admin/entry-drafts',true,async()=>({entries:await mapRows(db,"SELECT * FROM entries WHERE status='draft' ORDER BY work_date DESC,`start` DESC LIMIT 200",[],entryJson)}));
  write('post','/api/admin/entries',schemas.adminEntryCreate,true,async(_req,p,c,admin)=>{
    const worker=await c.one('SELECT * FROM users WHERE id=? AND active=1',[p.workerId]);
    if(!worker)fail(422,'Etkin çalışan hesabı seçin.');
    // Use the ordinary entry validation and retry-safe client ID; record the actual manager as actor.
    return saveEntry({params:{}},{...p,status:'submitted',receiptIds:[],revision:null},c,worker,'',admin.id);
  });
  read('get','/api/correction-requests',false,async(_req,user)=>listStaffCorrections(db,user.id));
  write('post','/api/correction-requests',staffCorrectionSchemas.create,false,async(_req,p,c,user)=>requestStaffCorrection(c,db,user,p));
  read('get','/api/admin/correction-requests/:id',true,req=>pendingStaffCorrection(db,req.params.id));
  read('get','/api/admin/correction-requests/:id/target',true,async(req,admin)=>{
    const request=await db.one('SELECT * FROM staff_correction_requests WHERE id=?',[req.params.id]);
    if(!request)fail(404,'Düzeltme talebi bulunamadı.');
    const receipt=request.target_type==='receipt';
    const target=await owned(db,receipt?'receipts':'entries',request.target_id,admin);
    if(target.user_id!==request.user_id)fail(409,'Talebin kayıt bağlantısı değişti.');
    return {receipt,record:await (receipt?receiptJson:entryJson)(db,target)};
  });
  write('post','/api/admin/correction-requests/:id/decision',staffCorrectionSchemas.decide,true,
    async(req,p,c,admin)=>decideStaffCorrection(c,db,admin,req.params.id,p));
  read('get', '/api/admin/pending', true, async () => ({ entries: await mapRows(db, "SELECT * FROM entries WHERE status='submitted' ORDER BY work_date,`start`", [], entryJson), receipts: await mapRows(db, "SELECT * FROM receipts WHERE status='submitted' ORDER BY receipt_date", [], receiptJson), alerts: (await listReminders(db)).alerts, unmapped:await listRequests(db), correctionRequests:(await listStaffCorrections(db)).requests }));
  read('get','/api/admin/entries/:id',true,async(req)=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Bekleyen çalışma kaydı bulunamadı.');
    const row=await db.one("SELECT * FROM entries WHERE id=? AND status='submitted'",[req.params.id]);
    if(!row)fail(404,'Bekleyen çalışma kaydı bulunamadı.');
    return {entry:await entryJson(db,row)};
  });
  read('get','/api/admin/entries/:id/werkbon',true,async(req)=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Werkbon kaydı bulunamadı.');
    const row=await db.one("SELECT * FROM entries WHERE id=? AND status IN ('approved','imported')",[req.params.id]);
    if(!row)fail(404,'Werkbon kaydı bulunamadı veya durumu değişti.');
    return {entry:await entryJson(db,row)};
  });
  write('post','/api/admin/whatsapp-work/:id/map',schemas.mapWhatsAppWork,true,async(req,p,c,admin)=>mapRequest(c,db,admin,req.params.id,p,saveEntry));
  write('post','/api/admin/whatsapp-work/:id/cancel',schemas.rejection,true,async(req,p,c,admin)=>cancelRequest(c,db,admin,req.params.id,p));
  read('get','/api/admin/entry-review-projects',true,async()=>({projects:await db.query("SELECT p.id,p.code,p.name,p.city,COALESCE(l.customer_name,'') AS customerName FROM projects p LEFT JOIN apk_project_links l ON l.project_id=p.id WHERE p.active=1 ORDER BY p.city,p.name,p.id")}));
  read('get','/api/admin/entry-review-history',true,async()=>({entries:await mapRows(db,"SELECT * FROM entries WHERE status IN ('rejected','cancelled') ORDER BY updated_at DESC,id LIMIT 200",[],entryJson),unmapped:await listRequests(db,{history:true})}));
  read('get','/api/admin/entries/:id/correction',true,async(req,admin)=>{
    await owned(db,'entries',req.params.id,admin);
    return {correction:await pendingCorrection(db,req.params.id)};
  });
  write('post','/api/admin/entries/:id/prepare-correction',schemas.workCorrection,true,async(req,p,c,admin)=>{
    await assertLegacyWorkProtocol(c);
    const row=await owned(c,'entries',req.params.id,admin);
    return {correction:await prepareCorrection(c,db,admin,row,p)};
  });
  read('get','/api/admin/work-corrections/:id',true,async(req)=>{
    const row=await db.one('SELECT * FROM work_corrections WHERE id=?',[req.params.id]);
    if(!row)fail(404,'Düzeltme bulunamadı.');
    return {correction:decodeCorrection(row)};
  });
  write('post','/api/admin/work-corrections/:id/complete',schemas.revision,true,async(req,p,c,admin)=>{
    await assertLegacyWorkProtocol(c);
    return completeCorrection(c,db,config,admin,req.params.id,p.revision);
  });
  write('put','/api/admin/entries/:id',schemas.adminEntryEdit,true,async(req,p,c,admin)=>{
    const row=await owned(c,'entries',req.params.id,admin);
    if(!['draft','submitted','rejected'].includes(row.status)||row.revision!==p.revision)fail(409,'Kayıt değişti veya aktarım sürecine girdi. Yenileyin.');
    await validateReviewWork(c,row,p);
    if(await c.one('SELECT 1 FROM entry_receipts e JOIN receipts r ON r.id=e.receipt_id WHERE e.entry_id=? AND r.confirmed=0 LIMIT 1',[row.id]))fail(422,'Bağlı fişleri önce doğrulayın.');
    await c.execute("UPDATE entries SET work_date=?,project_id=?,`start`=?,`end`=?,break_minutes=?,note=?,status='submitted',rejection_reason='',revision=revision+1,updated_at=? WHERE id=?",
      [p.workDate,p.projectId,p.start,p.end,p.breakMinutes,p.note,nowIso(),row.id]);
    // Attached receipt ownership and employee identity remain unchanged.
    await db.audit(c,admin.id,'entry_manager_edited',row.id,{before:{workDate:row.work_date,projectId:row.project_id,start:row.start,end:row.end,breakMinutes:row.break_minutes},after:{workDate:p.workDate,projectId:p.projectId,start:p.start,end:p.end,breakMinutes:p.breakMinutes}});
    await cancelObsolete(c,row.user_id,p.workDate);
    if(row.work_date!==p.workDate)await cancelObsolete(c,row.user_id,row.work_date);
    return {entry:await entryJson(c,await c.one('SELECT * FROM entries WHERE id=?',[row.id]))};
  });
  write('post','/api/admin/entries/:id/cancel',schemas.rejection,true,async(req,p,c,admin)=>{
    const row=await owned(c,'entries',req.params.id,admin);
    if(row.revision!==p.revision||!['draft','submitted','rejected'].includes(row.status))fail(409,'Yalnızca taslak, bekleyen veya iade edilmiş kayıt burada iptal edilebilir.');
    const updated=await cancelWork(c,row,admin,nonBlank(p.reason),'entry_cancelled');
    await enqueueWorkflowNotification(c,config,updated,'cancelled');
    return {entry:await entryJson(c,updated)};
  });
  // Reserve the exact submitted revision after the new APK checks its ledger and confirmed bindings.
  write('post','/api/admin/entries/:id/prepare-import',schemas.autoImportPrepare,true,async(req,p,c,admin)=>{
    const row=await owned(c,'entries',req.params.id,admin);
    if(row.status!=='submitted'||row.revision!==p.revision||!row.end)
      fail(409,'Kayıt değişti veya aktarım için hazır değil.');
    if(row.work_date>todayAmsterdam())fail(422,'Gelecekteki çalışma otomatik aktarılmaz.');
    if(row.user_id!==p.workerId||! /^[a-f0-9]{64}$/.test(p.projectKey))
      fail(409,'Çalışan veya proje bağlantısı değişti.');
    const worker=await c.one('SELECT l.source_worker FROM apk_worker_links l JOIN users u ON u.id=l.user_id WHERE l.user_id=? AND u.active=1',[row.user_id]);
    const project=await c.one('SELECT l.project_id FROM apk_project_links l JOIN projects p ON p.id=l.project_id WHERE l.source_key=? AND p.active=1',[p.projectKey]);
    if(!worker||worker.source_worker!==p.workerName||!project||project.project_id!==row.project_id)
      fail(409,'Kesin çalışan/proje bağlantısı olmadan otomatik aktarım yapılamaz.');
    await validateReviewWork(c,row,{workDate:row.work_date,projectId:row.project_id,start:row.start,end:row.end,breakMinutes:Number(row.break_minutes)});
    if(await c.one('SELECT 1 FROM entry_receipts e JOIN receipts r ON r.id=e.receipt_id WHERE e.entry_id=? AND r.confirmed=0 LIMIT 1',[row.id]))
      fail(422,'Bağlı fişleri önce doğrulayın.');
    const stamp=nowIso();
    await c.execute("UPDATE entries SET status='approved',approved_by=NULL,approved_at=?,updated_at=? WHERE id=?",[stamp,stamp,row.id]);
    await db.audit(c,admin.id,'entry_auto_import_prepared',row.id,{revision:p.revision});
    return {entry:await entryJson(c,await c.one('SELECT * FROM entries WHERE id=?',[row.id]))};
  });
  write('post','/api/admin/entries/:id/complete-import',schemas.revision,true,async(req,p,c,admin)=>{
    const row=await owned(c,'entries',req.params.id,admin);
    if(row.revision!==p.revision||!automaticImport(row))
      fail(409,'Aktarım sürümü değişti; kaydı yeniden kontrol edin.');
    if(row.status==='imported')return {entry:await entryJson(c,row)};
    const stamp=nowIso();
    await c.execute("UPDATE entries SET status='imported',imported_at=COALESCE(imported_at,?),updated_at=? WHERE id=?",[stamp,stamp,row.id]);
    const updated=await c.one('SELECT * FROM entries WHERE id=?',[row.id]);
    await db.audit(c,admin.id,'entry_auto_import_completed',row.id,{revision:p.revision});
    await enqueueWorkflowNotification(c,config,updated,'approved');
    return {entry:await entryJson(c,updated)};
  });
  write('post', '/api/admin/entries/:id/approve', schemas.revision, true, async (req, p, c, admin) => {
    const row = await owned(c, 'entries', req.params.id, admin);
    if (row.revision !== p.revision) fail(409, 'Kayıt değişti. Yeniden kontrol edin.');
    if (['approved', 'imported'].includes(row.status)) return { entry: await entryJson(c, row) };
    if (row.status !== 'submitted' || !row.end) fail(409, 'Yalnızca tamamlanıp gönderilmiş kayıt onaylanabilir.');
    await validateReviewWork(c,row,{workDate:row.work_date,projectId:row.project_id,start:row.start,end:row.end,breakMinutes:row.break_minutes});
    await c.execute("UPDATE entries SET status='approved',approved_by=?,approved_at=?,updated_at=? WHERE id=?", [admin.id, nowIso(), nowIso(), row.id]);
    await db.audit(c, admin.id, 'entry_approved', row.id, { revision: p.revision });
    const updated=await c.one('SELECT * FROM entries WHERE id=?',[row.id]);
    await enqueueWorkflowNotification(c,config,updated,'approved');
    return {entry:await entryJson(c,updated)};
  });
  write('post', '/api/admin/entries/:id/reject', schemas.rejection, true, async (req, p, c, admin) => {
    const row = await owned(c, 'entries', req.params.id, admin);
    if (row.revision !== p.revision || row.status !== 'submitted') fail(409, 'Kayıt değişti veya aktarım sürecine girdi.');
    const reason = nonBlank(p.reason);
    await c.execute("UPDATE entries SET status='rejected',rejection_reason=?,revision=revision+1,updated_at=? WHERE id=?", [reason, nowIso(), row.id]);
    await db.audit(c, admin.id, 'entry_rejected', row.id, { reason });
    const updated=await c.one('SELECT * FROM entries WHERE id=?',[row.id]);
    await enqueueWorkflowNotification(c,config,updated,'returned');
    return {entry:await entryJson(c,updated)};
  });
  // Read-only, coherent receipt inventory, including cancelled and unexported rows.
  read('get','/api/admin/receipts/reconciliation',true,req=>mutate(req,true,c=>receiptReconciliation(c)));
  read('get','/api/admin/receipts/:id/reconciliation',true,req=>mutate(req,true,c=>receiptReconciliation(c,req.params.id)));
  // Manager APK only: resolve the exact source before preparing a local correction.
  read('get','/api/admin/receipts/:id/werkbon',true,async(req,admin)=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Fiş bulunamadı.');
    return receiptCorrectionLookup(db,await owned(db,'receipts',req.params.id,admin));
  });
  read('get','/api/admin/receipts/:id/corrections/:revision',true,async(req)=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Fiş bulunamadı.');
    if(!/^[1-9][0-9]{0,9}$/.test(req.params.revision))fail(422,'Fiş düzeltme sürümü geçersiz.');
    // Reuse the domain transaction lock, with only SELECTs in this handler.
    return mutate(req,true,async(c,admin)=>
      readReceiptCorrection(c,await owned(c,'receipts',req.params.id,admin),Number(req.params.revision)));
  });
  write('post','/api/admin/receipts/:id/prepare-correction',receiptCorrectionSchema,true,async(req,p,c,admin)=>{
    const row=await owned(c,'receipts',req.params.id,admin);
    return {correction:await prepareReceiptCorrection(c,db,admin,row,p)};
  });
  write('post','/api/admin/receipts/:id/abandon-correction',receiptCorrectionSchema,true,async(req,p,c,admin)=>
    abandonReceiptCorrection(c,db,admin,await owned(c,'receipts',req.params.id,admin),p));
  write('post','/api/admin/receipt-corrections/:id/complete',schemas.revision,true,async(req,p,c,admin)=>
    completeReceiptCorrection(c,db,admin,req.params.id,p.revision));
  write('post', '/api/admin/receipts/:id/approve', schemas.revision, true, async (req, p, c, admin) => {
    const row = await owned(c, 'receipts', req.params.id, admin);
    if (row.revision !== p.revision) fail(409, 'Fiş değişti. Yeniden kontrol edin.');
    if (['approved', 'imported'].includes(row.status)) return { receipt: await receiptJson(c, row) };
    if (!row.confirmed || row.amount_cents === null || !row.receipt_date || !row.project_id || row.status !== 'submitted') fail(409, 'Fiş tutarı, tarihi ve projesi doğrulanmalı.');
    await c.execute("UPDATE receipts SET status='approved',approved_by=?,updated_at=? WHERE id=?", [admin.id, nowIso(), row.id]);
    await db.audit(c, admin.id, 'receipt_approved', row.id);
    return { receipt: await receiptJson(c, await c.one('SELECT * FROM receipts WHERE id=?', [row.id])) };
  });
  read('get', '/api/admin/export', true, async req => {
    const statuses = boolQuery(req.query.includeImported) ? "('approved','imported')" : "('approved')";
    return { entries: await mapRows(db, 'SELECT * FROM entries WHERE status IN ' + statuses + ' ORDER BY work_date,`start`', [], entryJson), receipts: await mapRows(db, 'SELECT * FROM receipts WHERE status IN ' + statuses + " AND NOT EXISTS (SELECT 1 FROM receipt_corrections c WHERE c.receipt_id=receipts.id AND c.state='prepared') ORDER BY receipt_date", [], receiptJson) };
  });
  write('post', '/api/admin/import-ack', schemas.ack, true, async (_req, p, c, admin) => {
    for (const [table, ids] of [['entries', p.entryIds], ['receipts', p.receiptIds]]) for (const id of new Set(ids)) {
      const row = await owned(c, table, id, admin);
      if (!['approved', 'imported'].includes(row.status)) fail(409, 'Onaylanmamış kayıt aktarılmış işaretlenemez.');
      if(table==='entries'&&automaticImport(row))fail(409,'Otomatik aktarım için güncel APK sürümü ve kayıt sürümü gerekli.');
      if(table==='receipts'&&await c.one("SELECT 1 FROM receipt_corrections WHERE receipt_id=? AND state IN ('prepared','completed') LIMIT 1",[id]))fail(409,'Düzeltilen fiş için eski aktarım onayı kullanılamaz.');
      await c.execute(`UPDATE ${table} SET status='imported',imported_at=COALESCE(imported_at,?),updated_at=? WHERE id=?`, [nowIso(), nowIso(), id]);
      await db.audit(c, admin.id, 'import_ack', id);
    }
    return { ok: true };
  });
  // Read-only readiness and actual pilot processing counts. Never return tokens,
  // phone numbers, confirmation codes, raw messages or reply bodies.
  read('get','/api/admin/whatsapp-connection-check',true,async()=>checkWhatsAppConnection(await activeCompanyWhatsApp(db,config),whatsappCheckFetch));
  read('get','/api/admin/whatsapp-company-sender',true,()=>companyWhatsAppSenders(db,config,whatsappCheckFetch));
  app.put('/api/admin/whatsapp-company-sender',async(req,res)=>{
    await getUser(req,db,true);
    const {id}=body(req.body,{id:{type:'string',min:1,max:40}});
    const number=await verifyCompanySender(config,id,whatsappCheckFetch);
    await mutate(req,true,(c,admin)=>selectCompanySender(c,db,config,admin,id));
    res.json({activeId:id,number});
  });
  read('get','/api/admin/whatsapp-status',true,async()=>{
    const active=await activeCompanyWhatsApp(db,config);
    const phones=pilotPhones(config);
    const checks={
      publicHttps:config.publicUrl.startsWith('https://'),
      tokenPresent:Boolean(config.whatsappToken),
      senderIdValid:/^\d{1,40}$/.test(active.whatsappPhoneId),
      graphVersionValid:/^v\d+\.\d+$/.test(config.whatsappGraphVersion),
      secretPresent:Boolean(config.whatsappAppSecret),
      verifyTokenPresent:Boolean(config.whatsappVerifyToken),
      pilotPhoneValid:phones.length>0,
    };
    const matched=[];
    for(const phone of phones){
      const owners=await db.query('SELECT u.role,u.active,u.whatsapp_opt_in,u.preferred_language,l.user_id AS apk_link FROM users u LEFT JOIN apk_worker_links l ON l.user_id=u.id WHERE u.phone=? AND u.active=1 LIMIT 2',[phone]);
      if(owners.length===1&&(owners[0].role==='employee'||owners[0].apk_link)&&!!owners[0].active)matched.push(owners[0]);
    }
    const consenting=matched.filter(u=>!!u.whatsapp_opt_in);
    const pilotEmployee=phones.length>0&&matched.length===phones.length;
    const cutoff=new Date(Date.now()-86400000).toISOString();
    const counts=await db.query('SELECT state,COUNT(*) AS n,MAX(created_at) AS latest FROM whatsapp_incoming WHERE created_at>=? GROUP BY state',[cutoff]);
    const workers=await db.query("SELECT preferred_language,COUNT(*) AS n FROM users WHERE active=1 AND role='employee' AND whatsapp_opt_in=1 GROUP BY preferred_language");
    const workflowCounts=await db.query('SELECT status,COUNT(*) AS n FROM workflow_notifications WHERE created_at>=? GROUP BY status',[cutoff]);
    return {checks,assistantEnabled:!!config.whatsappAssistantEnabled,assistantConfigured:!!active.whatsappAssistantReady,
      pilotEmployee,pilotConsent:pilotEmployee&&consenting.length===phones.length,
      pilotLanguage:phones.length===1&&pilotEmployee?matched[0].preferred_language:null,
      pilotCount:phones.length,pilotMatchedCount:matched.length,pilotConsentCount:consenting.length,
      remindersEnabled:!!config.outboundEnabled,remindersConfigured:whatsappReady(),
      workflowEnabled:!!config.whatsappWorkflowEnabled&&!!config.outboundEnabled,workflowConfigured:workflowReady(config),
      workReceivedEnabled:!!config.whatsappWorkReceivedEnabled&&!!config.outboundEnabled,workReceivedConfigured:workReceivedReady(config),
      weeklyMissingEnabled:!!config.whatsappWeeklyMissingEnabled&&!!config.outboundEnabled,weeklyMissingConfigured:weeklyMissingReady(config),
      leaveDecisionEnabled:!!config.whatsappLeaveDecisionEnabled&&!!config.outboundEnabled,leaveDecisionConfigured:leaveDecisionReady(config),
      leaveRequestEnabled:!!config.whatsappLeaveRequestEnabled&&!!config.outboundEnabled,leaveRequestConfigured:leaveRequestReady(config),
      leaveRequestRecipientReady:await leaveRequestRecipientReady(db,config),
      correctionRequestEnabled:!!config.whatsappCorrectionRequestEnabled&&!!config.outboundEnabled,
      correctionRequestConfigured:correctionRequestReady(config),
      signatureReceivedEnabled:!!config.whatsappSignatureReceivedEnabled&&!!config.outboundEnabled,
      signatureReceivedConfigured:signatureReceivedReady(config),
      managerWorkEnabled:!!config.whatsappManagerWorkEnabled&&!!config.outboundEnabled,
      managerWorkConfigured:managerWorkReady(config),
      managerMissingEnabled:!!config.whatsappManagerMissingEnabled&&!!config.outboundEnabled,
      managerMissingConfigured:managerMissingReady(config),
      managerSummariesEnabled:managerSummariesEnabled(config),
      managerDailyConfigured:managerSummaryReady(config,'daily'),
      managerSummaryRecipientReady:await managerSummaryRecipientReady(db,config),
      managerWeeklyConfigured:managerSummaryReady(config,'weekly'),
      workflowLast24Hours:workflowCounts.map(r=>({state:r.status,count:Number(r.n)})),
      languages:['tr','nl','ro','en','fr','de','bg'].map(code=>({code,templateConfigured:!!reminderTemplate(config,{preferred_language:code}),workflowTemplateConfigured:!!workflowTemplate(config,{preferred_language:code}),
        workReceivedTemplateConfigured:!!workReceivedTemplate(config,{preferred_language:code}),
        weeklyMissingTemplateConfigured:!!weeklyMissingTemplate(config,{preferred_language:code}),
        leaveDecisionTemplateConfigured:!!leaveDecisionTemplate(config,{preferred_language:code}),
        leaveRequestTemplateConfigured:!!leaveRequestTemplate(config,{preferred_language:code}),
        correctionRequestTemplateConfigured:!!correctionRequestTemplate(config,{preferred_language:code}),
        signatureReceivedTemplateConfigured:!!signatureReceivedTemplate(config,{preferred_language:code}),
        managerWorkTemplateConfigured:!!managerWorkTemplate(config,{preferred_language:code}),
        managerMissingTemplateConfigured:!!managerMissingTemplate(config,{preferred_language:code}),
        consentingWorkers:Number(workers.find(r=>r.preferred_language===code)?.n||0)})),
      last24Hours:counts.map(r=>({state:r.state,count:Number(r.n),latest:r.latest}))};
  });
  write('put','/api/admin/whatsapp-delivery-test/conflict/:id',schemas.empty,true,
    (req,_p,c,admin)=>closeUnusedPhoneConflict(c,db,admin.id,req.params.id));
  const testRoute='/api/admin/whatsapp-delivery-test', messageRoute='/api/admin/whatsapp-company-message';
  read('get',testRoute,true,async(_req,admin)=>
    listDeliveryTestRecipients(db,await activeCompanyWhatsApp(db,config),admin.id));
  read('get',messageRoute,true,async(_req,admin)=>
    listCompanyMessageRecipients(db,await activeCompanyWhatsApp(db,config),admin.id));
  for(const [route,manual] of [[testRoute,false],[messageRoute,true]]){
    read('get',route+'/:id',true,(req,admin)=>readDeliveryTest(db,admin.id,req.params.id,manual));
    app.post(route,async(req,res)=>{
      const admin=await getUser(req,db,true);
      const input=body(req.body,{
        requestId:{type:'string',min:32,max:32},recipientId:{type:'string',min:32,max:32},
        ...(manual?{senderId:{type:'string',min:1,max:40},message:{type:'string',min:1,max:1000}}:{})
      });
      if(manual&&!input.message.trim())fail(422,'Mesaj yazın.');
      const {active,payload}=await mutate(req,true,async(c,current)=>{
        const active=await activeCompanyWhatsApp(c,config);
        const text=manual?{senderId:input.senderId,message:input.message.trim()}:null;
        const payload=await prepareDeliveryTest(c,db,active,current,input.requestId,input.recipientId,text);
        return {active,payload};
      });
      if(payload){
        const outcome=await deliverExplicitWhatsApp(active,payload,whatsappTestFetch);
        await recordDeliveryTest(db,admin.id,input.requestId,outcome,manual);
      }
      res.json(await readDeliveryTest(db,admin.id,input.requestId,manual));
    });
  }
  read('get','/api/admin/whatsapp-window',true,async()=>readWhatsAppWindow(db,todayAmsterdam()));
  write('put','/api/admin/whatsapp-window',whatsappWindowSchema,true,async(_req,p,c,admin)=>{
    const stamp=nowIso();
    return saveWhatsAppWindow(c,db,admin,p,todayAmsterdam(new Date(stamp)),stamp);
  });
  read('get','/api/admin/whatsapp-weekly-missing',true,async()=>readWeeklyMissing(db,config,todayAmsterdam()));
  write('put','/api/admin/whatsapp-weekly-missing',weeklyMissingSchema,true,async(_req,p,c,admin)=>{
    const stamp=nowIso();
    return saveWeeklyMissing(c,db,admin,p,todayAmsterdam(new Date(stamp)),stamp);
  });
  read('get','/api/admin/whatsapp-manager-summaries',true,async()=>readManagerSummaries(db,todayAmsterdam()));
  write('put','/api/admin/whatsapp-manager-summaries/:mode',managerSummarySchema,true,async(req,p,c,admin)=>{
    const stamp=nowIso();
    return saveManagerSummary(c,db,admin,req.params.mode,p,todayAmsterdam(new Date(stamp)),stamp);
  });
  read('get','/api/admin/whatsapp-manager-summary/:id',true,async(req,admin)=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Firma özeti bulunamadı.');
    return readLinkedManagerSummary(db,admin,req.params.id);
  });
  read('get','/api/admin/whatsapp-event-settings/:scope',true,async req=>readWhatsAppEventSettings(db,req.params.scope));
  write('put','/api/admin/whatsapp-event-settings/:scope',whatsAppEventSettingsSchema,true,async(req,p,c,admin)=>
    saveWhatsAppEventSettings(c,db,admin,req.params.scope,p,nowIso()));
  read('get','/api/admin/whatsapp-templates/:locale',true,async req=>listTemplateDrafts(db,config,req.params.locale));
  write('put','/api/admin/whatsapp-templates/:locale/:kind',templateDraftSchema,true,async(req,p,c,admin)=>{
    const {locale,kind}=req.params;
    await saveTemplateDraft(c,db,admin,kind,locale,p,nowIso());
    return listTemplateDrafts(c,config,locale);
  });
  read('get', '/api/admin/reminder-schedules', true, async () =>
    db.transaction(c=>listScheduleSettings(c,todayAmsterdam())));
  write('put', '/api/admin/reminder-schedules/:scope', schemas.reminderSchedule, true, async (req,p,c,admin)=>{
    const scope=req.params.scope;
    if(scope!==DEFAULT_SCOPE&&!/^[a-f0-9]{32}$/.test(scope)) fail(404,'Çalışan bulunamadı.');
    const stamp=nowIso(), day=todayAmsterdam(new Date(stamp));
    const row=await saveReminderSchedule(c,scope,p,day,stamp);
    await db.audit(c,admin.id,'reminder_schedule_updated',scope,{revision:row.revision,effectiveFrom:row.effective_from});
    return listScheduleSettings(c,day);
  });
  read('get', '/api/admin/reminders', true, async () => listReminders(db));
  read('get','/api/admin/reminders/:id/alert',true,async req=>{
    if(!/^[a-f0-9]{32}$/.test(req.params.id))fail(404,'Eksik çalışma uyarısı bulunamadı.');
    const row=await db.one("SELECT r.*,u.name,u.phone FROM reminders r JOIN users u ON u.id=r.user_id WHERE r.id=? AND r.status='alert' AND r.resolved=0 AND r.due_at<=?",[req.params.id,nowIso()]);
    if(!row)fail(404,'Eksik çalışma uyarısı bulunamadı.');
    return {alert:reminderJson(row)};
  });
  write('post', '/api/admin/reminders/:id/resolve', schemas.empty, true, async (req, _p, c, admin) => {
    if (!await c.one('SELECT 1 FROM reminders WHERE id=?', [req.params.id])) fail(404, 'Uyarı bulunamadı.');
    await c.execute('UPDATE reminders SET resolved=1,updated_at=? WHERE id=?', [nowIso(), req.params.id]);
    await db.audit(c, admin.id, 'reminder_resolved', req.params.id);
    return { ok: true };
  });

  registerPeopleApis({app,db,config,read,write,getUser,mutate});
  registerManagerAppLinks(app,config);
  registerWhatsAppWebhooks(app, db, config, {saveEntry, assistantSender});
  if (config.staticDir) {
    const staticDir = path.resolve(config.staticDir);
    app.get('/', (_req, res) => res.set('Cache-Control', 'no-cache').sendFile(path.join(staticDir, 'index.html')));
    // Deliberately publish only product assets, never a deployment env/config/test file.
    for (const asset of ['app.js', 'staff-ui.js', 'runtime-check.js', 'format.mjs', 'styles.css', 'legal.css', 'privacy.html', 'data-deletion.html', 'adm-logo.png', 'favicon.ico', 'manifest.webmanifest']) {
      app.get('/' + asset, async (_req, res, next) => {
        try {
          if (asset.endsWith('.mjs')) {
            // Some production MIME mappings send .mjs as text/plain. sendFile can
            // override a preceding res.type(), so serve this module as text/javascript.
            const source = await readFile(path.join(staticDir, asset), 'utf8');
            res.set('Cache-Control', 'no-store').type('text/javascript').send(source);
            return;
          }
          res.sendFile(path.join(staticDir, asset));
        } catch (error) { next(error); }
      });
    }
  }
  app.use((_req, res) => res.status(404).json({ detail: 'Sayfa bulunamadı.' }));
  app.use((error, _req, res, _next) => {
    if (res.headersSent) return;
    // sendFile errors can contain the hosting account's absolute filesystem path.
    // A public missing asset should disclose only that the page is unavailable.
    if (['ENOENT', 'ENOTDIR', 'EACCES'].includes(error.code)) return res.status(404).json({ detail: 'Sayfa bulunamadı.' });
    if (error.type === 'entity.too.large') return res.status(413).json({ detail: 'Dosya en fazla 8 MB olmalı.' });
    if (error.type === 'entity.parse.failed') return res.status(422).json({ detail: 'JSON okunamadı.' });
    if (error.code === 'ER_DUP_ENTRY' || error.code === 'ER_NO_REFERENCED_ROW_2') return res.status(409).json({ detail: 'Kayıt zaten var veya ilişkili bilgi eksik.' });
    if (error.code === 'ER_LOCK_DEADLOCK' || error.code === 'ER_LOCK_WAIT_TIMEOUT') return res.status(409).json({ detail: 'Kayıt başka bir işlemde güncelleniyor. Yenileyip tekrar deneyin.' });
    const status = error.status || error.statusCode;
    if (status >= 400 && status < 500) return res.status(status).json({ detail: error.message || 'İstek tamamlanamadı.' });
    // No bodies, tokens, OCR text, SQL parameters or credential-bearing URLs enter logs.
    console.error('ADM API request failed:', error.code || error.name || 'Error');
    return res.status(503).json({ detail: 'İşlem tamamlanamadı. Kaydı yenileyip tekrar deneyin.' });
  });
  return app;
}
