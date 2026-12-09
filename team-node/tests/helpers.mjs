import mysql from 'mysql2/promise';
import {randomBytes} from 'node:crypto';
import {Database,connectionOptions} from '../src/db.mjs';
import {configFromEnv} from '../src/config.mjs';

export const hasTestDb = Boolean(process.env.ADM_TEST_DB_URL);
export async function testDatabase(t, overrides={}, {observationStaging=false}={}) {
  if (!hasTestDb) throw new Error('ADM_TEST_DB_URL gerekli: testler gerçek MySQL/MariaDB üzerinde çalışmalı.');
  const adminConfig = configFromEnv({ADM_DB_URL:process.env.ADM_TEST_DB_URL});
  const options = connectionOptions(adminConfig);
  const admin = await mysql.createConnection({...options,database:undefined});
  const name = observationStaging?'u'+BigInt('0x'+randomBytes(8).toString('hex')).toString()+'_timewax_test':'adm_test_'+randomBytes(8).toString('hex');
  await admin.query(`CREATE DATABASE \`${name}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci`);
  const config = Object.assign(configFromEnv({}), {dbUrl:'',dbHost:options.host,dbPort:options.port,
    dbUser:options.user,dbPassword:options.password,dbName:name,publicUrl:'',secureCookies:false}, overrides);
  const db = new Database(config);
  t.after(async () => { await db.close(); await admin.query(`DROP DATABASE \`${name}\``); await admin.end(); });
  await db.init();
  return {db,config};
}
