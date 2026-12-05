import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {configFromEnv} from '../src/config.mjs';
import {ocrAvailable} from '../src/ocr.mjs';

const root=path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const source=path.resolve(root,'../team-service/static');
const target=path.join(root,'public');
const files=['index.html','app.js','staff-ui.js','styles.css','format.mjs','adm-logo.png'];
await fs.mkdir(target,{recursive:true});
let sharedExists=false;
try { await fs.access(path.join(source,'index.html')); sharedExists=true; } catch { /* standalone archive */ }
for (const name of files) {
  if (sharedExists && name !== 'staff-ui.js') await fs.copyFile(path.join(source,name),path.join(target,name));
  await fs.access(path.join(target,name));
}
const config=configFromEnv({});
if (!ocrAvailable(config)) throw new Error('Yerel OCR modeli eksik. npm ci kurulumu tamamlanmalı.');
console.log('Portal ve yerel OCR dosyaları hazır. Sunucu giriş dosyası: server.mjs');
