/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import type { Request, RequestHandler } from 'express';
import type { UserDTO } from './contract.ts';
import type { AuthService } from './auth.service.ts';
import { HttpError, asyncHandler } from './errors.ts';
import { extractBearerToken } from './tokens.ts';

declare global {
  // eslint-disable-next-line @typescript-eslint/no-namespace
  namespace Express {
    interface Request {
      user?: UserDTO;
    }
  }
}

export interface AuthMiddlewareOptions {
  service: AuthService;
  /** Allow `?token=<jwt>` as a fallback (used for WebSocket upgrade requests). */
  allowQueryToken?: boolean;
}

export interface AuthMiddleware {
  requireAuth: RequestHandler;
  optionalAuth: RequestHandler;
  authenticate: (req: Request) => Promise<UserDTO>;
}

export function createAuthMiddleware(options: AuthMiddlewareOptions): AuthMiddleware {
  const authenticate = async (req: Request): Promise<UserDTO> => {
    const token = extractBearerToken(req, options.allowQueryToken ?? false);
    if (!token) {
      throw new HttpError(401, 'UNAUTHORIZED', 'Missing Authorization Bearer token');
    }
    const user = await options.service.authenticateToken(token);
    return {
      id: user.id,
      email: user.email,
      username: user.username,
      name: user.name,
      role: user.role,
    };
  };

  const requireAuth = asyncHandler(async (req, _res, next) => {
    req.user = await authenticate(req);
    next();
  });

  const optionalAuth = asyncHandler(async (req, _res, next) => {
    const token = extractBearerToken(req, options.allowQueryToken ?? false);
    if (!token) {
      next();
      return;
    }
    req.user = await authenticate(req);
    next();
  });

  return { requireAuth, optionalAuth, authenticate };
}
