import { useId, useLayoutEffect, useMemo, useRef, useState, type FocusEvent, type KeyboardEvent } from 'react';
import { focusElement } from '../a11y/focus';
import type { Group } from '../api';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { LoadProblem } from '../components/LoadProblem';
import { Icon } from '../components/Icon';
import { useI18n } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useMediaQuery } from '../platform/media';
import { useWidthAtLeast } from '../platform/useWidth';
import { makeFormats } from '../schedules/format';
import { useProfile, useSession } from '../session/SessionProvider';
import { GroupAlarms } from './GroupAlarms';
import { GroupMembers } from './GroupMembers';
import { GroupStatus } from './GroupStatus';
import { Orb } from './Orb';
import { useGroups, useOwnerNotice } from './useGroup';
import { apiLanguage } from '../i18n/languages';

const TABS = ['status', 'members', 'alarms'] as const;
type Tab = (typeof TABS)[number];

/** Width of the groups area from which the list of groups sits beside the chosen group (260px list + the group). */
export const GROUPS_BESIDE_MIN = 880;
/** Where it cannot be measured: one column up to this viewport width. */
export const GROUPS_ONE_COLUMN = '(max-width: 1099px)';

/**
 * W3 groups (design web.js groupsPage): my groups on the side, the chosen one with its owner notice and three tabs —
 * status (read-only, public responses only), members & roles, alarms & my participation. `?g=` and `?tab=` keep the choice
 * in the address (replace, so Back leaves the page). Leaving a group (deleting it, an owner alone, PRD rev 13) is at the end
 * of 멤버와 권한. Groups are made in the app (design); invite links open InvitePage.
 */
