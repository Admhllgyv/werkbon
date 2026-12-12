import path from 'node:path';
import fs from 'node:fs';
import {fileURLToPath} from 'node:url';
import {createRequire} from 'node:module';
import {normalizeUsername} from './auth.mjs';
import {pilotPhones} from './whatsapp-scope.mjs';
import {parseMailSenders} from './bestelling-mail.mjs';
import {parseTimewaxMappings} from './timewax.mjs';
import {parseTimewaxPilotWorkers} from './timewax-pilot.mjs';
import {parseReaderPreviewConfig} from './timewax-reader-preview.mjs';
import {parseObservationReaderConfig} from './timewax-observation-reader.mjs';
import {clockMinutes} from './reminder-schedule.mjs';

const root = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const require = createRequire(import.meta.url);
function integer(value, fallback, min, max, name) {
  if (value === undefined || value === '') return fallback;
  if (!/^\d+$/.test(String(value))) throw new Error(`${name} tam sayı olmalı.`);
  const parsed = Number(value);
  if (!Number.isSafeInteger(parsed) || parsed < min || parsed > max) throw new Error(`${name} ${min}–${max} aralığında olmalı.`);
  return parsed;
}
function flag(value, fallback = false) {
  if (value === undefined || value === '') return fallback;
  if (!['0', '1'].includes(String(value))) throw new Error('Aç/kapat ayarları 0 veya 1 olmalı.');
  return value === '1';
}
function languagePath() {
  try { return path.join(path.dirname(require.resolve('@tesseract.js-data/eng/package.json')), '4.0.0_best_int'); }
  catch { return path.join(root, 'ocr-data'); }
}
function managerSummaryTemplates(env,mode){
  return Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
    const key='WHATSAPP_MANAGER_'+mode.toUpperCase(),suffix=locale.toUpperCase();
    const name=env[key+'_TEMPLATE_'+suffix]||'',language=env[key+'_LANGUAGE_'+suffix]||'';
    if(!name&&!language)return [];
    if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
      throw new Error('WhatsApp firma özeti için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
    return [[locale,{name,language}]];
  }));
}

