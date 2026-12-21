import { isValidTimeZone } from '../utils/time.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarProfileRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.get('/api/calendar/profile', authMiddleware, async (req: any, res: any) => {
    const user = await db.get('SELECT id, email, name, secondary_tzid, working_hours_json FROM users WHERE id = ?', [req.user.id]);
    if (!user) return res.status(404).json({ error: 'User not found' });
    let workingHours = { days: [1, 2, 3, 4, 5], startMin: 540, endMin: 1020 };
    try { workingHours = JSON.parse(user.working_hours_json); } catch {}
    res.json({ id: user.id, email: user.email, name: user.name, secondaryTzid: user.secondary_tzid || '', workingHours });
  });

  app.patch('/api/calendar/profile', authMiddleware, async (req: any, res: any) => {
    try {
      const user = await db.get('SELECT * FROM users WHERE id = ?', [req.user.id]);
      if (!user) return res.status(404).json({ error: 'User not found' });
      const secondaryTzid = req.body.secondaryTzid !== undefined
        ? (isValidTimeZone(req.body.secondaryTzid) ? req.body.secondaryTzid : '')
        : (user.secondary_tzid || '');
      let workingHours = user.working_hours_json;
      if (req.body.workingHours && typeof req.body.workingHours === 'object') {
        const wh = req.body.workingHours;
        const clean = {
          days: Array.isArray(wh.days) ? wh.days.map(Number).filter((d) => d >= 0 && d <= 6) : [1, 2, 3, 4, 5],
          startMin: Math.max(0, Math.min(1425, Number(wh.startMin ?? 540))),
          endMin: Math.max(15, Math.min(1440, Number(wh.endMin ?? 1020))),
        };
        workingHours = JSON.stringify(clean);
      }
      await db.run('UPDATE users SET secondary_tzid = ?, working_hours_json = ? WHERE id = ?', [secondaryTzid, workingHours, req.user.id]);
      res.json({ secondaryTzid, workingHours: JSON.parse(workingHours) });
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });
}
