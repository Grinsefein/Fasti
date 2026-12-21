/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import crypto from 'node:crypto';
import fs from 'node:fs';

export interface SsoConfig {
  enabled: boolean;
  issuerUrl: string | null;
  clientId: string | null;
  clientSecret: string | null;
  jwksUrl: string | null;
}

export interface BaseConfig {
  nodeEnv: string;
  port: number | null;
  host: string;
  dataDir: string | null;
  dbPath: string | null;
  jwtSecret: string;
  tokenTtlDays: number;
  allowRegistration: boolean;
  publicUrl: string;
  sso: SsoConfig;
}

function parseBool(raw: string | undefined, defaultValue: boolean): boolean {
  if (raw === undefined || raw === null) return defaultValue;
  const value = String(raw).trim().toLowerCase();
  if (value === '') return defaultValue;
  if (['1', 'true', 'yes', 'on'].includes(value)) return true;
  if (['0', 'false', 'no', 'off'].includes(value)) return false;
  return defaultValue;
}

function parsePositiveNumber(raw: string | undefined, fallback: number, name: string): number {
  if (raw === undefined || String(raw).trim() === '') return fallback;
  const value = Number(raw);
  if (!Number.isFinite(value) || value <= 0) {
    throw new Error(`${name} must be a positive number`);
  }
  return value;
}

/** Minimal .env loader: does not override variables already present in process.env. */
export function loadEnvFiles(paths: string[]): string[] {
  const loaded: string[] = [];
  for (const filePath of paths) {
    try {
      if (!filePath || !fs.existsSync(filePath)) continue;
      const content = fs.readFileSync(filePath, 'utf8');
      for (const rawLine of content.split(/\r?\n/)) {
        const line = rawLine.trim();
        if (!line || line.startsWith('#')) continue;
        const match = /^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/.exec(line);
        if (!match) continue;
        const key = match[1];
        let value = match[2].trim();
        if (
          (value.startsWith('"') && value.endsWith('"')) ||
          (value.startsWith("'") && value.endsWith("'"))
        ) {
          value = value.slice(1, -1);
        }
        if (process.env[key] === undefined) {
          process.env[key] = value;
        }
      }
      loaded.push(filePath);
    } catch {
      // Ignore unreadable env files; explicit env wins.
    }
  }
  return loaded;
}

export function parseBaseEnv(env: NodeJS.ProcessEnv = process.env): BaseConfig {
  const rawSecret = (env.JWT_SECRET || '').trim() || (env.SESSION_SECRET || '').trim();
  let jwtSecret = rawSecret;
  if (!jwtSecret) {
    jwtSecret = crypto.randomBytes(32).toString('hex');
    console.warn('[auth] No JWT_SECRET/SESSION_SECRET set; generated an ephemeral secret (sessions reset on restart).');
  }
  const rawPort = env.PORT;
  let port: number | null = null;
  if (rawPort !== undefined && String(rawPort).trim() !== '') {
    const parsed = Number.parseInt(String(rawPort), 10);
    if (!Number.isFinite(parsed) || parsed <= 0) throw new Error('PORT must be a positive integer');
    port = parsed;
  }
  const ssoEnabled = parseBool(env.SSO_ENABLED, false);
  return {
    nodeEnv: env.NODE_ENV || 'development',
    port,
    host: (env.HOST || '0.0.0.0').trim() || '0.0.0.0',
    dataDir: env.DATA_DIR ? env.DATA_DIR.trim() : null,
    dbPath: env.DB_PATH ? env.DB_PATH.trim() : null,
    jwtSecret,
    tokenTtlDays: parsePositiveNumber(env.TOKEN_TTL_DAYS, 30, 'TOKEN_TTL_DAYS'),
    allowRegistration: parseBool(env.ALLOW_REGISTRATION, true),
    publicUrl: (env.PUBLIC_URL || '').trim().replace(/\/+$/, ''),
    sso: {
      enabled: ssoEnabled,
      issuerUrl: (env.SSO_ISSUER_URL || '').trim() || null,
      clientId: (env.SSO_CLIENT_ID || '').trim() || null,
      clientSecret: (env.SSO_CLIENT_SECRET || '').trim() || null,
      jwksUrl: (env.SSO_JWKS_URL || '').trim() || null,
    },
  };
}

export function parseBooleanEnv(raw: string | undefined, defaultValue: boolean): boolean {
  return parseBool(raw, defaultValue);
}
