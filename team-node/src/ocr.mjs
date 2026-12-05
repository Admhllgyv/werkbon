/** Bounded local image OCR for managed Node hosting; no native Tesseract, CDN or photo upload. */
import { fork } from 'node:child_process';
import { existsSync, statSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, isAbsolute, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseReceipt } from './receipt-fields.mjs';

export { parseReceipt } from './receipt-fields.mjs';

const require = createRequire(import.meta.url);
const SELF = fileURLToPath(import.meta.url);
const MAX_PIXELS = 16_000_000;
const MAX_BYTES = 8_000_000;
let activeOcr = false;

function localAssets(config = {}) {
  try {
    const languageRoot = config.ocrLangPath
      || join(dirname(require.resolve('@tesseract.js-data/eng/package.json')), '4.0.0_best_int');
    if (typeof languageRoot !== 'string' || /[a-z][a-z0-9+.-]*:\/\//i.test(languageRoot)) return null;
    const langPath = resolve(languageRoot);
    if (!isAbsolute(langPath)) return null;
    const languageFile = join(langPath, 'eng.traineddata.gz');
    const corePath = dirname(require.resolve('tesseract.js-core/package.json'));
    const tesseractPath = require.resolve('tesseract.js');
    const coreFiles = ['tesseract-core-lstm', 'tesseract-core-simd-lstm', 'tesseract-core-relaxedsimd-lstm'];
    if (!existsSync(languageFile) || !statSync(languageFile).isFile() || statSync(languageFile).size < 1000
      || !existsSync(tesseractPath)
      || coreFiles.some((name) => !existsSync(join(corePath, `${name}.wasm.js`)) || !existsSync(join(corePath, `${name}.wasm`)))) return null;
    return { langPath, corePath };
  } catch { return null; }
}

export function ocrAvailable(config = {}) {
  return config.ocrEnabled !== false && !!localAssets(config);
}

function invalidImage(message) {
  const error = new Error(message);
  error.status = 422;
  error.statusCode = 422;
  return error;
}

function rasterType(raw) {
  if (raw.length >= 3 && raw[0] === 255 && raw[1] === 216 && raw[2] === 255) return 'jpeg';
  if (raw.length >= 8 && raw.subarray(0, 8).equals(Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]))) return 'png';
  if (raw.length >= 12 && raw.toString('ascii', 0, 4) === 'RIFF' && raw.toString('ascii', 8, 12) === 'WEBP') return 'webp';
  return null;
}

async function normalizeImage(raw) {
  if (!Buffer.isBuffer(raw) || !raw.length || raw.length > MAX_BYTES) {
    throw invalidImage('Fotoğraf en fazla 8 MB olmalı.');
  }
  const type = rasterType(raw);
  if (!type) throw invalidImage('Fotoğraf JPEG, PNG veya WEBP olmalı.');
  try {
    const { default: sharp } = await import('sharp');
    const image = sharp(raw, { limitInputPixels: MAX_PIXELS, failOn: 'warning', sequentialRead: true });
    const metadata = await image.metadata();
    if (metadata.format !== type || !metadata.width || !metadata.height
      || metadata.width * metadata.height > MAX_PIXELS || (metadata.pages || 1) !== 1) {
      throw invalidImage('Fotoğraf JPEG, PNG veya WEBP olmalı, tek kare içermeli ve 16 megapikseli aşmamalı.');
    }
    const normalized = await image.rotate().resize({ width: 2400, height: 2400, fit: 'inside', withoutEnlargement: true })
      .flatten({ background: '#ffffff' }).toColourspace('srgb').jpeg({ quality: 92 }).timeout({ seconds: 10 }).toBuffer();
    return { normalized, mimeType: 'image/jpeg', originalMimeType: `image/${type}` };
  } catch (error) {
    if (error?.status === 422) throw error;
    throw invalidImage('Fotoğraf okunamadı. Geçerli bir JPEG, PNG veya WEBP fotoğraf seçin (en fazla 16 megapiksel).');
  }
}

function unknown(warning) {
  return { amount: null, receiptDate: null, needsReview: true, ocrText: '',
    bankTransaction: false, bankPending: false, bankIncoming: false, warnings: [warning] };
}

