import {configFromEnv} from './src/config.mjs';
import {Database} from './src/db.mjs';
import {tick} from './src/reminders.mjs';

// Hostinger launches this finite command every five minutes. It must load --env-file explicitly.
const config = configFromEnv();
const db = new Database(config);
try {
  await db.init();
  await tick(db,{maxDeliveries:20,maxDurationMs:90000});
  console.log('ADM hatırlatma kontrolü tamamlandı.');
} catch (error) {
  console.error('ADM hatırlatma kontrolü başarısız:',error.code || error.name || 'ERROR');
  process.exitCode = 1;
} finally { await db.close(); }
