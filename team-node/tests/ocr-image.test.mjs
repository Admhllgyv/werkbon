import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, writeFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import sharp from 'sharp';
import { recognizeImage, ocrAvailable } from '../src/ocr.mjs';

const plain = () => sharp({ create: { width: 100, height: 80, channels: 3, background: '#ffffff' } }).png().toBuffer();
const receipt = () => sharp(Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="900" height="240"><rect width="100%" height="100%" fill="white"/><text x="40" y="80" font-family="DejaVu Sans" font-size="42">04/12/2026</text><text x="40" y="155" font-family="DejaVu Sans" font-size="42">TOTAAL EUR 42,80</text></svg>')).png().toBuffer();

test('local WASM and packaged language assets are available; remote model paths are refused', () => {
  assert.equal(ocrAvailable(), true);
  assert.equal(ocrAvailable({ ocrEnabled: false }), false);
  assert.equal(ocrAvailable({ ocrLangPath: '/definitely/missing/adm-model' }), false);
  assert.equal(ocrAvailable({ ocrLangPath: 'https://example.invalid/models' }), false);
});

test('real local WASM engine recognizes a synthetic receipt and leaves it unconfirmed', async () => {
  const result = await recognizeImage(await receipt());
  assert.equal(result.amount, 42.8);
  assert.equal(result.receiptDate, '2026-12-04');
  assert.equal(result.needsReview, true);
  assert.equal(result.mimeType, 'image/jpeg');
  assert.equal(result.originalMimeType, 'image/png');
  assert.ok(result.normalized.length > 1000);
});

test('disabled or missing OCR preserves the normalized photo and manual-review warning', async () => {
  for (const config of [{ ocrEnabled: false }, { ocrLangPath: '/missing/adm-model' }]) {
    const result = await recognizeImage(await plain(), config);
    assert.equal(result.amount, null);
    assert.equal(result.receiptDate, null);
    assert.equal(result.needsReview, true);
    assert.ok(result.normalized.length > 100);
    assert.match(result.warnings.join(' '), /fotoğraf saklandı/i);
  }
});

test('an OCR deadline preserves the image, terminates the child and permits the next request', async () => {
  const raw = await receipt();
  const start = Date.now();
  const timedOut = await recognizeImage(raw, { ocrTimeoutMs: 1 });
  assert.equal(timedOut.amount, null);
  assert.ok(Date.now() - start < 5000);
  assert.ok(timedOut.normalized.length > 1000);
  assert.match(timedOut.warnings.join(' '), /fotoğraf saklandı/i);
  const next = await recognizeImage(raw);
  assert.equal(next.amount, 42.8);
});

test('concurrent OCR requests are bounded and the busy request retains its image', async () => {
  const raw = await receipt();
  const results = await Promise.all([recognizeImage(raw), recognizeImage(raw)]);
  assert.equal(results.filter((r) => r.amount === 42.8).length, 1);
  const busy = results.find((r) => r.amount === null);
  assert.ok(busy.normalized.length > 1000);
  assert.match(busy.warnings.join(' '), /meşgul/);
});

test('a corrupt local language package fails safely without losing the image', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'adm-ocr-model-'));
  try {
    await writeFile(join(dir, 'eng.traineddata.gz'), Buffer.alloc(2048));
    const result = await recognizeImage(await plain(), { ocrLangPath: dir, ocrTimeoutMs: 5000 });
    assert.equal(result.amount, null);
    assert.ok(result.normalized.length > 100);
    assert.match(result.warnings.join(' '), /fotoğraf saklandı/i);
  } finally { await rm(dir, { recursive: true, force: true }); }
});

test('invalid, oversized, SVG and truncated raster input never reaches OCR', async () => {
  for (const raw of [Buffer.alloc(0), Buffer.alloc(8_000_001), Buffer.from('<svg xmlns="http://www.w3.org/2000/svg"/>'), Buffer.from([255, 216, 255, 1])]) {
    await assert.rejects(recognizeImage(raw, { ocrEnabled: false }), (e) => e.status === 422);
  }
  const excessive = await sharp({ create: { width: 4001, height: 4000, channels: 3, background: 'white' } }).png().toBuffer();
  await assert.rejects(recognizeImage(excessive, { ocrEnabled: false }), (e) => e.status === 422);
});

test('large valid input is bounded to 2400 pixels and output strips metadata', async () => {
  const raw = await sharp({ create: { width: 3200, height: 2000, channels: 3, background: 'white' } })
    .withMetadata({ orientation: 1 }).jpeg().toBuffer();
  const result = await recognizeImage(raw, { ocrEnabled: false });
  const metadata = await sharp(result.normalized).metadata();
  assert.equal(metadata.width, 2400);
  assert.equal(metadata.height, 1500);
  assert.equal(metadata.orientation, undefined);
  assert.equal(metadata.exif, undefined);
});

const colors = [[255, 0, 0], [0, 255, 0], [0, 0, 255], [255, 255, 0]];
const orientations = [
  [80, 40, [0, 1, 2, 3]], [80, 40, [1, 0, 3, 2]], [80, 40, [3, 2, 1, 0]], [80, 40, [2, 3, 0, 1]],
  [40, 80, [0, 2, 1, 3]], [40, 80, [2, 0, 3, 1]], [40, 80, [3, 1, 2, 0]], [40, 80, [1, 3, 0, 2]],
];
for (const [index, [width, height, expected]] of orientations.entries()) {
  test(`EXIF orientation ${index + 1} retains the expected reading orientation`, async () => {
    const pixels = Buffer.alloc(80 * 40 * 3);
    for (let y = 0; y < 40; y++) for (let x = 0; x < 80; x++) {
      const color = colors[(y >= 20 ? 2 : 0) + (x >= 40 ? 1 : 0)];
      for (let c = 0; c < 3; c++) pixels[(y * 80 + x) * 3 + c] = color[c];
    }
    const raw = await sharp(pixels, { raw: { width: 80, height: 40, channels: 3 } })
      .withMetadata({ orientation: index + 1 }).jpeg({ quality: 100, chromaSubsampling: '4:4:4' }).toBuffer();
    const result = await recognizeImage(raw, { ocrEnabled: false });
    const decoded = await sharp(result.normalized).raw().toBuffer({ resolveWithObject: true });
    assert.equal(decoded.info.width, width);
    assert.equal(decoded.info.height, height);
    const observed = [[.25, .25], [.75, .25], [.25, .75], [.75, .75]].map(([x, y]) => {
      const offset = (Math.floor(y * height) * width + Math.floor(x * width)) * 3;
      const pixel = [...decoded.data.subarray(offset, offset + 3)];
      const distances = colors.map((color) => color.reduce((sum, v, c) => sum + (v - pixel[c]) ** 2, 0));
      return distances.indexOf(Math.min(...distances));
    });
    assert.deepEqual(observed, expected);
  });
}
