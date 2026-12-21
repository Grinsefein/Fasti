import type { FastiControllerDeps } from './controller-deps.ts';
import { registerCalendarProfileRoutes } from './calendar-profile.controller.ts';
import { registerCalendarCrudRoutes } from './calendar-calendars.controller.ts';
import { registerCalendarEventReadRoutes } from './calendar-events-read.controller.ts';
import { registerCalendarEventCreateRoutes } from './calendar-events-create.controller.ts';
import { registerCalendarEventUpdateRoutes } from './calendar-events-update.controller.ts';
import { registerCalendarEventDeleteRoutes } from './calendar-events-delete.controller.ts';
import { registerCalendarSchedulingRoutes } from './calendar-scheduling.controller.ts';
import { registerCalendarSyncRoutes } from './calendar-sync.controller.ts';

export function registerCalendarController(app: any, deps: FastiControllerDeps): void {
  registerCalendarProfileRoutes(app, deps);
  registerCalendarCrudRoutes(app, deps);
  registerCalendarEventReadRoutes(app, deps);
  registerCalendarEventCreateRoutes(app, deps);
  registerCalendarEventUpdateRoutes(app, deps);
  registerCalendarEventDeleteRoutes(app, deps);
  registerCalendarSchedulingRoutes(app, deps);
  registerCalendarSyncRoutes(app, deps);
}
