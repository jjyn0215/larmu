import type { z } from 'zod';
import type { schemas } from '../api';
import type { Translate } from '../i18n/I18nProvider';
import type { Formats } from '../schedules/format';

type MemberView = z.infer<typeof schemas.MemberStatusView>;

/** One member's response line (design social.js respLabel) from the server's status — no counts or senders on this view. */
export function statusText(t: Translate, f: Formats, m: MemberView): [string, string] {
  const at = m.respondedAt ? f.instantTime(m.respondedAt) : '';
  // The time, and only an unusual “how” (a group command); answering oneself is the default and goes unsaid (copy-diet §3 B).
  const when = m.source === 'GROUP_APPLIED' ? (at ? t('web.resp.appliedAt', { time: at }) : t('resp.applied')) : at;
  switch (m.status) {
    case 'RINGING': return [t('resp.ringing'), at ? t('resp.since', { time: at }) : ''];
    case 'SNOOZED': return [t('web.resp.snoozed'), when];
    case 'DISMISSED': return [t('resp.dismiss'), when];
    case 'MISSED': return [t('web.resp.missed'), ''];
    case 'EXPIRED': return [t('web.resp.expired'), ''];
    default: return [t('resp.none'), ''];
  }
}
