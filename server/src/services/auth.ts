import crypto from 'node:crypto';
import {
  AuthService,
  UserRepository,
  type SqliteDatabase,
  type UserRecord,
} from '../shared/index.ts';
import { DEFAULT_WORKING_HOURS, DEFAULT_WORKING_HOURS_JSON } from '../constants.ts';
import { isValidTimeZone } from '../utils/time.ts';

export interface CreateFastiAuthOptions {
  db: SqliteDatabase;
  secret: string;
  allowRegistration: boolean;
  tokenTtlDays?: number;
}

function parseWorkingHours(raw: unknown): any {
  if (typeof raw === 'string' && raw.trim()) {
    try {
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') return parsed;
    } catch {
      // fall through to default
    }
  }
  return { ...DEFAULT_WORKING_HOURS };
}

export function createFastiAuthService(options: CreateFastiAuthOptions): AuthService {
  const users = new UserRepository(options.db, {
    extraColumns: ['secondary_tzid', 'working_hours_json'],
  });

  return new AuthService({
    users,
    secret: options.secret,
    allowRegistration: options.allowRegistration,
    tokenTtlDays: options.tokenTtlDays ?? 30,
    hooks: {
      beforeRegister(ctx) {
        const tzid = isValidTimeZone(ctx.input.tzid) ? String(ctx.input.tzid) : 'UTC';
        ctx.normalized.tzid = tzid;
        return {
          role: 'user',
          extras: {
            secondary_tzid: tzid,
            working_hours_json: DEFAULT_WORKING_HOURS_JSON,
          },
        };
      },
      async afterRegister(user, ctx) {
        const tzid = isValidTimeZone(ctx.normalized.tzid) ? String(ctx.normalized.tzid) : 'UTC';
        const now = Date.now();
        const defaults = [
          { id: `${user.id}-personal`, name: 'Personal', colorKey: 'peacock', isDefault: 1, kind: 'primary' },
          { id: `${user.id}-work`, name: 'Work', colorKey: 'blueberry', isDefault: 0, kind: 'secondary' },
          { id: `${user.id}-tasks`, name: 'Tasks', colorKey: 'sage', isDefault: 0, kind: 'secondary' },
        ];
        for (const cal of defaults) {
          await options.db.run(
            `INSERT INTO calendars (id, user_id, name, color_key, tzid, kind, is_default, visible_default, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)`,
            [cal.id, user.id, cal.name, cal.colorKey, tzid, cal.kind, cal.isDefault, now],
          );
        }
      },
      formatUser(user: UserRecord) {
        const raw = user.raw as Record<string, any>;
        return {
          secondaryTzid: raw.secondary_tzid || '',
          workingHours: parseWorkingHours(raw.working_hours_json),
        };
      },
      statusExtras() {
        return {
          service: 'chronoself-server',
          schema: 'blueprint-normalized',
        };
      },
    },
  });
}

/** Legacy-compatible token helper retained for any direct callers. */
export function createTokenForUser(
  user: { id: string; email: string | null; name: string; role: string },
  secret: string,
  ttlDays = 30,
): string {
  // Uses the same HS256 claim format as the shared contract (sync helper).
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' }), 'utf8').toString('base64url');
  const now = Math.floor(Date.now() / 1000);
  const payload = Buffer.from(
    JSON.stringify({
      sub: user.id,
      email: user.email ?? null,
      name: user.name,
      username: null,
      role: user.role,
      iss: 'lateinlabs',
      aud: 'lateinlabs',
      iat: now,
      exp: now + ttlDays * 86400,
    }),
    'utf8',
  ).toString('base64url');
  const body = `${header}.${payload}`;
  const signature = crypto.createHmac('sha256', secret).update(body).digest('base64url');
  return `${body}.${signature}`;
}
