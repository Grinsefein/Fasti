/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import type { NextFunction, Request, RequestHandler, Response } from 'express';
import type { ZodType } from 'zod';
import { ERROR_CODES, type ErrorCode } from './contract.ts';

export class HttpError extends Error {
  status: number;
  code: ErrorCode;
  details?: unknown;

  constructor(status: number, code: ErrorCode, message: string, details?: unknown) {
    super(message);
    this.name = 'HttpError';
    this.status = status;
    this.code = code;
    this.details = details;
  }

  static badRequest(message: string, code: ErrorCode = ERROR_CODES.INVALID_INPUT): HttpError {
    return new HttpError(400, code, message);
  }

  static unauthorized(message = 'Authentication required', code: ErrorCode = ERROR_CODES.UNAUTHORIZED): HttpError {
    return new HttpError(401, code, message);
  }

  static forbidden(message = 'Forbidden', code: ErrorCode = ERROR_CODES.FORBIDDEN): HttpError {
    return new HttpError(403, code, message);
  }

  static notFound(message = 'Not found'): HttpError {
    return new HttpError(404, ERROR_CODES.NOT_FOUND, message);
  }

  static conflict(message: string, code: ErrorCode = ERROR_CODES.CONFLICT): HttpError {
    return new HttpError(409, code, message);
  }
}

export function parseInput<T>(schema: ZodType<T>, input: unknown): T {
  const result = schema.safeParse(input ?? {});
  if (result.success) {
    return result.data;
  }
  const issue = result.error.issues[0];
  const path = issue?.path?.length ? `${issue.path.join('.')}: ` : '';
  const message = `${path}${issue?.message ?? 'Invalid input'}`;
  throw new HttpError(400, ERROR_CODES.INVALID_INPUT, message);
}

export function asyncHandler(
  fn: (req: Request, res: Response, next: NextFunction) => unknown | Promise<unknown>,
): RequestHandler {
  return (req, res, next) => {
    Promise.resolve(fn(req, res, next)).catch(next);
  };
}

export function normalizeError(err: unknown): HttpError {
  if (err instanceof HttpError) {
    return err;
  }
  const anyErr = err as { name?: string; message?: string; issues?: unknown[]; status?: number } | null;
  if (anyErr && anyErr.name === 'ZodError') {
    return new HttpError(400, ERROR_CODES.INVALID_INPUT, anyErr.message || 'Invalid input');
  }
  const status = typeof anyErr?.status === 'number' ? anyErr.status : 500;
  const code: ErrorCode =
    status === 401
      ? ERROR_CODES.UNAUTHORIZED
      : status === 403
        ? ERROR_CODES.FORBIDDEN
        : status === 404
          ? ERROR_CODES.NOT_FOUND
          : status === 409
            ? ERROR_CODES.CONFLICT
            : status >= 500
              ? ERROR_CODES.INTERNAL_ERROR
              : ERROR_CODES.INVALID_INPUT;
  const message = status >= 500 ? 'Internal server error.' : anyErr?.message || 'Request failed';
  return new HttpError(status, code, message);
}
