#!/usr/bin/env node
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { configFromEnv } from './src/config.mjs';
import { Database } from './src/db.mjs';
import { backupDatabase, verifyBackup, restoreBackup } from './src/backup.mjs';

export async function main(args = process.argv.slice(2), env = process.env) {
  const [command, archive, ...rest] = args;
  if (rest.length || !['backup','verify','restore','create-admin','init'].includes(command) || (['verify','restore'].includes(command) && !archive) || (['create-admin','init'].includes(command) && archive)) throw new Error('Kullanım: node --env-file=/gizli/ekip.env manage.mjs backup [dosya.admbak] | verify dosya.admbak | restore dosya.admbak | create-admin | init');
  const config = configFromEnv(env);
  if (command === 'verify') {
    const report = await verifyBackup(archive, config.backupPassphrase);
    return { action: command, ...report };
  }
  const db = new Database(config);
  try {
    await db.init();
    if (command === 'init') return { action: command, initialized: true };
    if (command === 'create-admin') {
      if (!config.bootstrapUsername || !config.bootstrapPassword) throw new Error('Yönetici için ADM_BOOTSTRAP_USERNAME, ADM_BOOTSTRAP_NAME ve ADM_BOOTSTRAP_PASSWORD ayarlarını tanımlayın.');
      const id = await db.createAdmin(config.bootstrapUsername, config.bootstrapName, config.bootstrapPassword);
      return { action: command, created: true, userId: id };
    }
    if (command === 'backup') return { action: command, ...await backupDatabase(db, { outputPath: archive }) };
    return { action: command, ...await restoreBackup(db, archive) };
  } finally { await db.close(); }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().then(result => process.stdout.write(JSON.stringify(result) + '\n')).catch(error => {
    // Driver errors can contain credential-bearing connection details. Print only our controlled messages.
    const safe = error.code ? 'İşlem tamamlanamadı (' + String(error.code).replace(/[^A-Z0-9_]/g, '') + '). Bağlantı ve dosya izinlerini kontrol edin.' : error.message;
    process.stderr.write(safe + '\n'); process.exitCode = 1;
  });
}
