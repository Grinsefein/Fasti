/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';

/** Node's scrypt defaults (N=16384, r=8, p=1) are part of the contract. */
export const SCRYPT_PARAMS = { N: 16384, r: 8, p: 1, keylen: 64 } as const;
export const SCRYPT_PREFIX = 'scrypt';

function encodeScrypt(saltHex: string, hashHex: string): string {
  return `${SCRYPT_PREFIX}$${saltHex}$${hashHex}`;
}

function scryptDeriveAsync(password: string, salt: string, keylen: number): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    crypto.scrypt(password, salt, keylen, (err, derivedKey) => {
      if (err) reject(err);
      else resolve(derivedKey);
    });
  });
}

function parseScryptHash(stored: string): { salt: string; hash: string } | null {
  const parts = stored.split('$');
  if (parts.length !== 3 || parts[0] !== SCRYPT_PREFIX) return null;
  if (!parts[1] || !parts[2]) return null;
  return { salt: parts[1], hash: parts[2] };
}

function parseLegacySaltHash(stored: string): { salt: string; hash: string } | null {
  const parts = stored.split(':');
  if (parts.length !== 2 || !parts[0] || !parts[1]) return null;
  if (!/^[0-9a-fA-F]+$/.test(parts[1])) return null;
  return { salt: parts[0], hash: parts[1] };
}

function isBcryptHash(stored: string): boolean {
  return stored.startsWith('$2a$') || stored.startsWith('$2b$') || stored.startsWith('$2y$');
}

function safeEqualHex(derived: Buffer, expectedHex: string): boolean {
  const expected = Buffer.from(expectedHex, 'hex');
  if (derived.length !== expected.length) return false;
  return crypto.timingSafeEqual(derived, expected);
}

export function needsPasswordRehash(storedHash: string | null | undefined): boolean {
  if (!storedHash) return false;
  return !storedHash.startsWith(`${SCRYPT_PREFIX}$`);
}

/** Synchronous scrypt hash used by legacy-compatible exports. Format: scrypt$<saltHex>$<hashHex>. */
export function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(password, salt, SCRYPT_PARAMS.keylen);
  return encodeScrypt(salt, derived.toString('hex'));
}

export async function hashPasswordAsync(password: string): Promise<string> {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = await scryptDeriveAsync(password, salt, SCRYPT_PARAMS.keylen);
  return encodeScrypt(salt, derived.toString('hex'));
}

/**
 * Verifies scrypt hashes (current format), Horrea legacy `salt:hash` scrypt,
 * and Fasti legacy bcrypt hashes.
 */
export function verifyPassword(password: string, storedHash: string | null | undefined): boolean {
  if (!storedHash) return false;
  const stored = String(storedHash);
  try {
    if (stored.startsWith(`${SCRYPT_PREFIX}$`)) {
      const parsed = parseScryptHash(stored);
      if (!parsed) return false;
      const derived = crypto.scryptSync(password, parsed.salt, SCRYPT_PARAMS.keylen);
      return safeEqualHex(derived, parsed.hash);
    }
    if (isBcryptHash(stored)) {
      return bcrypt.compareSync(password, stored);
    }
    const legacy = parseLegacySaltHash(stored);
    if (legacy) {
      const derived = crypto.scryptSync(password, legacy.salt, 64);
      return safeEqualHex(derived, legacy.hash);
    }
    return false;
  } catch {
    return false;
  }
}

export async function verifyPasswordAsync(password: string, storedHash: string | null | undefined): Promise<boolean> {
  if (!storedHash) return false;
  const stored = String(storedHash);
  try {
    if (stored.startsWith(`${SCRYPT_PREFIX}$`)) {
      const parsed = parseScryptHash(stored);
      if (!parsed) return false;
      const derived = await scryptDeriveAsync(password, parsed.salt, SCRYPT_PARAMS.keylen);
      return safeEqualHex(derived, parsed.hash);
    }
    if (isBcryptHash(stored)) {
      return await bcrypt.compare(password, stored);
    }
    const legacy = parseLegacySaltHash(stored);
    if (legacy) {
      const derived = await scryptDeriveAsync(password, legacy.salt, 64);
      return safeEqualHex(derived, legacy.hash);
    }
    return false;
  } catch {
    return false;
  }
}
