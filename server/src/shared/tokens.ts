/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import crypto from 'node:crypto';
import { SignJWT, jwtVerify } from 'jose';
import { ERROR_CODES, TOKEN_AUDIENCE, TOKEN_ISSUER, type SessionClaims, type UserDTO } from './contract.ts';
import { HttpError } from './errors.ts';

export interface SignTokenOptions {
  secret: string;
  ttlDays?: number;
  now?: number;
}

export interface TokenUser {
  id?: string;
  sub?: string;
  email?: string | null;
  name?: string | null;
  username?: string | null;
  role?: string | null;
}

function encodeSecret(secret: string): Uint8Array {
  return new TextEncoder().encode(secret);
}

function buildClaimPayload(user: TokenUser, ttlDays: number, nowSeconds: number): Record<string, unknown> {
  const sub = String(user.sub ?? user.id ?? '');
  const exp = nowSeconds + Math.max(1, ttlDays) * 86400;
  return {
    sub,
    email: user.email ?? null,
    name: user.name ?? user.username ?? user.email ?? 'User',
    username: user.username ?? null,
    role: user.role ?? 'user',
    iss: TOKEN_ISSUER,
    aud: TOKEN_AUDIENCE,
    iat: nowSeconds,
    exp,
  };
}

export async function signSessionToken(user: TokenUser, options: SignTokenOptions): Promise<string> {
  const ttlDays = options.ttlDays ?? 30;
  const nowSeconds = options.now ?? Math.floor(Date.now() / 1000);
  const payload = buildClaimPayload(user, ttlDays, nowSeconds);
  return await new SignJWT(payload)
    .setProtectedHeader({ alg: 'HS256', typ: 'JWT' })
    .sign(encodeSecret(options.secret));
}

function mapVerifiedPayload(payload: Record<string, unknown>, legacy: boolean): SessionClaims {
  const sub = payload.sub ?? payload.id;
  if (typeof sub !== 'string' || !sub) {
    throw new HttpError(401, ERROR_CODES.UNAUTHORIZED, 'Invalid or expired token');
  }
  return {
    sub,
    email: typeof payload.email === 'string' ? payload.email : null,
    name: typeof payload.name === 'string' ? payload.name : null,
    username: typeof payload.username === 'string' ? payload.username : null,
    role: typeof payload.role === 'string' ? payload.role : null,
    iss: typeof payload.iss === 'string' ? payload.iss : undefined,
    aud: typeof payload.aud === 'string' ? payload.aud : undefined,
    iat: typeof payload.iat === 'number' ? payload.iat : undefined,
    exp: typeof payload.exp === 'number' ? payload.exp : undefined,
    legacy,
  };
}

export async function verifySessionToken(token: string, secret: string): Promise<SessionClaims> {
  if (!token || typeof token !== 'string') {
    throw new HttpError(401, ERROR_CODES.UNAUTHORIZED, 'Invalid or expired token');
  }
  const key = encodeSecret(secret);
  try {
    const { payload } = await jwtVerify(token, key, {
      issuer: TOKEN_ISSUER,
      audience: TOKEN_AUDIENCE,
      algorithms: ['HS256'],
    });
    return mapVerifiedPayload(payload as Record<string, unknown>, false);
  } catch {
    // Legacy fallback: existing Fasti tokens carry { id, email, name } without iss/aud.
  }
  try {
    const { payload } = await jwtVerify(token, key, { algorithms: ['HS256'] });
    return mapVerifiedPayload(payload as Record<string, unknown>, true);
  } catch {
    throw new HttpError(401, ERROR_CODES.UNAUTHORIZED, 'Invalid or expired token');
  }
}

function base64UrlJson(value: unknown): string {
  return Buffer.from(JSON.stringify(value), 'utf8').toString('base64url');
}

function hmacSignature(input: string, secret: string): string {
  return crypto.createHmac('sha256', secret).update(input).digest('base64url');
}

/** Synchronous HS256 JWT signer producing the same format as signSessionToken. */
export function signSessionTokenSync(user: TokenUser, options: SignTokenOptions): string {
  const ttlDays = options.ttlDays ?? 30;
  const nowSeconds = options.now ?? Math.floor(Date.now() / 1000);
  const header = base64UrlJson({ alg: 'HS256', typ: 'JWT' });
  const payload = base64UrlJson(buildClaimPayload(user, ttlDays, nowSeconds));
  const body = `${header}.${payload}`;
  return `${body}.${hmacSignature(body, options.secret)}`;
}

/** Synchronous HS256 JWT verifier; returns null on any failure. */
export function verifySessionTokenSync(token: string, secret: string): SessionClaims | null {
  if (!token || typeof token !== 'string') return null;
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  const [header, payload, signature] = parts;
  const expected = hmacSignature(`${header}.${payload}`, secret);
  const sigBuf = Buffer.from(signature);
  const expectedBuf = Buffer.from(expected);
  if (sigBuf.length !== expectedBuf.length || !crypto.timingSafeEqual(sigBuf, expectedBuf)) {
    return null;
  }
  try {
    const parsedHeader = JSON.parse(Buffer.from(header, 'base64url').toString('utf8')) as { alg?: string };
    if (parsedHeader.alg !== 'HS256') return null;
    const parsed = JSON.parse(Buffer.from(payload, 'base64url').toString('utf8')) as Record<string, unknown>;
    const nowSeconds = Math.floor(Date.now() / 1000);
    if (typeof parsed.exp !== 'number' || parsed.exp <= nowSeconds) return null;
    const legacy = parsed.iss !== TOKEN_ISSUER || parsed.aud !== TOKEN_AUDIENCE;
    return mapVerifiedPayload(parsed, legacy);
  } catch {
    return null;
  }
}

export interface TokenRequestLike {
  headers?: Record<string, unknown>;
  query?: Record<string, unknown>;
}

export function extractBearerToken(req: TokenRequestLike, allowQueryToken = false): string | null {
  const headers = req.headers ?? {};
  const rawHeader = headers.authorization ?? headers.Authorization;
  if (typeof rawHeader === 'string') {
    const match = /^Bearer\s+(.+)$/i.exec(rawHeader.trim());
    if (match && match[1].trim()) return match[1].trim();
  }
  if (allowQueryToken && req.query && typeof req.query.token === 'string' && req.query.token.trim()) {
    return req.query.token.trim();
  }
  return null;
}

export function toPublicUser(user: UserDTO): UserDTO {
  return {
    id: user.id,
    email: user.email ?? null,
    username: user.username ?? null,
    name: user.name,
    role: user.role,
  };
}
