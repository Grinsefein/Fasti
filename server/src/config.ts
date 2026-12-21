import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { loadEnvFiles, parseBaseEnv } from './shared/index.ts';
import { DEFAULT_HOST, DEFAULT_PORT } from './constants.ts';

const moduleDir = path.dirname(fileURLToPath(import.meta.url));
export const serverRoot = path.resolve(moduleDir, '..');

export interface AppConfig {
  port: number;
  host: string;
  dataDir: string;
  dbPath: string;
  jwtSecret: string;
  tokenTtlDays: number;
  allowRegistration: boolean;
  publicUrl: string;
  feedSecret: string;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  loadEnvFiles([path.join(serverRoot, '.env'), path.join(process.cwd(), '.env')]);
  const base = parseBaseEnv(env);
  const dataDir = path.resolve(env.DATA_DIR || path.join(serverRoot, 'data'));
  const rawDbPath = env.DB_PATH || base.dbPath;
  const dbPath =
    rawDbPath === ':memory:'
      ? ':memory:'
      : rawDbPath
        ? path.resolve(rawDbPath)
        : path.join(dataDir, 'chronoself.db');
  return {
    port: base.port ?? DEFAULT_PORT,
    host: base.host || DEFAULT_HOST,
    dataDir,
    dbPath,
    jwtSecret: base.jwtSecret,
    tokenTtlDays: base.tokenTtlDays,
    allowRegistration: base.allowRegistration,
    publicUrl: base.publicUrl,
    feedSecret: (env.FEED_SECRET_KEY || '').trim() || base.jwtSecret,
  };
}

export const config: AppConfig = loadConfig();
