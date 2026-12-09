import { useMemo, useState } from 'react';
import { newIdempotencyKey } from '../api';
import type { PreferencesUpdate } from '../api/schemas';
import type { RouteDef } from '../app/routes';
import { autoSuccessor, roleKey, useAccountDeletion, useDeletionSteps } from '../account/DeletePanel';
import { exportStateText, useExport } from '../account/ExportPanel';
import { maskEmail, useRecentSignIn, type ReauthView } from '../account/recentSignIn';
import { Avatar, Banner, Button, Dialog, Icon, Orb, Segmented, Select, Status, type StatusTone } from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { LANGS, language, policyBase, resolveLang, siteBase } from '../i18n/languages';
import type { Lang, StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import operator from '../operator.json';
import { isOnline } from '../platform/online';
import type { ApplyKind } from '../schedules/data';
import { makeFormats } from '../schedules/format';
import { useZonePlaces } from '../schedules/zoneNames';
import { useProfile, useSession } from '../session/SessionProvider';
import { useScheme, type Scheme } from '../theme/scheme';

/**
 * The account screen in web v4 (docs/web-v4-plan.md V2, design/web-v4/b2 account): who I am; the account's language and time
 * format, changeable here now (U7, PRD 개정 16: `PATCH /account/preferences`, so every device follows — the language also
 * becomes this page's); the time zone as it is (changed in the app); this browser's theme; my data (export) and signing out;
 * help and policies; deleting the account in two steps (who takes over the groups I own and what deletion does, then a recent
 * Google sign-in). The steps are the old panels' own (account/ExportPanel useExport, account/DeletePanel useAccountDeletion).
 */
const TONE: Record<ApplyKind, StatusTone> = { saved: 'info', delivered: 'info', applied: 'ok', failed: 'danger', off: 'off', unknown: 'off' };

export default function AccountScreen({ route }: { route: RouteDef }) {
  const { t, lang: shown, setLang } = useI18n();
  const { api, deletion, reloadProfile, signOut } = useSession();
  const profile = useProfile();
  const toast = useToast();
  const f = useMemo(() => makeFormats(t, shown, profile), [t, shown, profile]);
  useZonePlaces(f.lang);
  const recent = useRecentSignIn(ReauthDialogV4);
  const exp = useExport(api, recent);
  const [scheme, setScheme] = useScheme();
  const [saving, setSaving] = useState(false);
  const accountLang = resolveLang(profile.uiLanguage, LANGS) ?? shown;
  const site = (page: string) => (page === 'support' ? siteBase(shown) : policyBase(shown));

  /** A preference of the account (every device): sent with the revision it was read at, then the profile read again. */
  const save = async (change: Omit<PreferencesUpdate, 'baseRevision'>): Promise<boolean> => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return false; }
    setSaving(true);
    try {
      const r = await api.updatePreferences({ ...change, baseRevision: profile.profileRevision }, newIdempotencyKey());
      if (!r.ok) { toast.show(t('web.acc.saveFailed')); void reloadProfile(); return false; }
      await reloadProfile();
      return true;
    } finally {
      setSaving(false);
    }
  };
  const changeLang = async (next: Lang) => { if (await save({ uiLanguage: next })) setLang(next); };

  const job = exp.job ? exportStateText(exp.job) : null;
  return (
    <>
      <header className="mh"><h1 tabIndex={-1}>{t(route.title)}</h1></header>
      <div className="narrow">
        <section className="sec" aria-labelledby="acc-me">
          <h2 id="acc-me" className="vh">{t('web.acc.profile')}</h2>
          <div className="me-card">
            <Avatar name={profile.displayName} me size="lg" />
            <span className="li-t"><strong>{profile.displayName}</strong>{profile.email ? <small>{profile.email}</small> : null}</span>
          </div>
        </section>

        <section className="sec" aria-labelledby="acc-format">
          <h2 id="acc-format" className="sh">{t('web.acc.format')}</h2>
          <div className="srow">
            <span className="s-l" id="acc-lang-l">{t('set.lang')}</span>
            <div className="s-c">
              <Select<Lang> label={t('set.lang')} labelledBy="acc-lang-l" id="acc-lang" value={accountLang} disabled={saving}
                options={LANGS.map((id) => ({ value: id, label: language(id).native }))} onChange={(v) => { void changeLang(v); }} />
              <span className="s-note">{t('web.acc.allDevices')}</span>
            </div>
          </div>
          <div className="srow">
            <span className="s-l" id="acc-fmt-l">{t('set.timeFmt')}</span>
            <div className="s-c">
              <Segmented<'H23' | 'H12'> label={t('set.timeFmt')} value={profile.hourCycle === 'H12' ? 'H12' : 'H23'}
                onChange={(v) => { if (!saving) void save({ hourCycle: v }); }}
                options={[{ value: 'H23', label: t('set.h24') }, { value: 'H12', label: t('set.h12') }]} />
            </div>
          </div>
          <div className="srow">
            <span className="s-l">{t('set.tz')}</span>
            <div className="s-c">{f.zoneLabel(profile.displayZoneId)}</div>
          </div>
          <div className="srow">
            {/* This browser's own choice (user decision 2026-12-01): not the account's. */}
            <span className="s-l">{t('web.acc.scheme')}</span>
            <div className="s-c">
              <Segmented<Scheme> label={t('web.acc.scheme')} value={scheme} onChange={setScheme}
                options={[{ value: 'system', label: t('web.scheme.system') }, { value: 'light', label: t('web.scheme.light') }, { value: 'dark', label: t('web.scheme.dark') }]} />
            </div>
          </div>
        </section>

        <section className="sec" aria-labelledby="acc-data">
          <h2 id="acc-data" className="sh">{t('data.title')}</h2>
          <div className="srow">
            <span className="s-l">{t('data.export')}</span>
            <div className="s-c">
              <Button size="sm" icon="download" disabled={deletion !== null || exp.job?.state === 'preparing'} loading={exp.job?.state === 'preparing'}
                onClick={() => { void exp.start(); }}>{t('data.exportBtn')}</Button>
              {job ? (
                <span className="s-note" role="status">
                  <Status tone={TONE[job.kind]}>{t(job.text)}</Status>
                  {job.action === 'again' ? <Button size="sm" variant="text" icon="download" onClick={exp.again}>{t('exp.again')}</Button> : null}
                  {job.action === 'retry' || job.action === 'reauth' ? <Button size="sm" variant="text" onClick={exp.retry}>{t(job.action === 'reauth' ? 'exp.reauth' : 'exp.retry')}</Button> : null}
                </span>
              ) : null}
            </div>
          </div>
          <div className="srow">
            <span className="s-l">{t('set.logout')}</span>
            <div className="s-c"><Button size="sm" icon="logout" onClick={() => { void signOut(); }}>{t('set.logout')}</Button></div>
          </div>
        </section>

        <section className="sec" aria-labelledby="acc-help">
          <h2 id="acc-help" className="sh">{t('web.acc.help')}</h2>
          <div className="srow"><span className="s-l">{t('set.operator')}</span><div className="s-c">{operator.name}</div></div>
          <div className="srow"><span className="s-l">{t('set.contact')}</span><div className="s-c"><a className="link" href={`mailto:${operator.email}`}>{operator.email}</a></div></div>
          <div className="srow last">
            <span className="s-l">{t('web.help.more')}</span>
            <ul className="links s-c">
              {([['support', 'web.site.footer.support'], ['privacy', 'web.site.footer.privacy'], ['terms', 'web.site.footer.terms']] as const).map(([page, key]) => (
                <li key={page}><a href={`${site(page)}/${page}/`}><Icon name="link" size={18} /><span>{t(key)}</span></a></li>
              ))}
            </ul>
          </div>
        </section>

        <Deletion recent={recent} />
      </div>
      {recent.dialog}
    </>
  );
}

