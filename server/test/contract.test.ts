/**
 * Contract verification test — must pass in every repo (Fasti, Horrea, Instrumenta).
 * Checks vendored shared-file hashes, exported names, JWT claim shape and error codes.
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { SignJWT } from 'jose';

const here = path.dirname(fileURLToPath(import.meta.url));
const serverRoot = path.resolve(here, '..');
const sharedDir = path.join(serverRoot, 'src', 'shared');
const manifestPath = path.join(serverRoot, 'contract.manifest.json');
const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));

async function loadShared(file: string) {
  return await import(pathToFileURL(path.join(sharedDir, file)).href);
}

test('shared vendored files match contract manifest hashes', () => {
  const files = fs.readdirSync(sharedDir).filter((file) => file.endsWith('.ts')).sort();
  assert.deepEqual(files, Object.keys(manifest.files).sort());
  for (const file of files) {
    const hash = crypto.createHash('sha256').update(fs.readFileSync(path.join(sharedDir, file))).digest('hex');
    assert.equal(hash, manifest.files[file], `${file} drifted from contract manifest`);
  }
});

test('shared modules export the contract surface', async () => {
  for (const [file, expectedExports] of Object.entries(manifest.exports as Record<string, string[]>)) {
    const mod = await loadShared(file);
    for (const name of expectedExports) {
      assert.ok(name in mod, `${file} missing export ${name}`);
      assert.notEqual(mod[name], undefined, `${file} export ${name} is undefined`);
    }
  }
});

test('token claim shape and verification match contract', async () => {
  const tokens = await loadShared('tokens.ts');
  const secret = 'contract-test-secret';
  const token = await tokens.signSessionToken(
    { id: 'u-1', email: 'a@example.com', name: 'A', username: 'a', role: 'user' },
    { secret },
  );
  const payload = JSON.parse(Buffer.from(token.split('.')[1], 'base64url').toString('utf8'));
  assert.deepEqual(Object.keys(payload).sort(), [...manifest.tokenClaimKeys].sort());
  assert.equal(payload.sub, 'u-1');
  assert.equal(payload.iss, manifest.issuer);
  assert.equal(payload.aud, manifest.audience);
  const claims = await tokens.verifySessionToken(token, secret);
  assert.equal(claims.sub, 'u-1');
  assert.equal(claims.legacy, false);

  const syncToken = tokens.signSessionTokenSync(
    { id: 'u-2', email: 'b@example.com', name: 'B', username: 'b', role: 'admin' },
    { secret },
  );
  const syncClaims = await tokens.verifySessionToken(syncToken, secret);
  assert.equal(syncClaims.sub, 'u-2');
  assert.equal(tokens.verifySessionTokenSync(token, secret)?.sub, 'u-1');
  assert.equal(tokens.verifySessionTokenSync(token + 'tamper', secret), null);

  // Legacy Fasti tokens ({ id, email, name } without iss/aud) remain valid.
  const legacy = await new SignJWT({ id: 'legacy-1', email: 'old@example.com', name: 'Old' })
    .setProtectedHeader({ alg: 'HS256', typ: 'JWT' })
    .setIssuedAt()
    .setExpirationTime('1h')
    .sign(new TextEncoder().encode(secret));
  const legacyClaims = await tokens.verifySessionToken(legacy, secret);
  assert.equal(legacyClaims.sub, 'legacy-1');
  assert.equal(legacyClaims.legacy, true);
  await assert.rejects(() => tokens.verifySessionToken(token, 'wrong-secret'));
});

test('error codes match contract manifest', async () => {
  const contract = await loadShared('contract.ts');
  assert.deepEqual(Object.keys(contract.ERROR_CODES).sort(), [...manifest.errorCodes].sort());
  for (const [key, value] of Object.entries(contract.ERROR_CODES)) {
    assert.equal(value, key);
  }
  assert.equal(contract.CONTRACT_VERSION, manifest.contractVersion);
});

test('password hashing uses scrypt and verifies legacy formats', async () => {
  const passwords = await loadShared('password.ts');
  const hash = await passwords.hashPasswordAsync('correct horse battery staple');
  assert.ok(hash.startsWith('scrypt$'));
  assert.equal(await passwords.verifyPasswordAsync('correct horse battery staple', hash), true);
  assert.equal(await passwords.verifyPasswordAsync('wrong', hash), false);
  assert.equal(passwords.needsPasswordRehash(hash), false);

  const salt = crypto.randomBytes(16).toString('hex');
  const legacyHash = `${salt}:${crypto.scryptSync('legacy-pass', salt, 64).toString('hex')}`;
  assert.equal(await passwords.verifyPasswordAsync('legacy-pass', legacyHash), true);
  assert.equal(passwords.needsPasswordRehash(legacyHash), true);
});
