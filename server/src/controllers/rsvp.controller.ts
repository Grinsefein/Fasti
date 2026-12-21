import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import {
  isValidTimeZone,
  parseRRule,
  buildRRuleString,
  computeCutUntilUtc,
  MAX_EXPANSION_INSTANCES,
} from '../utils/time.ts';
import { buildIcsCalendar, parseIcs, fetchExternalIcs, normalizeBasicAuth } from '../utils/ics.ts';
import {
  safeColorKey,
  resolveSharePermissions,
  deriveRoleFromPermissions,
  getCalendarAccess,
  loadEventRelations,
  serializeEvent,
  replaceAlarms,
  syncAttendeesAndCopies,
  computeBusyIntervalsForUser,
  suggestMeetingSlots,
  applySeriesSplitFollowing,
} from '../services/calendar.service.ts';
import { escapeHtml } from '../services/calendar-data.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerRsvpController(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  void helpers;

  // ---- Invitations & RSVP ----

  app.post('/api/calendar/events/:id/rsvp', authMiddleware, async (req: any, res: any) => {
    try {
      const partstat = String(req.body.partstat || req.body.status || '').toLowerCase();
      if (!['accepted', 'declined', 'tentative', 'needs-action'].includes(partstat)) {
        return res.status(400).json({ error: 'partstat must be accepted, declined, tentative, or needs-action' });
      }
      const comment = String(req.body.comment || '').slice(0, 300);
      const ev = await db.get('SELECT * FROM events WHERE id = ?', [req.params.id]);
      if (!ev) return res.status(404).json({ error: 'Event not found' });

      const uid = ev.uid || ev.id;
      const related = await db.all(
        'SELECT id, calendar_id FROM events WHERE uid = ? AND organizer_id IS ?',
        [uid, ev.organizer_id],
      );
      const now = Date.now();
      let updatedRows = 0;
      for (const r of related) {
        const resUpdate = await db.run(
          'UPDATE attendees SET partstat = ?, comment = ? WHERE event_id = ? AND LOWER(email) = LOWER(?)',
          [partstat, comment, r.id, req.user.email]
        );
        if (resUpdate.changes > 0) {
          updatedRows += resUpdate.changes;
          await db.run('UPDATE events SET updated_at = ? WHERE id = ?', [now, r.id]);
          await recordChange(db, r.calendar_id, r.id, 'upsert', now);
        }
      }
      if (!updatedRows) return res.status(403).json({ error: 'You are not listed as an attendee on this event' });
      res.json({ partstat, comment, updated: true });
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });

  app.get('/rsvp/:token', async (req: any, res: any) => {
    try {
      const att = await db.get('SELECT * FROM attendees WHERE rsvp_token = ? LIMIT 1', [req.params.token]);
      if (!att) return res.status(404).send('<h1>Invitation link not found or expired.</h1>');
      const ev = await db.get('SELECT * FROM events WHERE id = ?', [att.event_id]);
      if (!ev) return res.status(404).send('<h1>Event no longer exists.</h1>');
      res.send(`<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>RSVP — ${escapeHtml(ev.title)}</title></head>
        <body style="font-family:system-ui,sans-serif;max-width:480px;margin:40px auto;padding:24px;background:#f8fafd;color:#1f1f1f;">
          <div style="background:#fff;border:1px solid #e0e3e7;border-radius:20px;padding:24px;">
            <h2 style="margin-top:0;">${escapeHtml(ev.title)}</h2>
            <p style="color:#5f6368;font-size:14px;">${new Date(ev.start_epoch_millis).toLocaleString()} – ${new Date(ev.end_epoch_millis).toLocaleTimeString()}</p>
            ${ev.location ? `<p style="font-size:14px;">Location: ${escapeHtml(ev.location)}</p>` : ''}
            <p style="font-size:13px;">Responding as <strong>${escapeHtml(att.email)}</strong> (currently <strong>${escapeHtml(att.partstat)}</strong>)</p>
            <form method="POST" action="/rsvp/${encodeURIComponent(req.params.token)}" style="display:flex;flex-direction:column;gap:10px;">
              <input name="comment" placeholder="Optional note..." value="${escapeHtml(att.comment || '')}" style="padding:10px;border-radius:10px;border:1px solid #dadce0;" />
              <div style="display:flex;gap:8px;flex-wrap:wrap;">
                <button name="partstat" value="accepted" style="flex:1;padding:10px;border-radius:999px;border:none;background:#0b57d0;color:#fff;font-weight:600;cursor:pointer;">Yes</button>
                <button name="partstat" value="tentative" style="flex:1;padding:10px;border-radius:999px;border:1px solid #dadce0;background:#fff;font-weight:600;cursor:pointer;">Maybe</button>
                <button name="partstat" value="declined" style="flex:1;padding:10px;border-radius:999px;border:1px solid #f2b8b5;background:#fff;color:#b3261e;font-weight:600;cursor:pointer;">No</button>
              </div>
            </form>
          </div>
        </body></html>`);
    } catch (err: any) {
      res.status(500).send(err.message);
    }
  });

  app.post('/rsvp/:token', async (req: any, res: any) => {
    try {
      const partstat = String(req.body.partstat || '').toLowerCase();
      if (!['accepted', 'declined', 'tentative'].includes(partstat)) {
        return res.status(400).send('Invalid RSVP choice.');
      }
      const comment = String(req.body.comment || '').slice(0, 300);
      const att = await db.get('SELECT * FROM attendees WHERE rsvp_token = ? LIMIT 1', [req.params.token]);
      if (!att) return res.status(404).send('Invitation link not found.');
      const ev = await db.get('SELECT uid, id, organizer_id FROM events WHERE id = ?', [att.event_id]);
      if (!ev) return res.status(404).send('Event not found.');
      const now = Date.now();
      const related = await db.all(
        'SELECT id, calendar_id FROM events WHERE uid = ? AND organizer_id IS ?',
        [ev.uid || ev.id, ev.organizer_id],
      );
      for (const r of related) {
        await db.run('UPDATE attendees SET partstat = ?, comment = ? WHERE event_id = ? AND LOWER(email) = LOWER(?)', [partstat, comment, r.id, att.email]);
        await db.run('UPDATE events SET updated_at = ? WHERE id = ?', [now, r.id]);
        await recordChange(db, r.calendar_id, r.id, 'upsert', now);
      }
      res.redirect(`/rsvp/${encodeURIComponent(req.params.token)}`);
    } catch (err: any) {
      res.status(500).send(err.message);
    }
  });

}
