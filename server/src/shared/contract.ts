/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import { z } from 'zod';

export const CONTRACT_VERSION = '1';
export const TOKEN_ISSUER = 'lateinlabs';
export const TOKEN_AUDIENCE = 'lateinlabs';

/** Exact JWT payload claim key set (order is not significant). */
export const TOKEN_CLAIM_KEYS = [
  'sub',
  'email',
  'name',
  'username',
  'role',
  'iss',
  'aud',
  'iat',
  'exp',
] as const;

export const ERROR_CODES = {
  INVALID_INPUT: 'INVALID_INPUT',
  INVALID_CREDENTIALS: 'INVALID_CREDENTIALS',
  UNAUTHORIZED: 'UNAUTHORIZED',
  FORBIDDEN: 'FORBIDDEN',
  REGISTRATION_DISABLED: 'REGISTRATION_DISABLED',
  EMAIL_TAKEN: 'EMAIL_TAKEN',
  USERNAME_TAKEN: 'USERNAME_TAKEN',
  IDENTITY_CONFLICT: 'IDENTITY_CONFLICT',
  ADMIN_SETUP_REQUIRED: 'ADMIN_SETUP_REQUIRED',
  NOT_FOUND: 'NOT_FOUND',
  CONFLICT: 'CONFLICT',
  INTERNAL_ERROR: 'INTERNAL_ERROR',
} as const;

export type ErrorCode = (typeof ERROR_CODES)[keyof typeof ERROR_CODES];

/** Canonical user shape exposed by /me and auth responses. */
export interface UserDTO {
  id: string;
  email: string | null;
  username: string | null;
  name: string;
  role: string;
}

/** Canonical user record including credential/timestamps (server-side only). */
export interface UserRecord extends UserDTO {
  passwordHash: string | null;
  createdAt: number;
  updatedAt: number;
  raw: Record<string, unknown>;
}

export interface SessionClaims {
  sub: string;
  email: string | null;
  name: string | null;
  username: string | null;
  role: string | null;
  iss?: string;
  aud?: string;
  iat?: number;
  exp?: number;
  legacy?: boolean;
}

export interface AuthResponse {
  token: string;
  user: Record<string, unknown>;
}

export interface RegisterInput {
  email?: string;
  username?: string;
  password: string;
  name?: string;
  displayName?: string;
  tzid?: string;
  adminPasscode?: string;
}

export interface LoginInput {
  identifier?: string;
  email?: string;
  username?: string;
  password: string;
}

export interface HealthPayload {
  status: 'ok';
  ok: true;
  service: string;
  app: string;
  version: string;
  time: number;
  auth: { allowRegistration: boolean };
  sso: { enabled: boolean };
  [key: string]: unknown;
}

export const SSO_DISABLED_STATUS = { enabled: false, providers: [] as string[] } as const;

export const registerInputSchema = z.object({
  email: z.string().optional(),
  username: z.string().optional(),
  password: z.string().min(8, 'Password must be at least 8 characters.').max(200),
  name: z.string().optional(),
  displayName: z.string().optional(),
  tzid: z.string().optional(),
  adminPasscode: z.string().optional(),
});

export const loginInputSchema = z.object({
  identifier: z.string().optional(),
  email: z.string().optional(),
  username: z.string().optional(),
  password: z.string().min(1, 'Password is required.').max(200),
});

export const USERNAME_PATTERN = /^[a-z0-9_.-]{3,32}$/;
export const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+$/;
export const MIN_PASSWORD_LENGTH = 8;
