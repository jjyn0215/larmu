/**
 * Shared setup for component tests (files start with `// @vitest-environment jsdom` and import this). jsdom has no
 * layout, matchMedia or scrolling: media queries come from `media`, everything else is reset after each test.
 */
import { cleanup, render, type RenderOptions } from '@testing-library/react';
import type { ReactElement, ReactNode } from 'react';
import { afterEach, beforeEach } from 'vitest';
import { I18nProvider } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';
import type { Sky } from '../theme/sky';
import { ThemeProvider } from '../theme/ThemeProvider';

/** Media query → matches, for the next render. */
export const media = new Map<string, boolean>();
/** Listeners of each query's MediaQueryList (`useMediaQuery`), told by [changeMedia]. */
const mediaListeners = new Map<string, Set<() => void>>();

/** A media query starts or stops matching while the page is shown (the window was resized). */
export function changeMedia(query: string, matches: boolean): void {
  media.set(query, matches);
  for (const listener of mediaListeners.get(query) ?? []) listener();
}

// Node ≥25 has its own global localStorage (undefined without --localstorage-file) that hides jsdom's: use jsdom's.
const jsdomWindow = (globalThis as { jsdom?: { window: Window } }).jsdom?.window;
if (jsdomWindow) {
  for (const name of ['localStorage', 'sessionStorage'] as const) {
    Object.defineProperty(globalThis, name, { value: jsdomWindow[name], configurable: true, writable: true });
  }
}

function installStubs() {
  window.matchMedia = (query: string) => {
    const listeners = mediaListeners.get(query) ?? new Set<() => void>();
    mediaListeners.set(query, listeners);
    return {
      matches: media.get(query) ?? false, media: query, onchange: null,
      addEventListener(_type: string, listener: () => void) { listeners.add(listener); },
      removeEventListener(_type: string, listener: () => void) { listeners.delete(listener); },
      addListener() {}, removeListener() {}, dispatchEvent: () => false,
    } as unknown as MediaQueryList;
  };
  window.scrollTo = () => {};
}

beforeEach(() => {
  installStubs();
  window.history.replaceState(null, '', '/');
});

afterEach(() => {
  cleanup();
  media.clear();
  mediaListeners.clear();
  localStorage.clear();
  document.title = '';
  for (const name of ['data-sky', 'data-theme', 'data-noblur', 'lang', 'dir', 'style', 'class']) document.documentElement.removeAttribute(name);
  document.body.innerHTML = '';
});

export function Providers({ children, lang = 'ko', phase = 'dawn' }: { children: ReactNode; lang?: Lang; phase?: Sky }) {
  return (
    <I18nProvider lang={lang}>
      <ThemeProvider phase={phase}>{children}</ThemeProvider>
    </I18nProvider>
  );
}

export function renderUi(ui: ReactElement, { lang, phase, ...options }: { lang?: Lang; phase?: Sky } & Omit<RenderOptions, 'wrapper'> = {}) {
  return render(ui, { wrapper: ({ children }) => <Providers lang={lang} phase={phase}>{children}</Providers>, ...options });
}
