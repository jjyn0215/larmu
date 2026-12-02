import type { GisPort } from '../session/gis';

/**
 * Development and browser tests: Google Identity Services without Google. The “button” is ours, labelled as Google's would be
 * in the page's language and marked with its theme; One Tap only counts its calls (`window.__larmuGis`). `?gis=off` acts as a
 * blocked script, so the popup fallback shows.
 */
export function mockGis(off = new URLSearchParams(window.location.search).get('gis') === 'off'): GisPort {
  const seen: { prompts: number; theme: string | null } = { prompts: 0, theme: null };
  (window as unknown as { __larmuGis?: typeof seen }).__larmuGis = seen;
  let callback: ((credential: string) => void) | null = null;
  return {
    async start(onCredential) {
      callback = onCredential;
      await new Promise((r) => setTimeout(r, 50));
      return !off;
    },
    renderButton(el, options) {
      seen.theme = options.theme;
      const button = document.createElement('button');
      button.type = 'button';
      button.className = `gis-mock gis-mock-${options.theme}`;
      button.textContent = options.locale === 'en' ? 'Sign in with Google' : 'Google로 로그인';
      button.addEventListener('click', () => callback?.('mock-google-credential'));
      el.replaceChildren(button);
      return Promise.resolve(true);
    },
    prompt() { seen.prompts += 1; },
    cancel() {},
    async takeNonce() { return true; },
    disableAutoSelect() {},
  };
}