export function configFromEnv(env = process.env) {
  const publicUrl = (env.ADM_PUBLIC_URL || '').replace(/\/+$/, '');
  const insecure = flag(env.ADM_INSECURE_LOCAL_COOKIES);
  if (publicUrl) {
    const url = new URL(publicUrl);
    const local = ['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname);
    if (url.username || url.password || url.search || url.hash || url.pathname !== '/' ||
        (url.protocol !== 'https:' && !(insecure && local && url.protocol === 'http:'))) {
      throw new Error('ADM_PUBLIC_URL HTTPS site adresi olmalı; yol ve kullanıcı bilgisi içermemeli.');
    }
    if (insecure && !local) throw new Error('Güvensiz çerez ayarı yalnızca yerel denemede kullanılabilir.');
  }
  const config = {
    root,
    publicUrl,
    secureCookies: !insecure,
    sessionDays: integer(env.ADM_SESSION_DAYS, 7, 1, 30, 'ADM_SESSION_DAYS'),
    // Default is deliberately not "true": trust only a known reverse proxy topology.
    trustProxy: integer(env.ADM_TRUST_PROXY_HOPS, 0, 0, 3, 'ADM_TRUST_PROXY_HOPS'),
    port: integer(env.PORT, 3000, 1, 65535, 'PORT'),
    dbUrl: env.ADM_DB_URL || '',
    dbHost: env.DB_HOST || '127.0.0.1',
    dbPort: integer(env.DB_PORT, 3306, 1, 65535, 'DB_PORT'),
    dbUser: env.DB_USER || '',
    dbPassword: env.DB_PASSWORD || '',
    dbName: env.DB_NAME || '',
    dbTls: flag(env.DB_SSL),
    dbCa: env.DB_SSL_CA || '',
    dbPoolSize: integer(env.ADM_DB_POOL_SIZE, 4, 1, 10, 'ADM_DB_POOL_SIZE'),
    staticDir: env.ADM_STATIC_DIR ? path.resolve(env.ADM_STATIC_DIR) :
      fs.existsSync(path.join(root, 'public', 'index.html')) ? path.join(root, 'public') : path.resolve(root, '../team-service/static'),
    ocrEnabled: flag(env.ADM_OCR_ENABLED, true),
    ocrLangPath: env.ADM_OCR_LANG_PATH ? path.resolve(env.ADM_OCR_LANG_PATH) : languagePath(),
    ocrTimeoutMs: integer(env.ADM_OCR_TIMEOUT_MS, 45000, 1000, 60000, 'ADM_OCR_TIMEOUT_MS'),
    outboundEnabled: flag(env.ADM_OUTBOUND_ENABLED),
    whatsappManualTestEnabled: flag(env.ADM_WHATSAPP_MANUAL_TEST_ENABLED),
    whatsappTestTemplate: env.WHATSAPP_TEST_TEMPLATE?.trim() || 'hello_world',
    whatsappTestLanguage: env.WHATSAPP_TEST_LANGUAGE?.trim() || 'en_US',
    whatsappWorkflowEnabled: flag(env.ADM_WORKFLOW_NOTIFICATIONS_ENABLED),
    whatsappInvoiceReadyEnabled:flag(env.ADM_INVOICE_READY_ENABLED),
    whatsappInvoiceReadyAdmin:(env.ADM_INVOICE_READY_ADMIN||'').trim().toLowerCase(),
    whatsappInvoiceReadyTemplate:env.WHATSAPP_INVOICE_READY_TEMPLATE||'',
    whatsappInvoiceReadyLanguage:env.WHATSAPP_INVOICE_READY_LANGUAGE||'',
    whatsappWorkReceivedEnabled: flag(env.ADM_WORK_RECEIVED_NOTIFICATIONS_ENABLED),
    whatsappWeeklyMissingEnabled: flag(env.ADM_WEEKLY_MISSING_ENABLED),
    whatsappWeeklyMissingDay: integer(env.ADM_WEEKLY_MISSING_DAY,5,1,7,'ADM_WEEKLY_MISSING_DAY'),
    whatsappWeeklyMissingClock: env.ADM_WEEKLY_MISSING_CLOCK || '17:45',
    whatsappLeaveDecisionEnabled: flag(env.ADM_LEAVE_NOTIFICATIONS_ENABLED),
    whatsappLeaveRequestEnabled: flag(env.ADM_LEAVE_REQUEST_ALERTS_ENABLED),
    whatsappLeaveRequestAppLinks: flag(env.ADM_LEAVE_REQUEST_APP_LINKS_ENABLED),
    whatsappLeaveRequestAdmin: (env.ADM_LEAVE_REQUEST_ALERT_ADMIN||'').trim().toLowerCase(),
    whatsappCorrectionRequestEnabled:flag(env.ADM_CORRECTION_REQUEST_ALERTS_ENABLED),
    whatsappCorrectionRequestAppLinks:flag(env.ADM_CORRECTION_REQUEST_APP_LINKS_ENABLED),
    whatsappCorrectionRequestAdmin:(env.ADM_CORRECTION_REQUEST_ALERT_ADMIN||'').trim().toLowerCase(),
    whatsappSignatureReceivedEnabled:flag(env.ADM_SIGNATURE_RECEIVED_ALERTS_ENABLED),
    whatsappSignatureReceivedAppLinks:flag(env.ADM_SIGNATURE_RECEIVED_APP_LINKS_ENABLED),
    whatsappSignatureReceivedAdmin:(env.ADM_SIGNATURE_RECEIVED_ALERT_ADMIN||'').trim().toLowerCase(),
    whatsappManagerWorkEnabled:flag(env.ADM_MANAGER_WORK_ALERTS_ENABLED),
    whatsappManagerWorkAppLinks:flag(env.ADM_MANAGER_WORK_APP_LINKS_ENABLED),
    whatsappManagerWorkAdmin:(env.ADM_MANAGER_WORK_ALERT_ADMIN||'').trim().toLowerCase(),
    whatsappManagerMissingEnabled:flag(env.ADM_MANAGER_MISSING_ALERTS_ENABLED),
    whatsappManagerMissingAppLinks:flag(env.ADM_MANAGER_MISSING_APP_LINKS_ENABLED),
    whatsappManagerMissingAdmin:(env.ADM_MANAGER_MISSING_ALERT_ADMIN||'').trim().toLowerCase(),
    whatsappManagerSummariesEnabled:flag(env.ADM_MANAGER_SUMMARIES_ENABLED),
    whatsappManagerSummaryAppLinks:flag(env.ADM_MANAGER_SUMMARY_APP_LINKS_ENABLED),
    whatsappManagerSummaryAdmin:(env.ADM_MANAGER_SUMMARY_ADMIN||'').trim().toLowerCase(),
    whatsappManagerSummaryTemplates:{
      daily:managerSummaryTemplates(env,'daily'),
      weekly:managerSummaryTemplates(env,'weekly'),
    },
    whatsappSignatureEnabled: flag(env.ADM_SIGNATURE_REMINDERS_ENABLED),
    timewaxEnabled: flag(env.ADM_TIMEWAX_ENABLED),
    timewaxPilotEnabled:flag(env.ADM_TIMEWAX_PILOT_ENABLED),
    timewaxPilotWorkers:parseTimewaxPilotWorkers(env.ADM_TIMEWAX_PILOT_WORKERS||''),
    timewaxReaderPreview:parseReaderPreviewConfig(env),
    timewaxGoogleClientId: env.ADM_TIMEWAX_GOOGLE_CLIENT_ID||'',
    timewaxGoogleClientSecret: env.ADM_TIMEWAX_GOOGLE_CLIENT_SECRET||'',
    timewaxGoogleRefreshToken: env.ADM_TIMEWAX_GOOGLE_REFRESH_TOKEN||'',
    timewaxMappings: parseTimewaxMappings(env.ADM_TIMEWAX_MAPPINGS||''),
    bestellingMailEnabled: flag(env.ADM_BESTELLING_MAIL_ENABLED),
    bestellingAlertsEnabled: flag(env.ADM_BESTELLING_ALERTS_ENABLED),
    bestellingOwnerUsername: normalizeUsername(env.ADM_BESTELLING_OWNER_USERNAME),
    bestellingNotifyFrom: env.ADM_BESTELLING_NOTIFY_FROM||'',
    bestellingAlertTemplate: env.WHATSAPP_BESTELLING_TEMPLATE||'',
    bestellingAlertLanguage: env.WHATSAPP_BESTELLING_LANGUAGE||'',
    bestellingGmailClientId: env.ADM_BESTELLING_GMAIL_CLIENT_ID||'',
    bestellingGmailClientSecret: env.ADM_BESTELLING_GMAIL_CLIENT_SECRET||'',
    bestellingGmailRefreshToken: env.ADM_BESTELLING_GMAIL_REFRESH_TOKEN||'',
    bestellingMailSenders: parseMailSenders(env.ADM_BESTELLING_MAIL_SENDERS||''),
    signatureReminderClock: env.ADM_SIGNATURE_REMINDER_CLOCK || '14:30',
    whatsappAssistantEnabled: flag(env.ADM_WHATSAPP_ASSISTANT_ENABLED),
    whatsappDiagnostics: flag(env.ADM_WHATSAPP_DIAGNOSTICS),
    whatsappPilotPhone: env.WHATSAPP_PILOT_PHONE || '',
    whatsappPilotPhones: env.WHATSAPP_PILOT_PHONES || '',
    whatsappToken: env.WHATSAPP_TOKEN || '',
    whatsappPhoneId: env.WHATSAPP_PHONE_ID || '',
    whatsappCompanySenderIds: env.ADM_WHATSAPP_COMPANY_SENDER_IDS || '',
    whatsappTemplate: env.WHATSAPP_REMINDER_TEMPLATE || '',
    whatsappLanguage: env.WHATSAPP_LANGUAGE || 'tr',
    // Explicit, operator-verified template names and exact approved Meta language codes.
    whatsappLocaleTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale => {
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_REMINDER_TEMPLATE_'+suffix] || '';
      const language=env['WHATSAPP_REMINDER_LANGUAGE_'+suffix] || '';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp '+suffix+' şablon adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    // Status templates are separate from reminder templates and must be approved for their exact locale.
    whatsappWorkflowTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_WORKFLOW_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_WORKFLOW_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp durum şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappWorkReceivedTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_WORK_RECEIVED_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_WORK_RECEIVED_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp kayıt alındı şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappWeeklyMissingTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_WEEKLY_MISSING_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_WEEKLY_MISSING_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp haftalık eksik kayıt şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappLeaveDecisionTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_LEAVE_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_LEAVE_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp izin kararı şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappLeaveRequestTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_LEAVE_REQUEST_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_LEAVE_REQUEST_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp yeni izin talebi şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappCorrectionRequestTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_CORRECTION_REQUEST_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_CORRECTION_REQUEST_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp düzeltme talebi şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappSignatureReceivedTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_SIGNATURE_RECEIVED_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_SIGNATURE_RECEIVED_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp imza alındı şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappManagerWorkTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_MANAGER_WORK_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_MANAGER_WORK_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp yeni çalışma bildirimi için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    whatsappManagerMissingTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_MANAGER_MISSING_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_MANAGER_MISSING_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp eksik çalışma uyarısı için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    // Dedicated signature template: never repurpose an approval or ordinary time reminder.
    whatsappSignatureTemplates: Object.fromEntries(['tr','nl','ro','en','fr','de','bg'].flatMap(locale=>{
      const suffix=locale.toUpperCase();
      const name=env['WHATSAPP_SIGNATURE_TEMPLATE_'+suffix]||'';
      const language=env['WHATSAPP_SIGNATURE_LANGUAGE_'+suffix]||'';
      if(!name&&!language)return [];
      if(!/^[a-z0-9_]{1,512}$/.test(name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language)||language.split('_')[0]!==locale)
        throw new Error('WhatsApp imza şablonu için '+suffix+' adı ve aynı dile ait onaylı dil kodu gerekli.');
      return [[locale,{name,language}]];
    })),
    // Deliberately require an explicitly configured provider version before enabling sends.
    whatsappGraphVersion: env.WHATSAPP_GRAPH_VERSION || '',
    whatsappAppSecret: env.WHATSAPP_APP_SECRET || '',
    whatsappVerifyToken: env.WHATSAPP_VERIFY_TOKEN || '',
    bootstrapUsername: env.ADM_BOOTSTRAP_USERNAME || '',
    bootstrapName: env.ADM_BOOTSTRAP_NAME || 'ADM Yönetici',
    bootstrapPassword: env.ADM_BOOTSTRAP_PASSWORD || '',
    backupDir: env.ADM_BACKUP_DIR ? path.resolve(env.ADM_BACKUP_DIR) : '',
    backupPassphrase: env.ADM_BACKUP_PASSPHRASE || '',
    backupKeep: integer(env.ADM_BACKUP_KEEP, 30, 2, 365, 'ADM_BACKUP_KEEP'),
    get whatsappAssistantReady() {
      return Boolean(this.whatsappAssistantEnabled && pilotPhones(this).length>0 &&
        this.whatsappToken && /^\d{1,40}$/.test(this.whatsappPhoneId) &&
        /^v\d+\.\d+$/.test(this.whatsappGraphVersion) && this.whatsappAppSecret && this.whatsappVerifyToken &&
        this.publicUrl.startsWith('https://'));
    },
    get whatsappReady() {
      return Boolean(this.outboundEnabled && this.whatsappToken && /^\d+$/.test(this.whatsappPhoneId) &&
        (this.whatsappTemplate || Object.keys(this.whatsappLocaleTemplates).length) && /^v\d+\.\d+$/.test(this.whatsappGraphVersion) && this.publicUrl.startsWith('https://'));
    }
  };
  if(!/^(?:0[6-9]|1[0-9]|20):[0-5][0-9]$/.test(config.signatureReminderClock))throw new Error('İmza hatırlatma saati 06:00–20:59 arasında olmalı.');
  clockMinutes(config.whatsappWeeklyMissingClock);
  config.timewaxObservationReader=parseObservationReaderConfig(env,config);
  return config;
}

export function validateServerConfig(config) {
  if (!config.publicUrl) throw new Error('ADM_PUBLIC_URL tanımlanmalı.');
  if (!config.dbUrl && (!config.dbUser || !config.dbName)) throw new Error('DB_USER ve DB_NAME tanımlanmalı.');
  if (!fs.existsSync(path.join(config.staticDir, 'index.html'))) throw new Error('Portal dosyaları eksik. Önce npm run build çalıştırın.');
}