export default function GroupsPage({ route }: { route: RouteDef }) {
  const { t, lang } = useI18n();
  const { api } = useSession();
  const profile = useProfile();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const view = useMemo(() => ({ displayZoneId: profile.displayZoneId, formatLocale: profile.formatLocale, hourCycle: profile.hourCycle, uiLanguage: apiLanguage(lang) }),
    [profile.displayZoneId, profile.formatLocale, profile.hourCycle, lang]);
  const { part, groups, list, group, gid, tab, setTab, detail, shownDetail, occ, groupAlarms, onDetail, onGroup, reloadGroup, onAlarm, onGone, pick: show } =
    useGroups(api, view, TABS, { pickFirst: true });
  // The list of groups beside the group where both fit (880px), else a “switch group” button by its name (design/web-v2 그룹).
  const [box, setBox] = useState<HTMLElement | null>(null);
  const besideFits = useWidthAtLeast(box, GROUPS_BESIDE_MIN);
  const oneColumnFallback = useMediaQuery(GROUPS_ONE_COLUMN);
  const beside = besideFits ?? !oneColumnFallback;
  const [picking, setPicking] = useState(false);
  // The list opened behind “switch group” belongs to the narrow layout: once it sits beside (or there is no other group to
  // switch to), it is closed, so narrowing again does not bring it back open (step 4 review).
  const switchable = !beside && list.length > 1;
  if (picking && !switchable) setPicking(false);
  const pickerId = useId();
  const switchButton = useRef<HTMLButtonElement>(null);
  const pick = (groupId: string) => {
    show(groupId);
    if (!beside) { setPicking(false); switchButton.current?.focus(); }
  };
  /** Esc in the open list (or on its button) closes it; focus goes back to “switch group”. */
  const onPickerKey = (e: KeyboardEvent) => {
    if (e.key !== 'Escape' || !picking) return;
    e.preventDefault();
    setPicking(false);
    switchButton.current?.focus();
  };
  /** The group card or “switch group” that had focus last, so a change of layout (beside ⇄ narrow) keeps focus near it. */
  const lastFocus = useRef<{ el: Element; groupId: string | null } | null>(null);
  const onAreaFocus = (e: FocusEvent) => {
    const target = e.target as Element;
    const card = target.closest<HTMLElement>('[data-group-card]');
    lastFocus.current = card ? { el: target, groupId: card.dataset.groupCard ?? null }
      : target === switchButton.current ? { el: target, groupId: null } : null;
  };
  useLayoutEffect(() => {
    // The list beside and the one behind the button are different elements, and the button exists only narrow: the one that
    // had focus is gone with the change — wide, the same group's card (from the button: the shown group's); narrow, the
    // button, else the page heading. Not if focus has gone somewhere else since.
    const was = lastFocus.current;
    if (!was || was.el.isConnected) return;
    const active = document.activeElement;
    if (active && active !== document.body) return;
    const id = was.groupId ?? gid;
    const card = box ? [...box.querySelectorAll<HTMLElement>('[data-group-card]')].find((c) => c.dataset.groupCard === id) : undefined;
    if (!focusElement(beside ? card : switchButton.current)) focusElement(document.getElementById('groups-title'));
  }, [beside]);
  const groupList = (id?: string) => (
    <nav id={id} className="gpick" aria-label={t('web.groups')} onKeyDown={id ? onPickerKey : undefined}>
      {list.map((g) => (
        <button key={g.groupId} type="button" className="gcard glass" data-group-card={g.groupId} aria-current={g.groupId === gid ? 'true' : undefined}
          onClick={() => pick(g.groupId)}>
          <span className="top">
            <Orb color={g.color} groupId={g.groupId} size={44} />
            <span className="gtxt">
              <span className="nm">{g.name}</span>
              <span className="sub">{t('web.grp.members', { n: g.memberCount })}</span>
              {g.archived ? <span className="sub">{t('grp.archived')}</span> : null}
            </span>
          </span>
        </button>
      ))}
    </nav>
  );

  return (
    <>
      <div className="web-head">
        <div>
          <h1 id="groups-title" tabIndex={-1}>{t(route.title)}</h1>
        </div>
      </div>
      {groups.status === 'loading' ? <p className="muted" role="status">{t('web.loading')}</p>
        : groups.status === 'error' ? <LoadProblem failure={groups.failure} onRetry={groups.reload} />
        : !group ? (
          // No group: what to do next — open the invite link that was received; groups are made in the app (design/web-v2 오류·빈 상태).
          <section className="panel glass" aria-labelledby="no-groups">
            <div className="empty-state">
              <h2 id="no-groups">{t('web.noGroups.title')}</h2>
              <p>{t('web.noGroups.next')}</p>
            </div>
          </section>
        ) : (
          <div ref={setBox} className={beside ? 'web-gcols' : 'web-gcols one'} onFocus={onAreaFocus}>
            {beside ? groupList() : null}
            <div>
              {/* The group's name and the member count in one block; narrow, the switch to another group sits by it. */}
              <div className="wg-head">
                <Orb color={group.color} groupId={group.groupId} size={48} />
                <div className="grow">
                  <h2>{group.name}</h2>
                  {/* The count, then the archive if any — one fact per line; my role is in 멤버와 권한 (copy-diet §3 B). */}
                  <p className="muted small">{t('web.grp.members', { n: group.memberCount })}</p>
                  {group.archived ? <p className="muted small">{t('grp.archived')}</p> : null}
                </div>
                {switchable ? (
                  <Button ref={switchButton} size="sm" icon="chevDown" aria-expanded={picking} aria-controls={pickerId} onClick={() => setPicking((v) => !v)}
                    onKeyDown={onPickerKey}>
                    {t('web.grp.switch')}
                  </Button>
                ) : null}
              </div>
              {switchable && picking ? groupList(pickerId) : null}
              <Tabs tab={tab} onTab={(k) => setTab(k === 'status' ? null : k, { replace: true })} />
              <section className="panel glass" role="tabpanel" id="wgt-panel" aria-labelledby={`wgt-tab-${tab}`} tabIndex={0}>
                {/* After the tabs, not before them: what this group is for comes first (design/web-v2 문제 7). */}
                {/* Keyed by group: its “OK” state is that group's change, not carried to the next group shown. */}
                <OwnerNotice key={group.groupId} group={group} userId={profile.userId} onHandOn={() => setTab('members', { replace: true })} />
                {tab === 'status' ? (
                  <GroupStatus page={occ} members={shownDetail?.members ?? []} color={group.color} groupId={gid} me={profile.userId} f={f} onRetry={occ.reload} />
                ) : tab === 'members' ? (
                  shownDetail ? <GroupMembers api={api} group={group} detail={shownDetail} alarms={groupAlarms} me={profile.userId} f={f} onDetail={onDetail} onReload={reloadGroup}
                    onGone={onGone} />
                    : detail.status === 'error' ? <LoadProblem failure={detail.failure} onRetry={detail.reload} />
                    : <p className="muted" role="status">{t('web.loading')}</p>
                ) : (
                  <GroupAlarms api={api} group={group} alarms={groupAlarms} f={f} part={part} onAlarm={onAlarm} onGroup={onGroup} onReload={reloadGroup} />
                )}
              </section>
            </div>
          </div>
        )}
    </>
  );
}

