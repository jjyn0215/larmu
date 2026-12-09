import { useEffect, useMemo, useState } from 'react';
import { encode } from 'uqr';
import { Button } from '../components/Button';
import { useT } from '../i18n/I18nProvider';
import { PAIRING_TTL_MS, type QrView } from './qrSignIn';
import { useQrSignIn, useQrSignInShown } from './useQrSignIn';

/**
 * The sign-in page's “휴대폰으로 로그인” (web-qr, user decision 2026-12-09), the PC's way: a QR and its two-digit code, a bar for
 * the time left and one status line; a signed-in phone scans it in Larmu (웹이나 PC에서 로그인), picks the code and approves, and
 * this browser is signed in. Not on a phone's own browser (it cannot scan its own screen) nor in an app's web view (signed out
 * only on the sign-in page). Google's button stays as it is; this comes after it.
 */
export function QrSignInArea() {
  const t = useT();
  if (!useQrSignInShown()) return null;
  return (
    <section className="login-qr" aria-labelledby="login-qr-title">
      <h2 id="login-qr-title">{t('web.qr.title')}</h2>
      <QrSignInPanel />
    </section>
  );
}

/** The QR flow of this page (useQrSignIn): started when shown, paused while the tab is hidden, cancelled when it goes. */
export function QrSignInPanel() {
  const t = useT();
  const { view, renew } = useQrSignIn();
  const status = qrStatus(view, t);
  return (
    <div className="qr-signin">
      <div className="qr-box" data-qr={view.kind === 'showing' ? true : undefined}>
        {view.kind === 'showing' ? <QrImage text={view.link} />
          : view.kind === 'paused' ? <Button onClick={renew}>{t('web.qr.again')}</Button> : null}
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

/** The one status line of the QR (what to do, what is happening). */
export function qrStatus(view: QrView, t: ReturnType<typeof useT>): string {
  return view.kind === 'showing' ? t(view.scanned ? 'web.qr.checking' : 'web.qr.scan')
    : view.kind === 'waiting' ? t('web.qr.waiting') : view.kind === 'signingIn' ? t('web.signingIn') : '';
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

/** The share of the pairing's two minutes left (0–1), looked at each second. */
export function useQrTimeLeft(expiresAt: number): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  return Math.min(Math.max((expiresAt - now) / PAIRING_TTL_MS, 0), 1);
}

/** The pairing's time left as a bar (no counting seconds), redrawn each second. */
function TimeLeft({ expiresAt }: { expiresAt: number }) {
  const left = useQrTimeLeft(expiresAt);
  return <div className="qr-time" aria-hidden="true"><span style={{ transform: `scaleX(${left})` }} /></div>;
}
