import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { mediaMatches, useMediaQuery } from '../platform/media';
import { readPref, writePref } from '../platform/prefs';
import { msUntilNextPhase, phaseOf, skyOf, skyTransitionMs, themeOf, wallClock, type Sky, type Theme, type ThemeMode } from './sky';

/** Glass blur: follow the browser (`auto`) or always use the solid fallback tokens (`off`, also for low-power machines). */
export type BlurPref = 'auto' | 'off';

export interface ThemeValue {
  /** Stage of the wall clock now. */
  phase: Sky;
  /** Stage painted (always night in always-dark mode). */
  sky: Sky;
  theme: Theme;
  mode: ThemeMode;
  setMode(mode: ThemeMode): void;
  blur: BlurPref;
  setBlur(blur: BlurPref): void;
  /** True when glass uses the solid fallback: blur off, no backdrop-filter support, or reduced transparency asked. */
  noBlur: boolean;
}

const ThemeContext = createContext<ThemeValue | null>(null);
const MODE_PREF = 'theme';
const BLUR_PREF = 'blur';

/** `backdrop-filter` (or the -webkit- one Safari still needs). No CSS.supports at all means an engine too old for it. */
export function supportsBackdrop(): boolean {
  const css = globalThis.CSS;
  if (typeof css?.supports !== 'function') return false;
  return css.supports('backdrop-filter', 'blur(1px)') || css.supports('-webkit-backdrop-filter', 'blur(1px)');
}

interface ThemeProviderProps {
  children: ReactNode;
  /** Clock source (tests). */
  now?: () => Date;
  /** Wall clock for the stage; the browser's zone when omitted (the account's display zone can be passed later). */
  timeZone?: string;
  /** Element that carries data-sky/data-theme/data-noblur; <html> so portals (dialogs) inherit the same variables. */
  target?: HTMLElement;
  /** Fixed mode (tests, previews); otherwise the saved preference. */
  mode?: ThemeMode;
  /** Fixed stage instead of the clock (tests, the dev catalogue's `?sky=`). */
  phase?: Sky;
}

export function ThemeProvider({ children, now = () => new Date(), timeZone, target, mode: fixedMode, phase: fixedPhase }: ThemeProviderProps) {
  const [savedMode, setSavedMode] = useState<ThemeMode>(() => (readPref(MODE_PREF) === 'dark' ? 'dark' : 'sky'));
  const [blur, setBlurState] = useState<BlurPref>(() => (readPref(BLUR_PREF) === 'off' ? 'off' : 'auto'));
  const nowRef = useRef(now);
  nowRef.current = now;
  const readPhase = useCallback(() => { const w = wallClock(nowRef.current(), timeZone); return phaseOf(w.hour, w.minute); }, [timeZone]);
  const [clockPhase, setPhase] = useState<Sky>(readPhase);
  const phase = fixedPhase ?? clockPhase;

  useEffect(() => {
    // Re-read at the next stage boundary (at most a minute away, so sleep/wake and DST cannot leave a stale sky for long)
    // and whenever the tab becomes visible again.
    let timer: ReturnType<typeof setTimeout> | undefined;
    const check = () => {
      setPhase(readPhase());
      clearTimeout(timer);
      timer = setTimeout(check, Math.min(60_000, msUntilNextPhase(nowRef.current(), timeZone) + 250));
    };
    const onVisible = () => {
      if (document.visibilityState === 'visible') check();
    };
    check();
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      clearTimeout(timer);
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, [readPhase, timeZone]);

  const mode = fixedMode ?? savedMode;
  const sky = skyOf(phase, mode);
  const theme = themeOf(phase, mode);
  const reducedTransparency = useMediaQuery('(prefers-reduced-transparency: reduce)');
  const [backdrop] = useState(supportsBackdrop);
  const noBlur = blur === 'off' || !backdrop || reducedTransparency;

  const applied = useRef<{ sky: Sky; theme: Theme } | null>(null);
  useLayoutEffect(() => {
    const el = target ?? document.documentElement;
    const prev = applied.current;
    // Registered (@property) colours transition along with the attribute change; reduced motion shortens it in CSS.
    const ms = skyTransitionMs(prev ? prev.sky : null, sky, prev !== null && prev.theme !== theme);
    el.style.setProperty('--sky-dur', `${mediaMatches('(prefers-reduced-motion: reduce)') && ms > 0 ? 200 : ms}ms`);
    el.dataset.sky = sky;
    el.dataset.theme = theme;
    if (noBlur) el.dataset.noblur = '1';
    else delete el.dataset.noblur;
    applied.current = { sky, theme };
  }, [target, sky, theme, noBlur]);

  const setMode = useCallback((next: ThemeMode) => {
    writePref(MODE_PREF, next === 'dark' ? 'dark' : null);
    setSavedMode(next);
  }, []);
  const setBlur = useCallback((next: BlurPref) => {
    writePref(BLUR_PREF, next === 'off' ? 'off' : null);
    setBlurState(next);
  }, []);

  const value = useMemo<ThemeValue>(() => ({ phase, sky, theme, mode, setMode, blur, setBlur, noBlur }),
    [phase, sky, theme, mode, setMode, blur, setBlur, noBlur]);
  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

export function useTheme(): ThemeValue {
  const value = useContext(ThemeContext);
  if (!value) throw new Error('useTheme outside <ThemeProvider>');
  return value;
}

/**
 * A part of the page under another sky: the ringing dialog wears the alarm time's sky, an editor preview the chosen
 * time's (README “하늘 단계”). Variables cascade from the nearest [data-sky]/[data-theme].
 */
export function SkyScope({ phase, className, children }: { phase: Sky; className?: string; children: ReactNode }) {
  const { mode } = useTheme();
  return (
    <div className={['sky-scope', className].filter(Boolean).join(' ')} data-sky={skyOf(phase, mode)} data-theme={themeOf(phase, mode)}>
      <div className="sky" aria-hidden="true" />
      {children}
    </div>
  );
}

/** The fixed sky behind the page: four-stop gradient, glow from below, stars on dark stages. */
export function SkyBackground() {
  return <div className="sky sky-page" aria-hidden="true" />;
}