/** Deleting the account, in its own danger section (the steps are account/DeletePanel's). */
function Deletion({ recent }: { recent: ReturnType<typeof useRecentSignIn> }) {
  const { t } = useI18n();
  const { api } = useSession();
  const me = useProfile().userId;
  const d = useAccountDeletion(api, me, recent);
  if (d.deletion) return <DeletionSteps job={d.deletion} />;
  const { phase } = d;
  const choosing = phase.at === 'choosing' || phase.at === 'sending' || phase.at === 'refused';
  const notice: { title: StringKey; body?: StringKey } | null = phase.at === 'refused' ? { title: phase.why, body: phase.why === 'del.failed' ? 'del.failedBody' : undefined }
    : phase.at === 'unloaded' ? { title: 'web.loadFailed' } : phase.at === 'unanswered' ? { title: 'web.delNoAnswer' } : phase.at === 'maybe' ? { title: 'web.delMaybe' } : null;
  return (
    <section className="sec danger" aria-labelledby="acc-del">
      <h2 id="acc-del" className="sh">{t('data.deleteAccount')}</h2>
      {notice ? <Banner tone="req" icon="alert" role="alert"><strong>{t(notice.title)}</strong>{notice.body ? <> {t(notice.body)}</> : null}</Banner> : null}
      {d.problems.length ? <Banner tone="req" icon="alert" role="alert">{d.problems.join(' ')}</Banner> : null}
      {choosing ? (
        <ol className="steps">
          {d.owned.length ? (
            <li>
              <Icon name="users" />
              <strong>{t('del.ownedGroups')}</strong>
              <div className="succ">
                {d.owned.map((o) => (
                  <div key={o.group.groupId} className="succ-row">
                    <span id={`succ-${o.group.groupId}`}><Orb color={o.group.color} groupId={o.group.groupId} />{o.group.name}</span>
                    {o.members.length ? (
                      <Select label={o.group.name} labelledBy={`succ-${o.group.groupId}`} id={`succ-pick-${o.group.groupId}`} disabled={phase.at === 'sending'}
                        value={d.picked.get(o.group.groupId) ?? ''} onChange={(v) => d.pick(o.group.groupId, v)}
                        options={[{ value: '', label: autoSuccessor(o, t) }, ...o.members.map((m) => ({ value: m.userId, label: m.displayName, sub: t(roleKey(m.role)) }))]} />
                    ) : <span>{t('web.del.archive')}</span>}
                  </div>
                ))}
              </div>
            </li>
          ) : null}
          <li><Icon name="alert" /><strong>{t('web.del.impact')}</strong><small>{t('web.del.permanent')}</small></li>
        </ol>
      ) : null}
      <div className="acts">
        {phase.at === 'unanswered' ? (
          <Button variant="danger" onClick={() => { void d.resend(); }}>{t('exp.retry')}</Button>
        ) : phase.at === 'maybe' ? null : choosing ? (
          <>
            <Button onClick={d.cancel} disabled={phase.at === 'sending'}>{t('common.cancel')}</Button>
            <Button variant="danger" icon="trash" loading={phase.at === 'sending'} onClick={() => { void d.send(); }}>{t('del.reauthGo')}</Button>
          </>
        ) : (
          <Button variant="danger" icon="trash" loading={phase.at === 'loading'} onClick={() => { void d.begin(); }}>
            {t(phase.at === 'unloaded' ? 'exp.retry' : 'data.deleteAccount')}
          </Button>
        )}
      </div>
    </section>
  );
}

