import { useT } from '../i18n/I18nProvider';
import type { ApplyKind } from './data';

/** How far along the orbit each state is (design ui.js ST_P): saved → delivered → applied. */
const PROGRESS: Record<ApplyKind, number> = { saved: 0.25, delivered: 0.5, applied: 1, failed: 0, off: 0, unknown: 0 };

/**
 * Apply status icon (design: orbit ring with the sun moving to a check, Linear-style) — decorative; the text next to it says
 * the state, so colour and shape are never the only signal (README 접근성: 적용 상태 아이콘 + 문구).
 */
export function StatusIcon({ kind, size = 18 }: { kind: ApplyKind; size?: number }) {
  const p = PROGRESS[kind];
  const angle = p * Math.PI * 2 - Math.PI / 2;
  return (
    <svg className={`st st-${kind}`} viewBox="0 0 20 20" width={size} height={size} aria-hidden="true" focusable="false">
      <circle className="st-track" cx="10" cy="10" r="7.5" />
      {kind === 'failed' ? (
        <>
          <path className="st-mark" d="M10 6.2v4.6" />
          <circle className="st-dot" cx="10" cy="13.6" r="1.1" />
        </>
      ) : kind === 'unknown' ? (
        <circle className="st-dot-q" cx="10" cy="10" r="1.6" />
      ) : p > 0 ? (
        <>
          <circle className="st-arc" cx="10" cy="10" r="7.5" pathLength={1} strokeDasharray={`${p} 1`} transform="rotate(-90 10 10)" />
          {p < 1
            ? <circle className="st-sun" cx={(10 + 7.5 * Math.cos(angle)).toFixed(2)} cy={(10 + 7.5 * Math.sin(angle)).toFixed(2)} r="2" />
            : <path className="st-check" d="M6.4 10.3l2.4 2.4 4.8-5" />}
        </>
      ) : null}
    </svg>
  );
}

/** Icon + one plain text: the state (`적용됨`), or what is more exact about it (`실패 2개`) — never both joined. */
export function StatusLine({ kind, label }: { kind: ApplyKind; label?: string }) {
  const t = useT();
  return (
    <span className={`st-line st-l-${kind}`}>
      <StatusIcon kind={kind} />
      <span>{label ?? t(`st.${kind}`)}</span>
    </span>
  );
}
