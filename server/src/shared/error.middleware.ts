/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import type { ErrorRequestHandler, RequestHandler } from 'express';
import { ERROR_CODES } from './contract.ts';
import { HttpError, normalizeError } from './errors.ts';

export const apiNotFoundHandler: RequestHandler = (req, res, next) => {
  if (req.path && req.path.startsWith('/api/')) {
    res.status(404).json({ error: 'Not found', code: ERROR_CODES.NOT_FOUND });
    return;
  }
  next();
};

export const errorHandler: ErrorRequestHandler = (err, _req, res, _next) => {
  if (res.headersSent) return;
  const anyErr = err as { type?: string; code?: string } | null;
  if (anyErr && anyErr.type === 'entity.parse.failed') {
    res.status(400).json({ error: 'Invalid JSON request body.', code: ERROR_CODES.INVALID_INPUT });
    return;
  }
  if (anyErr && anyErr.code === 'LIMIT_FILE_SIZE') {
    res.status(413).json({
      error: 'Uploaded file exceeds maximum allowed size.',
      code: ERROR_CODES.INVALID_INPUT,
    });
    return;
  }
  const normalized = err instanceof HttpError ? err : normalizeError(err);
  if (normalized.status >= 500) {
    console.error('[error]', err);
  }
  const body: Record<string, unknown> = { error: normalized.message, code: normalized.code };
  if (normalized.details !== undefined) body.details = normalized.details;
  res.status(normalized.status).json(body);
};
