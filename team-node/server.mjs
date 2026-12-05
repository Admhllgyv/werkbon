import {configFromEnv,validateServerConfig} from './src/config.mjs';
import {Database} from './src/db.mjs';
import {createApp} from './src/app.mjs';

let db;
try {
  const config = configFromEnv();
  validateServerConfig(config);
  db = new Database(config);
  await db.init();
  if (!await db.one("SELECT id FROM users WHERE role='admin' LIMIT 1")) {
    if (!config.bootstrapUsername || !config.bootstrapPassword) throw new Error('İlk açılış için ADM_BOOTSTRAP_USERNAME ve ADM_BOOTSTRAP_PASSWORD gerekli.');
    if (/^REPLACE_/i.test(config.bootstrapPassword)) throw new Error('Örnek yönetici şifresini kendi güçlü şifrenizle değiştirin.');
    try { await db.createAdmin(config.bootstrapUsername,config.bootstrapName,config.bootstrapPassword); }
    catch (error) {
      // Another startup may have completed the one-time bootstrap while this instance waited.
      if (!await db.one("SELECT id FROM users WHERE role='admin' LIMIT 1")) throw error;
    }
  }
  const app = createApp({db,config});
  const server = app.listen(config.port,'0.0.0.0', () => console.log('ADM Ekip hazır.'));
  server.requestTimeout = 110000;
  server.headersTimeout = 15000;
  server.keepAliveTimeout = 5000;
  let stopping = false;
  function stop() {
    if (stopping) return; stopping = true;
    const timer = setTimeout(() => process.exit(1),10000); timer.unref();
    server.close(async () => { await db.close(); clearTimeout(timer); process.exit(0); });
    server.closeIdleConnections();
  }
  process.once('SIGTERM',stop);
  process.once('SIGINT',stop);
  server.once('error', async error => {
    console.error('ADM Ekip dinleyici başlatılamadı:',error.code || 'SERVER_ERROR');
    await db.close(); process.exitCode = 1;
  });
} catch (error) {
  // Configuration messages are authored here; DB/network errors must not print credentials/SQL.
  console.error('ADM Ekip başlatılamadı:',error.sql || error.code ? (error.code || 'DATABASE_ERROR') : error.message);
  if (db) await db.close().catch(() => {});
  process.exitCode = 1;
}
