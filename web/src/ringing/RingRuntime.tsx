import { useEffect } from 'react';
import type { ApiClient } from '../api';
import { apiBaseUrl } from '../app/config';
import { useIsMobileBrowser } from '../platform/media';
import { ringOffSet, subscribeRingPrefs } from '../schedules/ringPrefs';
import { useRingingEnv } from './env';
import { useNotificationPermission } from './permission';
import { emitMissed, emitRing } from './ringBus';
import { RingScheduler } from './scheduler';
import { useRingOn } from './settings';

/**
 * Runs the W8 scheduler while this browser rings: signed in, “이 브라우저에서 울리기” on, notifications allowed, not a phone or
 * tablet browser, the APIs there. Also unlocks the page's sound on the first click or key press (browsers keep audio locked
 * until then, after every reload). Renders nothing; W9 draws the ring screen from the decisions.
 */
export function RingRuntime({ api, userId, onAccountMismatch }: { api: ApiClient; userId: string; onAccountMismatch(): void }) {
  const env = useRingingEnv();
  const mobile = useIsMobileBrowser();
  const [on] = useRingOn(userId);
  const permission = useNotificationPermission();
  const active = on && permission === 'granted' && !mobile && env.supported();

  useEffect(() => {
    if (!active) return;
    const scheduler = new RingScheduler({
      api, userId, startTimer: env.startTimer, openEvents: env.openEvents(apiBaseUrl), isOff: (id) => ringOffSet(userId).has(id),
      onRing: emitRing, onMissed: emitMissed, onAccountMismatch, doc: document, win: window,
    });
    scheduler.start();
    const unsubscribe = subscribeRingPrefs(() => scheduler.reevaluate());
    return () => { unsubscribe(); scheduler.stop(); };
  }, [active, api, userId, env, onAccountMismatch]);

  useEffect(() => {
    if (!active) return;
    const unlock = () => { if (env.audio.state() === 'locked') void env.audio.unlock(); };
    document.addEventListener('pointerdown', unlock, true);
    document.addEventListener('keydown', unlock, true);
    return () => {
      document.removeEventListener('pointerdown', unlock, true);
      document.removeEventListener('keydown', unlock, true);
    };
  }, [active, env]);

  return null;
}
