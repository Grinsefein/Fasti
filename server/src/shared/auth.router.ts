/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import express from 'express';
import type { RequestHandler, Router } from 'express';
import type { AuthService } from './auth.service.ts';
import { asyncHandler } from './errors.ts';

export interface AuthRouterDeps {
  service: AuthService;
  requireAuth: RequestHandler;
}

/** Canonical auth endpoints mounted at /api/v1/auth. */
export function createAuthRouter(deps: AuthRouterDeps): Router {
  const router = express.Router();
  const { service, requireAuth } = deps;

  router.post(
    '/register',
    asyncHandler(async (req, res) => {
      const result = await service.register(req.body ?? {});
      res.status(201).json(result);
    }),
  );

  router.post(
    '/login',
    asyncHandler(async (req, res) => {
      const result = await service.login(req.body ?? {});
      res.json(result);
    }),
  );

  router.get(
    '/me',
    requireAuth,
    asyncHandler(async (req, res) => {
      const result = await service.me(req.user!.id);
      res.json(result);
    }),
  );

  router.get(
    '/status',
    asyncHandler(async (_req, res) => {
      res.json(service.status());
    }),
  );

  router.post('/logout', (_req, res) => {
    res.status(204).end();
  });

  return router;
}
