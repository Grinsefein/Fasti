/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import express from 'express';
import type { RequestHandler, Router } from 'express';
import type { HealthPayload } from './contract.ts';

export interface HealthOptions {
  app: string;
  service: string;
  version: string;
  allowRegistration: boolean;
  extra?: () => Record<string, unknown>;
}

export function buildHealthPayload(options: HealthOptions): HealthPayload {
  return {
    status: 'ok',
    ok: true,
    service: options.service,
    app: options.app,
    version: options.version,
    time: Date.now(),
    auth: { allowRegistration: options.allowRegistration },
    sso: { enabled: false },
    ...(options.extra?.() ?? {}),
  };
}

/** Serves both canonical /api/v1/health and legacy /api/health. Mount at app root. */
export function createHealthRouter(options: HealthOptions): Router {
  const router = express.Router();
  const handler: RequestHandler = (_req, res) => {
    res.json(buildHealthPayload(options));
  };
  router.get('/api/v1/health', handler);
  router.get('/api/health', handler);
  return router;
}
