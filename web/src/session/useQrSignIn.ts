import { useEffect, useRef, useState } from 'react';
import { browserDeviceName } from '../platform/browserName';
import { inAppBrowser } from '../platform/inAppBrowser';
import { useMobileKind } from '../platform/media';
import { QrSignIn, type QrView } from './qrSignIn';
import { useSession } from './SessionProvider';

/**
 * Whether the sign-in page offers “휴대폰으로 로그인” (web-qr): signed out and not at the sign-up step, not in an app's web view,
 * not on a phone's own browser (it cannot scan its own screen). Shared by the old sign-in page and web v4's.
 */
export function useQrSignInShown(): boolean {
  const { state, signup } = useSession();
  const [inApp] = useState(inAppBrowser);
  const phone = useMobileKind() === 'phone';
  return state.status === 'signedOut' && !signup && !inApp && !phone;
}

/**
 * The QR flow of a page (qrSignIn.ts): started when shown, paused while the tab is hidden, cancelled when it goes, a new one
 * after the page comes back from the back-forward cache. [renew]: a new QR after it rested (`paused`).
 */
export function useQrSignIn(): { view: QrView; renew(): void } {
  const { api, qrClaim, qrSignedIn, qrSuperseded } = useSession();
  const [view, setView] = useState<QrView>({ kind: 'starting' });
  /** Signed in or at the sign-up step as the session is now, not as this page last rendered (review M). */
  const superseded = useRef(qrSuperseded);
  superseded.current = qrSuperseded;
  const take = useRef(qrSignedIn);
  take.current = qrSignedIn;
  const claim = useRef(qrClaim);
  claim.current = qrClaim;
  const flow = useRef<QrSignIn | null>(null);
  /** A page restored from the back-forward cache stopped its flow as it left: a new one then. */
  const [round, setRound] = useState(0);
  useEffect(() => {
    const restored = (event: PageTransitionEvent) => { if (event.persisted) setRound((n) => n + 1); };
    window.addEventListener('pageshow', restored);
    return () => window.removeEventListener('pageshow', restored);
  }, []);
  useEffect(() => {
    const made = new QrSignIn({
      api, deviceName: browserDeviceName, onView: setView, onSession: (session) => take.current(session), signedIn: () => superseded.current(),
      claim: () => claim.current(),
    });
    flow.current = made;
    const shown = () => made.setVisible(document.visibilityState !== 'hidden');
    const gone = () => made.stop();
    shown();
    made.start();
    document.addEventListener('visibilitychange', shown);
    window.addEventListener('pagehide', gone);
    return () => {
      document.removeEventListener('visibilitychange', shown);
      window.removeEventListener('pagehide', gone);
      made.stop();
      if (flow.current === made) flow.current = null;
    };
  }, [api, round]);
  return { view, renew: () => flow.current?.renew() };
}
