import type { ReactNode } from 'react';
import type { RouteDef } from '../app/routes';
import { Icon, type IconName } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { useProfile, useSession } from '../session/SessionProvider';
import { DeletePanel } from './DeletePanel';
import { ExportPanel } from './ExportPanel';
import { useRecentSignIn } from './recentSignIn';

/**
 * W5 account & data (design web.js accountPage, PRD FR-019): who I am and my format settings (read-only here), export my
 * data, delete the account (with owned groups handed over, D1), and the operator & contact rows. Operator name, contact
 * email and the privacy policy are placeholders until the user fills them in before launch (D7): no real personal data here.
 */
export default function AccountPage({ route }: { route: RouteDef }) {
  const t = useT();
  const { api, deletion } = useSession();
  const profile = useProfile();
  const recent = useRecentSignIn();
  const lang = profile.uiLanguage === 'en' ? 'lang.en' : 'lang.ko';

  return (
    <>
      <div className="web-head">
        <div>
          <h1 tabIndex={-1}>{t(route.title)}</h1>
          <p>{t('web.accountSub')}</p>
        </div>
      </div>
      <section className="panel glass" aria-label={t('web.nav.account')}>
        <Prop icon="user" label={t('web.p.name')}>{profile.displayName}</Prop>
        {profile.email ? <Prop icon="send" label={t('web.p.email')}>{profile.email}</Prop> : null}
        <Prop icon="globe" label={t('set.lang')}>{t(lang)}</Prop>
        <Prop icon="clock" label={t('set.timeFmt')}>{t(profile.hourCycle === 'H12' ? 'set.h12' : 'set.h24')}</Prop>
        <Prop icon="tz" label={t('set.tz')}>{profile.displayZoneId}</Prop>
      </section>
      <div className="web-cols2">
        <ExportPanel api={api} recent={recent} locked={deletion !== null} />
        <DeletePanel api={api} me={profile.userId} recent={recent} />
      </div>
      <section className="panel glass mt" aria-labelledby="sup-h">
        <h2 id="sup-h">{t('set.support')}</h2>
        <Prop icon="user" label={t('set.operator')}>{t('set.operatorVal')}</Prop>
        <Prop icon="send" label={t('set.contact')}>{t('set.tbd')}</Prop>
        <Prop icon="link" label={t('set.policy')}>{t('set.tbd')}</Prop>
      </section>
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
