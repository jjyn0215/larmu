import { useT } from '../i18n/I18nProvider';
import type { RouteDef } from './routes';

/** Empty page with its real heading; the screen itself comes with its W task (m4-m5-plan 1.3). */
export function PlaceholderPage({ route }: { route: RouteDef }) {
  const t = useT();
  return (
    <>
      <div className="web-head">
        <h1 tabIndex={-1}>{t(route.title)}</h1>
      </div>
      <section className="panel glass" aria-label={t(route.title)}>
        <p className="muted">{t('web.placeholder')}</p>
      </section>
    </>
  );
}
