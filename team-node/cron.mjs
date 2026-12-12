import {configFromEnv} from './src/config.mjs';
import {Database} from './src/db.mjs';
import {tick} from './src/reminders.mjs';
import {deliverWorkflowNotifications} from './src/workflow-notifications.mjs';
import {tickSignatureReminders} from './src/signature-reminders.mjs';
import {tickBestellingAlerts} from './src/bestelling-alerts.mjs';
import {cleanupAssistant,deliverAssistantReplies} from './src/whatsapp-assistant.mjs';

import {activeCompanyWhatsApp} from './src/company-whatsapp.mjs';

// Hostinger launches this finite command every five minutes. It must load --env-file explicitly.
const config = configFromEnv();
const db = new Database(config);
try {
  await db.init();
  await cleanupAssistant(db);
  await deliverAssistantReplies(db,await activeCompanyWhatsApp(db,config),{limit:5});
  db.config=await activeCompanyWhatsApp(db,config);
  await tick(db,{maxDeliveries:20,maxDurationMs:60000});
  await deliverWorkflowNotifications(db,{limit:5});
  await tickSignatureReminders(db,{limit:3});
  // Mail errors must not block worker reminder delivery, and never log message contents or secrets.
  try { const r=await tickBestellingAlerts(db); if(r.plan.truncated)console.warn('ADM Bestelling tarama sınırı.'); }
  catch(error) {console.error('ADM Bestelling kontrolü başarısız:',error.code||error.name||'ERROR');process.exitCode=1;}
  console.log('ADM hatırlatma kontrolü tamamlandı.');
} catch (error) {
  console.error('ADM hatırlatma kontrolü başarısız:',error.code || error.name || 'ERROR');
  process.exitCode = 1;
} finally { await db.close(); }
