import { useEffect, useMemo, useRef, useState } from 'react';
import { encode } from 'uqr';
import { Button } from '../components/Button';
import { useT } from '../i18n/I18nProvider';
import { browserDeviceName } from '../platform/browserName';
import { inAppBrowser } from '../platform/inAppBrowser';
import { useMobileKind } from '../platform/media';
import { PAIRING_TTL_MS, QrSignIn, type QrView } from './qrSignIn';
import { useSession } from './SessionProvider';

/**
 * The sign-in page's “휴대폰으로 로그인” (web-qr, user decision 2026-12-09), the PC's way: a QR and its two-digit code, a bar for
 * the time left and one status line; a signed-in phone scans it in Larmu (웹이나 PC에서 로그인), picks the code and approves, and
 * this browser is signed in. Not on a phone's own browser (it cannot scan its own screen) nor in an app's web view (signed out
 * only on the sign-in page). Google's button stays as it is; this comes after it.
 */
export function QrSignInArea() {
  const t = useT();
  const { state, signup } = useSession();
  const [inApp] = useState(inAppBrowser);
  const phone = useMobileKind() === 'phone';
  if (state.status !== 'signedOut' || signup || inApp || phone) return null;
  return (
    <section className="login-qr" aria-labelledby="login-qr-title">
      <h2 id="login-qr-title">{t('web.qr.title')}</h2>
      <QrSignInPanel />
    </section>
  );
}

/** The QR flow of this page (qrSignIn.ts): started when shown, paused while the tab is hidden, cancelled when it goes. */
export function QrSignInPanel() {
  const t = useT();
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

  const status = view.kind === 'showing' ? t(view.scanned ? 'web.qr.checking' : 'web.qr.scan')
    : view.kind === 'waiting' ? t('web.qr.waiting') : view.kind === 'signingIn' ? t('web.signingIn') : '';
  return (
    <div className="qr-signin">
      <div className="qr-box" data-qr={view.kind === 'showing' ? true : undefined}>
        {view.kind === 'showing' ? <QrImage text={view.link} />
          : view.kind === 'paused' ? <Button onClick={() => flow.current?.renew()}>{t('web.qr.again')}</Button> : null}
      </div>
      {view.kind === 'showing' ? (
        <>
          <p className="qr-code">{view.code}</p>
          <TimeLeft expiresAt={view.expiresAt} />
        </>
      ) : null}
      <p className="muted small qr-status" role="status">{status}</p>
    </div>
  );
}

/** The QR as an SVG path of its dark modules (error correction M, the standard 4-module quiet zone), runs of a row merged. */
export function QrImage({ text }: { text: string }) {
  const { path, size } = useMemo(() => qrPath(text), [text]);
  return (
    <svg className="qr-img" viewBox={`0 0 ${size} ${size}`} shapeRendering="crispEdges" aria-hidden="true" focusable="false">
      <path d={path} />
    </svg>
  );
}

export function qrPath(text: string): { path: string; size: number } {
  const { data, size } = encode(text, { ecc: 'M', border: 4 });
  let path = '';
  data.forEach((row, y) => {
    for (let x = 0; x < row.length; x++) {
      if (!row[x]) continue;
      let end = x;
      while (end + 1 < row.length && row[end + 1]) end++;
      path += `M${x} ${y}h${end - x + 1}v1h-${end - x + 1}z`;
      x = end;
    }
  });
  return { path, size };
}

/** The pairing's time left as a bar (no counting seconds), redrawn each second. */
function TimeLeft({ expiresAt }: { expiresAt: number }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  const left = Math.min(Math.max((expiresAt - now) / PAIRING_TTL_MS, 0), 1);
  return <div className="qr-time" aria-hidden="true"><span style={{ transform: `scaleX(${left})` }} /></div>;
}