/** Accepted: the four steps, followed with the status token, and signing out. */
function DeletionSteps({ job }: { job: { jobId: string; statusToken: string | null } }) {
  const { t } = useI18n();
  const { api, signOutAfterDeletion, ringingStopped } = useSession();
  const rows = useDeletionSteps(api, job);
  return (
    <section className="sec danger" aria-labelledby="acc-del">
      <h2 id="acc-del" className="sh">{t('del.statusTitle')}</h2>
      <ol className="steps" role="list">
        {rows.map(([kind, title, sub]) => (
          <li key={title}><Status tone={TONE[kind]}>{t(title)}</Status><small>{t(sub)}</small></li>
        ))}
      </ol>
      <p className="s-note">{t('web.del.continues')}</p>
      {ringingStopped ? <p className="s-note">{t('web.ring.signedOutNoRing')}</p> : null}
      <div className="acts"><Button variant="primary" onClick={() => signOutAfterDeletion()}>{t('web.del.signOut')}</Button></div>
    </section>
  );
}

/** The recent Google sign-in, asked in a B2 dialog (account/recentSignIn's steps). */
const ReauthDialogV4: ReauthView = ({ confirm, prepare, onDone, onCancel }) => <Reauth confirm={confirm} prepare={prepare} onDone={onDone} onCancel={onCancel} />;

function Reauth({ confirm, prepare, onDone, onCancel }: Parameters<ReauthView>[0]) {
  const { t } = useI18n();
  const profile = useProfile();
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<StringKey | null>(null);
  const run = async () => {
    setBusy(true);
    setNotice(null);
    try {
      const result = await confirm();
      if ('validUntil' in result) onDone(result.validUntil);
      else setNotice(result.notice);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open role="alertdialog" dismissible={!busy} onClose={onCancel} title={t('reauth.title')}
      actions={<Button onClick={onCancel} disabled={busy}>{t('common.cancel')}</Button>}>
      <div className="me-card">
        <Avatar name={profile.displayName} me />
        <span className="li-t"><strong>{profile.displayName}</strong>{profile.email ? <small>{maskEmail(profile.email)}</small> : null}</span>
      </div>
      <div className="acts">
        <Button variant="primary" loading={busy} onClick={() => { void run(); }} onFocus={prepare} onPointerEnter={prepare}>{t(busy ? 'web.reauthBusy' : 'web.reauthAcct')}</Button>
      </div>
      {notice ? <Banner tone="req" icon="alert" role="alert">{t(notice)}</Banner> : null}
    </Dialog>
  );
}
