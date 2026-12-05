import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {configFromEnv} from '../src/config.mjs';
import {ocrAvailable} from '../src/ocr.mjs';

const root=path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const target=path.join(root,'public');
// Node owns its current portal. The Python service is a legacy alternative;
// copying its app/index/styles here silently removes the 2.4 employee screens.
// A standalone Hostinger upload and a Git checkout must serve identical assets.
for (const name of ['index.html','app.js','staff-ui.js','runtime-check.js','styles.css','format.mjs','adm-logo.png','privacy.html','data-deletion.html','legal.css']) {
  await fs.access(path.join(target,name));
}
const html=await fs.readFile(path.join(target,'index.html'),'utf8');
if (!/src="\/staff-ui\.js(?:\?[^"]*)?"/.test(html)||html.indexOf('/staff-ui.js')>html.indexOf('/app.js'))
  throw new Error('Ekip 2.4 ekran dosyaları eksik veya yanlış sırada.');
const config=configFromEnv({});
if (!await ocrAvailable(config)) throw new Error('Yerel OCR modeli eksik. npm ci kurulumu tamamlanmalı.');
console.log('Ekip 2.4 portalı ve yerel OCR dosyaları hazır. Sunucu giriş dosyası: server.mjs');
