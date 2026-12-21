import path from 'node:path';
import express from 'express';
import cors from 'cors';
import {
  apiNotFoundHandler,
  createAuthMiddleware,
  createAuthRouter,
  createHealthRouter,
  errorHandler,
} from './shared/index.ts';
import { APP_ID, SERVICE_NAME, VERSION } from './constants.ts';
import { config, serverRoot } from './config.ts';
import { openAndInitDb } from './db/database.ts';
import { createFastiAuthService } from './services/auth.ts';
import { createCalendarHelpers } from './services/calendar-data.service.ts';
import { registerCalendarController } from './controllers/calendar.controller.ts';
import { registerRsvpController } from './controllers/rsvp.controller.ts';
import { registerSharingController } from './controllers/sharing.controller.ts';

export interface CreateAppOptions {
  dbPath?: string;
  jwtSecret?: string;
  feedSecret?: string;
  allowRegistration?: boolean;
}

export async function createApp(opts: CreateAppOptions = {}) {
  const db = await openAndInitDb(opts.dbPath || config.dbPath);
  const jwtSecret = opts.jwtSecret || config.jwtSecret;
  const feedSecret = opts.feedSecret || config.feedSecret || jwtSecret;
  const allowRegistration =
    opts.allowRegistration !== undefined ? opts.allowRegistration : config.allowRegistration;

  const authService = createFastiAuthService({
    db,
    secret: jwtSecret,
    allowRegistration,
    tokenTtlDays: config.tokenTtlDays,
  });
  const auth = createAuthMiddleware({ service: authService });
  const helpers = createCalendarHelpers(db, feedSecret);

  const app = express();
  app.use(cors());
  app.use(express.json({ limit: '8mb' }));
  app.use(express.urlencoded({ extended: false }));
  app.use(express.static(path.join(serverRoot, 'public')));

  app.use(
    createHealthRouter({
      app: APP_ID,
      service: SERVICE_NAME,
      version: VERSION,
      allowRegistration,
      extra: () => ({
        schema: 'blueprint-normalized',
        allowRegistration,
        serverTime: Date.now(),
      }),
    }),
  );

  app.use(
    '/api/v1/auth',
    createAuthRouter({
      service: authService,
      requireAuth: auth.requireAuth,
    }),
  );

  const deps = { db, authMiddleware: auth.requireAuth, helpers };
  registerCalendarController(app, deps);
  registerRsvpController(app, deps);
  registerSharingController(app, deps);

  app.use(apiNotFoundHandler);
  app.use(errorHandler);

  return { app, db };
}