/** Group view tabs (design: tablist, ←/→/Home/End move, Enter/Space choose; README 웹 그룹 탭 키보드). */
function Tabs({ tab, onTab }: { tab: Tab; onTab(t: Tab): void }) {
  const { t } = useI18n();
  const list = useRef<HTMLDivElement>(null);
  const onKeyDown = (e: KeyboardEvent) => {
    const items = Array.from(list.current?.querySelectorAll<HTMLElement>('[role="tab"]') ?? []);
    const i = items.indexOf(document.activeElement as HTMLElement);
    if (i < 0) return;
    const rtl = list.current ? getComputedStyle(list.current).direction === 'rtl' : false;
    let j: number | null = null;
    if (e.key === 'ArrowRight') j = i + (rtl ? -1 : 1);
    else if (e.key === 'ArrowLeft') j = i - (rtl ? -1 : 1);
    else if (e.key === 'Home') j = 0;
    else if (e.key === 'End') j = items.length - 1;
    else if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onTab(TABS[i]); return; }
    if (j === null) return;
    e.preventDefault();
    items[(j + items.length) % items.length].focus();
  };
  const label: Record<Tab, StringKey> = { status: 'web.gt.status', members: 'web.gt.members', alarms: 'web.gt.alarms' };
  return (
    <div ref={list} className="wtabs" role="tablist" aria-label={t('web.groupTabs')} onKeyDown={onKeyDown}>
      {TABS.map((k) => (
        <button key={k} type="button" role="tab" id={`wgt-tab-${k}`} aria-controls="wgt-panel" aria-selected={tab === k} tabIndex={tab === k ? 0 : -1}
          onClick={() => onTab(k)}>{t(label[k])}</button>
      ))}
    </div>
  );
}

/**
 * G9b: “you're now the owner” — the server sends `ownerChange` to the current owner only; the web also checks the role.
 * “OK” hides it on this browser for that change. Wording by reason: left (join order), account deleted, handed over.
 * TODO(design Q2): the previous owner's name is shown as the server gives it (their current name, G9b exception to D5)
 * until the wording decision; an anonymous text is used when the server sends none.
 */
function OwnerNotice({ group, userId, onHandOn }: { group: Group; userId: string; onHandOn(): void }) {
  const { t } = useI18n();
  const notice = useOwnerNotice(group, userId);
  if (!notice.shown) return null;
  // web-simple: the notice is its title and its two buttons (why it came is in the group's history in the app).
  return (
    <div className="note callout owner-note" role="status">
      <Icon name="crown" size={20} />
      <div>
        <b>{t('own.newB')}</b>
        <div className="note-acts">
          <Button size="sm" onClick={onHandOn}>{t('own.handOn')}</Button>
          <Button size="sm" variant="text" onClick={notice.dismiss}>{t('common.ok')}</Button>
        </div>
      </div>
    </div>
  );
}
