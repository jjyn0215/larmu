import { createContext, useCallback, useContext, useId, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Button } from '../components/Button';
import { useT } from '../i18n/I18nProvider';

/*
 * The bands above the page (web polish 2026-12-03: three cards could push the heading down). Each band stays where its owner
 * renders it (its state, its live region) and is drawn into its place in the stack through a portal. This browser's ringing
 * being on is not a band: its line stays above them (RingStatus).
 */

/**
 * Every band, in the order they stack, and which must be seen — the one table the stack reads ([stackBands]).
 *
 * `required` (필수 안내): the PRD asks for it to be seen when it is there; the PRD's words are the value. It is always open,
 * whatever else is there. The others (보조 안내) follow the user's “one band at a time” (web polish 2026-12-03), which is for
 * them only: the first of them shows and the rest fold behind “{n}개 더 보기”.
 *
 * Required first — what was missed, what keeps this browser from ringing, what this sign-in did — then the others: what blocks
 * use of the page, what this browser cannot do, what is waiting.
 */
export const BANDS = [
  { kind: 'missed', required: 'PRD 11 웹 보조 울림 과신: 놓친 알람 즉시 표시. FR-030 출시 게이트: 놓친 알람 표시' },
  { kind: 'ringDenied', required: 'PRD 4 Web: 상단 배너는 알림 차단이면 그에 맞는 문구. FR-030 출시 게이트: 권한 거부 처리' },
  { kind: 'replaced', required: 'FR-031: replaced[]가 있으면 띠로 보인다(이전 브라우저를 보지 않으면 모르므로). PRD 11 웹 세션 1개: 로그인하는 쪽 안내' },
  { kind: 'access' },
  { kind: 'offline' },
  { kind: 'unreachable' },
  { kind: 'soundLocked' },
  { kind: 'snoozed' },
] as const satisfies readonly { kind: string; required?: string }[];

export type BandKind = (typeof BANDS)[number]['kind'];

const rankOf = (kind: BandKind) => BANDS.findIndex((b) => b.kind === kind);

/** Whether the PRD asks for this band to be seen when it is there: never folded ([BANDS]). */
export function isRequired(kind: BandKind): boolean {
  return BANDS.some((b) => b.kind === kind && 'required' in b);
}

/**
 * The stack as it shows — the rule, in one place: the bands in [BANDS] order (then by arrival); every required one open; of
 * the others the first open and the rest folded unless [open]. [folded]: how many “{n}개 더 보기” would open.
 */
export function stackBands<E extends { kind: BandKind; at: number }>(entries: readonly E[], open: boolean): { bands: { entry: E; shown: boolean }[]; folded: number } {
  let others = 0;
  const bands = [...entries].sort((a, b) => rankOf(a.kind) - rankOf(b.kind) || a.at - b.at).map((entry) => {
    if (isRequired(entry.kind)) return { entry, shown: true };
    others++;
    return { entry, shown: others === 1 || open };
  });
  return { bands, folded: Math.max(0, others - 1) };
}

interface Entry { id: string; kind: BandKind; at: number }

interface BandsApi {
  add(id: string, kind: BandKind): void;
  remove(id: string): void;
  slots: ReadonlyMap<string, HTMLElement>;
  setSlot(id: string, el: HTMLElement | null): void;
  entries: readonly Entry[];
}

const BandsContext = createContext<BandsApi | null>(null);
let order = 0;

/**
 * The bands of a frame. Inside another provider it is that one: the app keeps one above its frames (App.tsx), so a band owner
 * that outlives a page change (this browser's ringing) and the frame's stack share it.
 */
export function BandsProvider({ children }: { children: ReactNode }) {
  const outer = useContext(BandsContext);
  const [entries, setEntries] = useState<Entry[]>([]);
  const [slots, setSlots] = useState<ReadonlyMap<string, HTMLElement>>(new Map());
  const add = useCallback((id: string, kind: BandKind) => setEntries((list) => {
    const at = list.find((e) => e.id === id);
    if (at?.kind === kind) return list;
    return [...list.filter((e) => e.id !== id), { id, kind, at: at?.at ?? order++ }];
  }), []);
  const remove = useCallback((id: string) => setEntries((list) => list.filter((e) => e.id !== id)), []);
  const setSlot = useCallback((id: string, el: HTMLElement | null) => setSlots((map) => {
    if ((map.get(id) ?? null) === el) return map;
    const next = new Map(map);
    if (el) next.set(id, el); else next.delete(id);
    return next;
  }), []);
  const value = useMemo(() => ({ add, remove, slots, setSlot, entries }), [add, remove, slots, setSlot, entries]);
  if (outer) return <>{children}</>;
  return <BandsContext.Provider value={value}>{children}</BandsContext.Provider>;
}

/** Where the bands show, as [stackBands] lays them out: the required ones and the first other open, the rest behind “{n}개 더”. */
export function BandStack() {
  const t = useT();
  const api = useContext(BandsContext);
  const [open, setOpen] = useState(false);
  const listId = useId();
  /**
   * One ref callback per band for as long as it is there, so a render does not detach and attach every slot (which would
   * render again — for ever under React's development double call of refs).
   */
  const refs = useRef(new Map<string, (el: HTMLElement | null) => void>());
  const setSlot = api?.setSlot;
  const refFor = (id: string) => {
    let ref = refs.current.get(id);
    if (!ref && setSlot) {
      ref = (el) => setSlot(id, el);
      refs.current.set(id, ref);
    }
    return ref;
  };
  if (!api) return null;
  for (const id of refs.current.keys()) if (!api.entries.some((e) => e.id === id)) refs.current.delete(id);
  const { bands, folded } = stackBands(api.entries, open);
  if (open && folded <= 0) setOpen(false); // folded again for the next time there are several
  if (!bands.length) return null;
  return (
    <div className="bands">
      <div id={listId} className="bands-list">
        {bands.map(({ entry, shown }) => (
          <div key={entry.id} ref={refFor(entry.id)} className="band-slot" data-band={entry.kind} hidden={!shown} />
        ))}
      </div>
      {folded > 0 ? (
        <Button size="sm" variant="text" className="bands-more" aria-expanded={open} aria-controls={listId} onClick={() => setOpen((v) => !v)}>
          {open ? t('web.bands.less') : t('web.bands.more', { n: folded })}
        </Button>
      ) : null}
    </div>
  );
}

/**
 * One band in the stack, of a [kind] in [BANDS] (which says whether it may fold). Outside a stack (a component shown on its
 * own, tests of a single band) it renders in place.
 */
export function Band({ kind, children }: { kind: BandKind; children: ReactNode }) {
  const api = useContext(BandsContext);
  const id = useId();
  const add = api?.add;
  const remove = api?.remove;
  useLayoutEffect(() => {
    if (!add || !remove) return;
    add(id, kind);
    return () => remove(id);
  }, [add, remove, id, kind]);
  if (!api) return <>{children}</>;
  const slot = api.slots.get(id);
  return slot ? createPortal(children, slot) : null;
}
