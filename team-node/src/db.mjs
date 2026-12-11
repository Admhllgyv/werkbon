import mysql from 'mysql2/promise';
import {SCHEMA, SCHEMA_VERSION, WORK_NOTIFICATION_EVENTS, LEAVE_NOTIFICATION_EVENTS, LEAVE_REQUEST_NOTIFICATION, WORK_RECEIVED_NOTIFICATION, WEEKLY_MISSING_NOTIFICATION, CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION, MANAGER_MISSING_NOTIFICATION, MANAGER_SUMMARY_EVENTS, INVOICE_READY_NOTIFICATION, WORKFLOW_EVENT_CHECK} from './schema.mjs';
import {normalizeUsername,validUsername,passwordHash, newId, nowIso, tokenHash} from './auth.mjs';

export function connectionOptions(config) {
  const result = {
    host: config.dbHost, port: config.dbPort, user: config.dbUser,
    password: config.dbPassword, database: config.dbName,
    charset: 'utf8mb4_unicode_ci', timezone: 'Z', dateStrings: true,
    supportBigNumbers: true, bigNumberStrings: false,
    multipleStatements: false, connectTimeout: 10000,
    decimalNumbers: false, enableKeepAlive: true
  };
  if (config.dbUrl) {
    const url = new URL(config.dbUrl);
    if (url.protocol !== 'mysql:' || url.search || url.hash || !/^\/[A-Za-z0-9_]+$/.test(url.pathname)) throw new Error('ADM_DB_URL geçerli mysql:// bağlantısı olmalı.');
    Object.assign(result, {host:url.hostname, port:Number(url.port || 3306), user:decodeURIComponent(url.username),
      password:decodeURIComponent(url.password), database:url.pathname.slice(1)});
  }
  if (config.dbTls) result.ssl = {rejectUnauthorized:true, ...(config.dbCa ? {ca:config.dbCa} : {})};
  return result;
}
function handle(connection) {
  return {
    async query(sql,args=[]) { const [rows] = await connection.execute(sql,args); return rows; },
    async one(sql,args=[]) { const [rows] = await connection.execute(sql,args); return rows[0] || null; },
    async execute(sql,args=[]) { const [result] = await connection.execute(sql,args); return result; }
  };
}
/** Replace only the old status CHECK, preserving the table, rows and other checks.
 * MariaDB and MySQL use different DROP CHECK syntax. Run under the schema lock. */
async function extendCheck(conn,{table,column,legacy,added,name,check,label}) {
  const [constraints]=await conn.execute(
    "SELECT tc.CONSTRAINT_NAME AS name,cc.CHECK_CLAUSE AS clause FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc ON tc.CONSTRAINT_SCHEMA=cc.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME=cc.CONSTRAINT_NAME WHERE tc.TABLE_SCHEMA=DATABASE() AND tc.TABLE_NAME=? AND tc.CONSTRAINT_TYPE='CHECK'",
    [table]);
  const candidates=constraints.filter(r=>column.test(r.clause)&&legacy.every(s=>r.clause.includes("'"+s+"'")));
  // MariaDB can use per-table names; de-duplicate the join results.
  const byName=new Map(candidates.map(r=>[r.name,r]));
  if(byName.size!==1)throw new Error(label+' veritabanı kuralı doğrulanamadı.');
  const old=[...byName.values()][0];
  if(added.every(s=>old.clause.includes("'"+s+"'")))return;
  if(!/^[A-Za-z0-9_]+$/.test(old.name))throw new Error(label+' kural adı geçersiz.');
  const [[version]]=await conn.query('SELECT VERSION() AS version');
  const drop=/mariadb/i.test(version.version)?'DROP CONSTRAINT':'DROP CHECK';
  const quoted='\x60'+old.name+'\x60';
  await conn.query("ALTER TABLE "+table+" "+drop+" "+quoted+", ADD CONSTRAINT "+name+" "+check);
}
export async function migrateEntryStatus(conn) {
  await extendCheck(conn,{
    table:'entries',column:/\bstatus\b/i,legacy:['draft','submitted','rejected','approved','imported'],added:['cancelled'],
    name:'entries_status_allowed',check:"CHECK(status IN ('draft','submitted','rejected','approved','imported','cancelled'))",label:'Çalışma durumu',
  });
}