function isolatedText(image, assets, timeoutMs) {
  // The disposable process includes Tesseract's threads. Killing it also bounds initialization.
  // It receives no database credentials, tokens, file paths supplied by a user, or URLs.
  return new Promise((resolvePromise, rejectPromise) => {
    let child;
    let timer;
    let finished = false;
    const settle = (error, value) => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      if (child && child.exitCode === null && child.signalCode === null) child.kill('SIGKILL');
      if (error) rejectPromise(error); else resolvePromise(value);
    };
    try {
      child = fork(SELF, ['--adm-ocr-child'], {
        execArgv: ['--max-old-space-size=256'],
        stdio: ['ignore', 'ignore', 'ignore', 'ipc'], serialization: 'advanced',
        env: { PATH: process.env.PATH || '', TZ: 'UTC' },
      });
      timer = setTimeout(() => settle(new Error('OCR_TIMEOUT')), timeoutMs);
      child.once('error', () => settle(new Error('OCR_UNAVAILABLE')));
      child.once('exit', () => settle(new Error('OCR_UNAVAILABLE')));
      child.once('message', (message) => {
        if (message?.ok === true && typeof message.text === 'string') settle(null, message.text.slice(0, 30_000));
        else settle(new Error('OCR_FAILED'));
      });
      child.send({ image, assets }, (error) => { if (error) settle(new Error('OCR_UNAVAILABLE')); });
    } catch { settle(new Error('OCR_UNAVAILABLE')); }
  });
}

export async function recognizeImage(rawBuffer, config = {}) {
  // Normalize before OCR so even disabled, busy or timed-out OCR preserves a usable image.
  const photo = await normalizeImage(rawBuffer);
  const assets = config.ocrEnabled === false ? null : localAssets(config);
  if (!assets) return { ...unknown('OCR servisi kurulu değil; fotoğraf saklandı. Tutar ve tarihi kontrol edin.'), ...photo };
  if (activeOcr) return { ...unknown('Fiş okuma şu anda meşgul; fotoğraf saklandı. Tutar ve tarihi kontrol edin.'), ...photo };
  activeOcr = true;
  try {
    const configured = Number(config.ocrTimeoutMs);
    const timeoutMs = Number.isFinite(configured) && configured > 0 ? Math.min(45_000, configured) : 45_000;
    const text = await isolatedText(rawBuffer, assets, timeoutMs);
    return { ...parseReceipt(text), ...photo };
  } catch {
    return { ...unknown('Fotoğraftaki yazı okunamadı. Fotoğraf saklandı; tutar ve tarihi kontrol edin.'), ...photo };
  } finally { activeOcr = false; }
}

// Dedicated OCR process: one request, local assets, no listener, no persistent queue.
if (process.argv[1] && resolve(process.argv[1]) === SELF && process.argv[2] === '--adm-ocr-child' && process.send) {
  process.once('message', async (message) => {
    let worker;
    try {
      if (!Buffer.isBuffer(message?.image) || message.image.length > MAX_BYTES || !message.assets?.langPath) throw new Error('Invalid OCR request');
      const { createWorker, OEM, PSM } = await import('tesseract.js');
      const { default: sharp } = await import('sharp');
      // Small cents in phone screenshots need more reading resolution. Upscale only this
      // transient OCR image; keep the stored photograph at its original bounded resolution.
      const readingImage = await sharp(message.image, { limitInputPixels: MAX_PIXELS, failOn: 'warning' })
        .rotate().resize({ width: 2400, height: 2400, fit: 'inside' }).flatten({ background: '#ffffff' })
        .toColourspace('srgb').png().timeout({ seconds: 10 }).toBuffer();
      worker = await createWorker('eng', OEM.LSTM_ONLY, {
        langPath: message.assets.langPath, corePath: message.assets.corePath,
        gzip: true, cacheMethod: 'none', logger: () => {}, errorHandler: () => {},
      });
      await worker.setParameters({ tessedit_pageseg_mode: PSM.SINGLE_BLOCK });
      const result = await worker.recognize(readingImage, {}, { text: true });
      await worker.terminate();
      worker = null;
      process.send({ ok: true, text: String(result.data.text || '').slice(0, 30_000) }, () => process.exit(0));
    } catch {
      if (worker) await worker.terminate().catch(() => {});
      process.send({ ok: false }, () => process.exit(1));
    }
  });
  // Parent disconnects if its request process is stopped; do not keep orphaned OCR alive.
  process.once('disconnect', () => process.exit(1));
}
