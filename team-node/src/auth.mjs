import {randomBytes, scrypt as scryptCallback, createHash, timingSafeEqual} from 'node:crypto';
import {promisify} from 'node:util';

const derive = promisify(scryptCallback);
export const nowIso = () => new Date().toISOString();
export const newId = () => randomBytes(16).toString('hex');
export const tokenHash = token => createHash('sha256').update(token).digest('hex');
export const normalizeUsername = value => String(value ?? '').trim().normalize('NFC').replaceAll('İ','i').toLowerCase().normalize('NFC');
export function validUsername(value) {
  return [...value].length >= 2 && [...value].length <= 64 && /^[\p{L}\p{M}\p{N} ._-]+$/u.test(value);
}
const options = {N: 16384, r: 8, p: 1, maxmem: 64 * 1024 * 1024};
export async function passwordHash(password) {
  if (typeof password !== 'string' || [...password].length < 8 || [...password].length > 256) {
    const error = new Error('Şifre 8–256 karakter olmalı.'); error.status = 422; throw error;
  }
  const salt = randomBytes(16);
  const hash = await derive(password, salt, 32, options);
  return `scrypt$${salt.toString('base64url')}$${hash.toString('base64url')}`;
}
export async function passwordValid(password, stored) {
  if (typeof password !== 'string' || [...password].length < 1 || [...password].length > 256 || typeof stored !== 'string') return false;
  try {
    const parts = stored.split('$');
    if (parts.length !== 3 || parts[0] !== 'scrypt' || !/^[\w-]+={0,2}$/.test(parts[1]) || !/^[\w-]+={0,2}$/.test(parts[2])) return false;
    const salt = Buffer.from(parts[1], 'base64url');
    const expected = Buffer.from(parts[2], 'base64url');
    if (salt.length !== 16 || expected.length !== 32) return false;
    const hash = await derive(password, salt, 32, options);
    return timingSafeEqual(expected, hash);
  } catch { return false; }
}
