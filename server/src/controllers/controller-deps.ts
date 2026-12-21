import type { RequestHandler } from 'express';
import type { SqliteDatabase } from '../shared/index.ts';
import type { CalendarHelpers } from '../services/calendar-data.service.ts';

export interface FastiControllerDeps {
  db: SqliteDatabase;
  authMiddleware: RequestHandler;
  helpers: CalendarHelpers;
}
