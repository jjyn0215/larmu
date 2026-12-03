import { useMemo, type ReactNode } from 'react';
import type { RouteDef } from '../app/routes';
import { Icon, type IconName } from '../components/Icon';
import { Segmented } from '../components/Segmented';
import { useI18n } from '../i18n/I18nProvider';
import { makeFormats } from '../schedules/format';
import { useZonePlaces } from '../schedules/zoneNames';
import { useProfile, useSession } from '../session/SessionProvider';
import { useScheme, type Scheme } from '../theme/scheme';
import operator from '../operator.json';
import { DeletePanel } from './DeletePanel';
import { ExportPanel } from './ExportPanel';
import { useRecentSignIn } from './recentSignIn';
import { LANGUAGE_IDS, policyBase, resolveLang, siteBase } from '../i18n/languages';
import type { StringKey } from '../i18n/strings';

/**
 * W5 account & data (design web.js accountPage, PRD FR-019): who I am and my format settings (read-only here), export my
 * data, delete the account (with owned groups handed over, D1), and the operator & contact rows. Operator name, contact
 * email and the privacy policy are placeholders until the user fills them in before launch (D7): no real personal data here.
 */
export default function AccountPage({ route }: { route: RouteDef }) {
  const { t, lang: shown } = useI18n();
  const { api, deletion } = useSession();
  const profile = useProfile();
  // The zone as everywhere else: the place in the UI language with today's offset (`서울 (UTC+9)`), not the IANA id.
  const f = useMemo(() => makeFormats(t, shown, profile), [t, shown, profile]);
  useZonePlaces(f.lang); // re-rendered when the language's city table arrives
  const zone = f.zoneLabel(profile.displayZoneId);
  const recent = useRecentSignIn();
  const [scheme, setScheme] = useScheme();
  // The account's UI language by name (`lang.<id>`, every languages.json language has one); an unknown tag reads as en.
  const lang = `lang.${resolveLang(profile.uiLanguage, LANGUAGE_IDS) ?? 'en'}` as StringKey;
  // The public pages in the language this screen is shown in (as the devices page's link), not the profile's setting;
  // the policies are ko and en only.
  const site = (page: string) => (page === 'support' ? siteBase(shown) : policyBase(shown));
  return (
    <>
      <div className="web-head">
        <div>
          <h1 tabIndex={-1}>{t(route.title)}</h1>
        </div>
      </div>
      {/* design/web-v2 계정, 내 데이터, 삭제: profile and formats (read-only here, changed in the app — no badge says so twice),
          my data, help and policies, then deletion in its own danger area with its steps. */}
      <div className="web-cols2 acct-top">
        <section className="panel glass" aria-labelledby="acc-profile">
          <div className="sec-head"><h2 id="acc-profile">{t('web.acc.profile')}</h2></div>
          <Prop icon="user" label={t('web.p.name')}>{profile.displayName}</Prop>
          {profile.email ? <Prop icon="send" label={t('web.p.email')}>{profile.email}</Prop> : null}
        </section>
        <section className="panel glass" aria-labelledby="acc-format">
          <div className="sec-head"><h2 id="acc-format">{t('web.acc.format')}</h2></div>
          <Prop icon="globe" label={t('set.lang')}>{t(lang)}</Prop>
          <Prop icon="clock" label={t('set.timeFmt')}>{t(profile.hourCycle === 'H12' ? 'set.h12' : 'set.h24')}</Prop>
          <Prop icon="tz" label={t('set.tz')}>{zone}</Prop>
          {/* Light or dark for this browser (user decision 2026-12-01): the system's by default; kept here, not on the server. */}
          <Prop icon="moon" label={t('web.acc.scheme')}>
            <Segmented<Scheme> label={t('web.acc.scheme')} value={scheme} onChange={setScheme}
              options={[{ value: 'system', label: t('web.scheme.system') }, { value: 'light', label: t('web.scheme.light') }, { value: 'dark', label: t('web.scheme.dark') }]} />
          </Prop>
        </section>
      </div>
      <div className="web-cols2">
        <ExportPanel api={api} recent={recent} locked={deletion !== null} />
        <section className="panel glass" aria-labelledby="sup-h">
          <h2 id="sup-h">{t('web.acc.help')}</h2>
          {/* Published on purpose (user decision 2026-12-01), as on the support and policy pages (src/operator.json). */}
          <Prop icon="user" label={t('set.operator')}>{operator.name}</Prop>
          <Prop icon="send" label={t('set.contact')}><a className="acct-mail" href={`mailto:${operator.email}`}>{operator.email}</a></Prop>
          {/* The public pages (step 2): support, privacy policy and terms, each where it is asked about. */}
          <ul className="acct-links">
            {([['support', 'web.site.footer.support'], ['privacy', 'web.site.footer.privacy'], ['terms', 'web.site.footer.terms']] as const).map(([page, key]) => (
              <li key={page}><a href={`${site(page)}/${page}/`}><Icon name="link" size={18} /><span>{t(key)}</span><Icon name="chev" size={18} /></a></li>
            ))}
          </ul>
        </section>
      </div>
      <DeletePanel api={api} me={profile.userId} recent={recent} />
      {recent.dialog}
    </>
  );
}

function Prop({ icon, label, children }: { icon: IconName; label: string; children: ReactNode }) {
  return (
    <div className="prop">
      <span className="pk"><Icon name={icon} size={18} />{label}</span>
      <div className="pv">{children}</div>
    </div>
  );
}
