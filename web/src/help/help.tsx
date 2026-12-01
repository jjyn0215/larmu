import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import type { ApplyKind } from '../schedules/data';
import { StatusIcon } from '../schedules/StatusLine';

/** Where the help opens: a section's heading takes focus (none: the dialog's title, its first section below). */
export type HelpSection = 'ring' | 'awake' | 'apply' | 'web';

interface HelpApi {
  /** Opens the help at [section]. [fallback]: where focus goes on close when the opener is gone (a tip that closed). */
  open(section?: HelpSection | null, fallback?: () => HTMLElement | null): void;
}

const HelpContext = createContext<HelpApi | null>(null);

/** The help of this page frame, or null outside it (a component shown on its own: no “learn more”). */
export function useHelp(): HelpApi | null {
  return useContext(HelpContext);
}

/** The status order of the definitions (design web.js legend). */
export const LEGEND: readonly ApplyKind[] = ['saved', 'delivered', 'applied', 'unknown', 'failed', 'off'];
/** What each state means, in the web's words where the shared ones join two with “·” (copy-diet §3). */
const LEGEND_D = {
  saved: 'st.d.saved', delivered: 'st.d.delivered', applied: 'st.d.applied', unknown: 'web.st.d.unknown', failed: 'web.st.d.failed', off: 'web.st.d.off',
} as const satisfies Record<ApplyKind, StringKey>;

type Shown = { section: HelpSection | null; fallback?: () => HTMLElement | null };

/**
 * The one place for the web's longer explanations (design/web-v2 문구를 줄이는 위치): how ringing on the web works and how to
 * keep the tab awake, how to read a device's apply status, what the web does and what stays in the app. Screens keep a short
 * line and link here (the top bar's “도움말”, a tip's “자세히 보기”) instead of repeating it. Decision notices (consent risks,
 * deletion, what joining shares) stay on their screens.
 */
export function HelpProvider({ children }: { children: ReactNode }) {
  const [shown, setShown] = useState<Shown | null>(null);
  // What the dialog shows while it closes (its exit animation).
  const last = useRef<Shown>({ section: null });
  if (shown) last.current = shown;
  const open = useCallback((section: HelpSection | null = null, fallback?: () => HTMLElement | null) => setShown({ section, fallback }), []);
  const api = useMemo(() => ({ open }), [open]);
  return (
    <HelpContext.Provider value={api}>
      {children}
      <HelpDialog open={shown !== null} section={last.current.section} fallback={last.current.fallback} onClose={() => setShown(null)} />
    </HelpContext.Provider>
  );
}

function HelpDialog({ open, section, fallback, onClose }: {
  open: boolean; section: HelpSection | null; fallback?: () => HTMLElement | null; onClose(): void;
}) {
  const t = useT();
  const target = useRef<HTMLHeadingElement>(null);
  const at = (s: HelpSection): { ref?: RefObject<HTMLHeadingElement | null>; tabIndex: number; id: string } =>
    ({ ref: section === s ? target : undefined, tabIndex: -1, id: `help-${s}` });
  const list = (keys: readonly StringKey[]) => <ul className="rules">{keys.map((k) => <li key={k}>{t(k)}</li>)}</ul>;
  return (
    <Dialog open={open} onClose={onClose} title={t('web.help.title')} size="lg" className="help-dialog" initialFocus={section ? target : 'title'}
      fallbackFocus={fallback} actions={<Button onClick={onClose}>{t('common.close')}</Button>}>
      <section className="help-sec" aria-labelledby="help-ring">
        <h3 {...at('ring')}>{t('web.help.ring')}</h3>
        {list(['wrs.limit1', 'wrs.limit2', 'web.wrs.limit3', 'wrs.limit4'])}
        <p className="small">{t('web.help.mobile')}</p>
        <h4 {...at('awake')}>{t('web.help.awake')}</h4>
        {list(['web.awake.chrome', 'web.awake.edge', 'web.awake.rest'])}
      </section>
      <section className="help-sec" aria-labelledby="help-apply">
        <h3 {...at('apply')}>{t('st.legend')}</h3>
        <dl className="legend">
          {LEGEND.map((k) => (
            <div key={k} className="lg-row"><dt><StatusIcon kind={k} /><b>{t(`st.${k}`)}</b></dt><dd className="muted small">{t(LEGEND_D[k])}</dd></div>
          ))}
        </dl>
        <p className="small">{t('st.notRingLong')}</p>
      </section>
      <section className="help-sec" aria-labelledby="help-web">
        <h3 {...at('web')}>{t('web.help.web')}</h3>
        <h4>{t('web.can')}</h4>
        {list(['web.help.can1', 'web.can2', 'web.help.can3'])}
        <h4>{t('web.cannot')}</h4>
        {list(['web.help.cannot1', 'web.cannot2'])}
      </section>
    </Dialog>
  );
}
