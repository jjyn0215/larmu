import type { z } from 'zod';
import type { schemas } from '../api';
import { Icon } from '../components/Icon';
import { LoadProblem } from '../components/LoadProblem';
import { useT, type Translate } from '../i18n/I18nProvider';
import type { Loadable } from '../schedules/data';
import type { Formats } from '../schedules/format';
import { Orb } from './Orb';

type OccurrencesPage = z.infer<typeof schemas.GroupOccurrencesPage>;
type Occurrence = OccurrencesPage['items'][number];
type MemberView = Occurrence['members'][number];
type Member = z.infer<typeof schemas.GroupMemberDto>;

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

/**
 * Status tab (design web.js statusTab, read-only): today's occurrences of the group in the display zone, the rows the server
 * sends — mine and members who share (D4: private members never arrive, only `hiddenCount`) — and “updated” = the newest
 * public response (`publicUpdatedAt`, FR-012), so private activity never moves it. No group action exists on the web.
 */
export function GroupStatus({ page, members, color, groupId, me, f, onRetry }: {
  page: Loadable<OccurrencesPage>; members: readonly Member[]; color: number | null | undefined; groupId: string; me: string; f: Formats; onRetry(): void;
}) {
  const t = useT();
  if (page.status === 'loading') return <p className="muted" role="status">{t('web.loading')}</p>;
  if (page.status === 'error') {
    return <LoadProblem failure={page.failure} onRetry={onRetry} />;
  }
  const roles = new Map(members.map((m) => [m.userId, m.role]));
  const items = page.value.items;
  return (
    <div>
      {items.length === 0 ? <p className="muted">{t('web.noOcc')}</p> : items.map((occ) => {
        const day = f.relativeDay(occ.displayLocalDate, f.today()) ?? f.dayLabel(occ.displayLocalDate);
        const rows = occ.members.filter((m) => m.visible || m.userId === me);
        return (
          <section key={occ.occurrenceId} className="occ-block" aria-label={`${occ.title}, ${t('grp.occOf', { day, time: f.instantTime(occ.plannedAt) })}`}>
            <h3>{occ.title}<span className="occ-when">{t('grp.occOf', { day, time: f.instantTime(occ.plannedAt) })}</span></h3>
            <p className="muted small">
              {occ.publicUpdatedAt ? t('grp.updated', { time: f.instantTime(occ.publicUpdatedAt) }) : t('grp.noPublic')}
            </p>
            <ul className="resp-list">
              {rows.map((m) => {
                const [t1, t2] = statusText(t, f, m);
                const role = roles.get(m.userId);
                const mine = m.userId === me;
                return (
                  <li key={m.userId} className="resp">
                    <Orb color={color} groupId={groupId} size={36} text={Array.from(m.displayName)[0] ?? ''} />
                    <div className="grow">
                      <div className="t1">{m.displayName}{mine ? ` ${t('common.meTag')}` : ''}</div>
                      <div className="t2">{role ? t(`role.${role.toLowerCase() as 'owner' | 'admin' | 'member'}`) : ''}</div>
                      {mine && !m.visible ? <div className="t2">{t('web.grp.onlyMe')}</div> : null}
                    </div>
                    <div className="resp-st">{t1}{t2 ? <small>{t2}</small> : null}</div>
                  </li>
                );
              })}
              {occ.hiddenCount > 0 ? (
                <li className="resp private">
                  <span className="lockcircle" aria-hidden="true"><Icon name="lock" size={18} /></span>
                  <div className="grow"><div className="t1">{t('grp.hidden', { n: occ.hiddenCount })}</div></div>
                </li>
              ) : null}
            </ul>
          </section>
        );
      })}
    </div>
  );
}
