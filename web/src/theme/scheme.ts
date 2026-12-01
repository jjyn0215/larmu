import { useCallback, useEffect, useState } from 'react';
import { followSchemeAcrossTabs, readScheme, saveScheme, type Scheme } from './schemeCore';

export { applyScheme, readScheme, type Scheme } from './schemeCore';

/**
 * The choice for a control (the account page's 화면 테마): its value follows another tab's change; applying the choice to the
 * page is schemeCore's, started for the whole app in main.tsx.
 */
export function useScheme(): [Scheme, (next: Scheme) => void] {
  const [scheme, setState] = useState<Scheme>(readScheme);
  useEffect(() => followSchemeAcrossTabs(setState), []);
  const set = useCallback((next: Scheme) => {
    saveScheme(next);
    setState(next);
  }, []);
  return [scheme, set];
}