export class Database {
  constructor(config) {
    this.config = config;
    const options=connectionOptions(config);
    this.schemaLock='adm_schema_'+tokenHash(options.database || '').slice(0,32);
    this.pool = mysql.createPool({...options, connectionLimit:config.dbPoolSize || 4,
      waitForConnections:true, queueLimit:32, maxIdle:2, idleTimeout:60000});
  }
  async init() {
    const conn = await this.pool.getConnection();
    try {
      const [[limits]] = await conn.query('SELECT @@max_allowed_packet AS packet');
      if (Number(limits.packet) < 16000000) throw new Error('MySQL max_allowed_packet en az 16 MB olmalı (fiş fotoğrafları için).');
      const lock = await conn.execute('SELECT GET_LOCK(?, 15) AS locked',[this.schemaLock]);
      if (Number(lock[0][0].locked) !== 1) throw new Error('Veritabanı hazırlığı başka işlemde sürüyor.');
      try {
        // A newer database must not be modified by an older application.
        await conn.query(SCHEMA.find(sql=>sql.includes('CREATE TABLE IF NOT EXISTS schema_versions')));
        const [versions] = await conn.query('SELECT MAX(version) AS version FROM schema_versions');
        if (Number(versions[0].version) > SCHEMA_VERSION) throw new Error('Veritabanı daha yeni bir uygulama sürümüne ait.');
        for (const statement of SCHEMA) await conn.query(statement);
        await migrateEntryStatus(conn);
        await extendCheck(conn,{
          table:'receipts',column:/\bstatus\b/i,legacy:['draft','submitted','approved','imported'],added:['cancelled'],
          name:'receipts_status_allowed',check:"CHECK(status IN ('draft','submitted','approved','imported','cancelled'))",label:'Fiş durumu',
        });
        await extendCheck(conn,{
          table:'receipt_corrections',column:/\bstate\b/i,legacy:['prepared','completed'],added:['abandoned'],
          name:'receipt_correction_state_allowed',check:"CHECK(state IN ('prepared','completed','abandoned'))",label:'Fiş düzeltme durumu',
        });
        await extendCheck(conn,{
          table:'workflow_notifications',column:/\bevent\b/i,legacy:WORK_NOTIFICATION_EVENTS,
          added:[...LEAVE_NOTIFICATION_EVENTS, LEAVE_REQUEST_NOTIFICATION, WORK_RECEIVED_NOTIFICATION, WEEKLY_MISSING_NOTIFICATION,
            CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION, MANAGER_MISSING_NOTIFICATION,
            INVOICE_READY_NOTIFICATION, ...Object.values(MANAGER_SUMMARY_EVENTS)],
          name:'workflow_event_allowed',check:WORKFLOW_EVENT_CHECK,label:'WhatsApp bildirim türü',
        });
        // Existing Hostinger databases keep their users; CREATE IF NOT EXISTS does not add columns.
        const [languageColumn] = await conn.execute(
          "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND COLUMN_NAME='preferred_language'");
        if (!languageColumn.length) await conn.query("ALTER TABLE users ADD COLUMN preferred_language VARCHAR(8) NOT NULL DEFAULT 'tr'");
        // Usernames are normalized before lookup. Compare exact normalized characters,
        // so the existing table collation does not merge distinct Turkish names.
        const [usernameColumn] = await conn.execute(
          "SELECT COLLATION_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND COLUMN_NAME='username'");
        if (usernameColumn[0]?.COLLATION_NAME !== 'utf8mb4_bin')
          await conn.query('ALTER TABLE users MODIFY username VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL');
        const [earningsColumn] = await conn.execute(
          "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='apk_work' AND COLUMN_NAME='earned_cents'");
        if (!earningsColumn.length) await conn.query('ALTER TABLE apk_work ADD COLUMN earned_cents INT DEFAULT NULL');
        const [eventSettingsColumns] = await conn.execute("SELECT CHARACTER_MAXIMUM_LENGTH AS length FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='whatsapp_event_settings' AND COLUMN_NAME='disabled_json'");
        if (Number(eventSettingsColumns[0]?.length) < 512)
          await conn.query('ALTER TABLE whatsapp_event_settings MODIFY disabled_json VARCHAR(512) NOT NULL');

        const tables=SCHEMA.map(sql=>sql.match(/CREATE TABLE IF NOT EXISTS (\w+)/)[1]);
        const [engines]=await conn.execute(`SELECT TABLE_NAME,ENGINE FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN (${tables.map(()=>'?').join(',')})`,tables);
        if (engines.length!==tables.length || engines.some(row=>row.ENGINE!=='InnoDB')) throw new Error('Ekip tabloları işlem güvenliği için InnoDB kullanmalı.');
        await conn.execute("INSERT IGNORE INTO application_locks(id) VALUES('domain')");
        await conn.execute('INSERT IGNORE INTO schema_versions(version,applied_at) VALUES(?,?)',[SCHEMA_VERSION,nowIso()]);
      } finally { await conn.execute('SELECT RELEASE_LOCK(?)',[this.schemaLock]); }
    } finally { conn.release(); }
    return this;
  }
  async query(sql,args=[]) { return handle(this.pool).query(sql,args); }
  async one(sql,args=[]) { return handle(this.pool).one(sql,args); }
  async execute(sql,args=[]) { return handle(this.pool).execute(sql,args); }
  async transaction(fn) {
    const conn = await this.pool.getConnection();
    try {
      await conn.beginTransaction();
      const value = await fn(handle(conn));
      await conn.commit();
      return value;
    } catch (error) {
      try { await conn.rollback(); } catch { /* preserve original failure */ }
      throw error;
    } finally { conn.release(); }
  }
  async audit(c,actor,action,entity,detail={}) {
    await c.execute('INSERT INTO audit(actor_id,action,entity_id,created_at,details) VALUES(?,?,?,?,?)',
      [actor,action,entity,nowIso(),JSON.stringify(detail)]);
  }
  async createAdmin(username,name,password) {
    username = normalizeUsername(username); name = String(name || '').trim();
    if (!validUsername(username) || !name || [...name].length > 100) throw new Error('Yönetici kullanıcı adı veya adı geçersiz.');
    if (/^REPLACE_/i.test(password || '')) throw new Error('Örnek yönetici şifresini kendi güçlü şifrenizle değiştirin.');
    const hash = await passwordHash(password);
    return this.transaction(async c => {
      await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
      if (await c.one("SELECT id FROM users WHERE role='admin' LIMIT 1")) throw new Error('Yönetici zaten var. Yeni hesabı yönetici panelinden ekleyin.');
      const id = newId();
      await c.execute('INSERT INTO users(id,username,name,password_hash,role,created_at) VALUES(?,?,?,?,?,?)',[id,username,name,hash,'admin',nowIso()]);
      await this.audit(c,id,'bootstrap_admin',id);
      return id;
    });
  }
  async close() { await this.pool.end(); }
}
