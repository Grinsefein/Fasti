/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import {
  ERROR_CODES,
  SSO_DISABLED_STATUS,
  loginInputSchema,
  registerInputSchema,
  type AuthResponse,
  type LoginInput,
  type RegisterInput,
  type UserRecord,
} from './contract.ts';
import { HttpError, parseInput } from './errors.ts';
import { hashPasswordAsync, needsPasswordRehash, verifyPasswordAsync } from './password.ts';
import { signSessionToken, verifySessionToken } from './tokens.ts';
import {
  normalizeEmail,
  normalizeName,
  normalizeUsername,
  toUserDTO,
  type UserRepository,
} from './users.repository.ts';

export interface AuthContext {
  input: RegisterInput;
  normalized: {
    email: string | null;
    username: string | null;
    name: string;
    password: string;
    tzid?: string;
  };
}

export interface BeforeRegisterResult {
  role?: string;
  extras?: Record<string, unknown>;
}

export type UserResponseSource = 'register' | 'login' | 'me' | 'token';

export interface AuthServiceHooks {
  beforeRegister?: (ctx: AuthContext) => BeforeRegisterResult | void | Promise<BeforeRegisterResult | void>;
  afterRegister?: (user: UserRecord, ctx: AuthContext) => void | Promise<void>;
  formatUser?: (user: UserRecord, ctx: { source: UserResponseSource }) => Record<string, unknown>;
  statusExtras?: () => Record<string, unknown>;
}

export interface AuthServiceOptions {
  users: UserRepository;
  secret: string;
  allowRegistration: boolean;
  tokenTtlDays?: number;
  hooks?: AuthServiceHooks;
}

export class AuthService {
  readonly users: UserRepository;
  readonly secret: string;
  readonly allowRegistration: boolean;
  readonly tokenTtlDays: number;
  readonly hooks: AuthServiceHooks;

  constructor(options: AuthServiceOptions) {
    this.users = options.users;
    this.secret = options.secret;
    this.allowRegistration = options.allowRegistration;
    this.tokenTtlDays = options.tokenTtlDays ?? 30;
    this.hooks = options.hooks ?? {};
  }

  formatUser(user: UserRecord, source: UserResponseSource): Record<string, unknown> {
    const base: Record<string, unknown> = { ...toUserDTO(user) };
    if (this.hooks.formatUser) {
      Object.assign(base, this.hooks.formatUser(user, { source }) ?? {});
    }
    return base;
  }

  private async issueToken(user: UserRecord): Promise<string> {
    return await signSessionToken(
      {
        id: user.id,
        email: user.email,
        name: user.name,
        username: user.username,
        role: user.role,
      },
      { secret: this.secret, ttlDays: this.tokenTtlDays },
    );
  }

  private registerTail: Promise<void> = Promise.resolve();

  /**
   * Registration is serialized per AuthService instance so first-user-admin
   * election and identifier uniqueness checks cannot race across requests.
   */
  async register(rawInput: RegisterInput | Record<string, unknown>): Promise<AuthResponse> {
    const previous = this.registerTail;
    let release!: () => void;
    this.registerTail = new Promise<void>((resolve) => {
      release = resolve;
    });
    await previous;
    try {
      return await this.registerUnlocked(rawInput);
    } finally {
      release();
    }
  }

  private async registerUnlocked(rawInput: RegisterInput | Record<string, unknown>): Promise<AuthResponse> {
    if (!this.allowRegistration) {
      throw new HttpError(403, ERROR_CODES.REGISTRATION_DISABLED, 'Public registration is disabled on this server');
    }
    const input = parseInput(registerInputSchema, rawInput);
    const email = normalizeEmail(input.email);
    const username = normalizeUsername(input.username);
    if (!email && !username) {
      throw new HttpError(400, ERROR_CODES.INVALID_INPUT, 'Valid email or username is required');
    }
    const fallbackName = input.name || input.displayName || username || email?.split('@')[0] || 'User';
    const name = normalizeName(fallbackName) ?? 'User';
    const ctx: AuthContext = {
      input,
      normalized: {
        email,
        username,
        name,
        password: input.password,
        tzid: input.tzid,
      },
    };
    const hookResult = ((await this.hooks.beforeRegister?.(ctx)) ?? {}) as BeforeRegisterResult;
    const passwordHash = await hashPasswordAsync(input.password);
    let user = this.users.create({
      email,
      username,
      name,
      passwordHash,
      role: hookResult.role ?? 'user',
      extras: hookResult.extras,
    });
    if (this.hooks.afterRegister) {
      await this.hooks.afterRegister(user, ctx);
      user = this.users.getRecordById(user.id) ?? user;
    }
    const token = await this.issueToken(user);
    return { token, user: this.formatUser(user, 'register') };
  }

  async login(rawInput: LoginInput | Record<string, unknown>): Promise<AuthResponse> {
    const input = parseInput(loginInputSchema, rawInput);
    const identifier = (input.identifier || input.email || input.username || '').trim();
    if (!identifier) {
      throw new HttpError(400, ERROR_CODES.INVALID_INPUT, 'Email or username is required');
    }
    const user = this.users.findByLogin(identifier);
    const valid =
      user && user.passwordHash ? await verifyPasswordAsync(input.password, user.passwordHash) : false;
    if (!user || !valid) {
      throw new HttpError(401, ERROR_CODES.INVALID_CREDENTIALS, 'Invalid email or password');
    }
    let current = user;
    if (needsPasswordRehash(user.passwordHash)) {
      const rehashed = await hashPasswordAsync(input.password);
      this.users.updatePasswordHash(user.id, rehashed);
      current = this.users.getRecordById(user.id) ?? user;
    }
    const token = await this.issueToken(current);
    return { token, user: this.formatUser(current, 'login') };
  }

  async me(userId: string): Promise<{ user: Record<string, unknown> }> {
    const user = this.users.getRecordById(userId);
    if (!user) {
      throw new HttpError(401, ERROR_CODES.UNAUTHORIZED, 'User no longer exists');
    }
    return { user: this.formatUser(user, 'me') };
  }

  status(): Record<string, unknown> {
    return {
      allowRegistration: this.allowRegistration,
      sso: { ...SSO_DISABLED_STATUS },
      ...(this.hooks.statusExtras?.() ?? {}),
    };
  }

  async issueTokenForUser(userId: string): Promise<AuthResponse> {
    const user = this.users.getRecordById(userId);
    if (!user) {
      throw HttpError.notFound('User not found');
    }
    const token = await this.issueToken(user);
    return { token, user: this.formatUser(user, 'token') };
  }

  async authenticateToken(token: string): Promise<UserRecord> {
    const claims = await verifySessionToken(token, this.secret);
    const user = this.users.getRecordById(claims.sub);
    if (!user) {
      throw new HttpError(401, ERROR_CODES.UNAUTHORIZED, 'User no longer exists');
    }
    return user;
  }
}
