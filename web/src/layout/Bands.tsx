import { createContext, useCallback, useContext, useId, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Button } from '../components/Button';
import { useT } from '../i18n/I18nProvider';

/*
 * The bands above the page (web polish 2026-12-03: three cards could push the heading down): at most one shows, the most
 * important; the others fold behind “{n}개 더” under it. Each band stays where its owner renders it (its state, its live
 * region) and is drawn into its place in the stack through a portal. A quiet line (this browser rings while the tab is open)
 * shows only when there is no band.
 */

/** Lower first: what blocks use of the page, then what this browser cannot do, then what happened, then what was done. */
export const BAND_RANK = {
  access: 0,
  offline: 1,
  ringDenied: 2,
  missed: 3,
  soundLocked: 4,
  snoozed: 5,
  replaced: 6,
  /** Not a band: the quiet status line, shown when nothing else is. */
  quiet: 100,
} as const;

interface Entry { id: string; rank: number; at: number }

interface BandsApi {
  add(id: string, rank: number): void;
  remove(id: string): void;
  slots: ReadonlyMap<string, HTMLElement>;
  setSlot(id: string, el: HTMLElement | null): void;
  entries: readonly Entry[];
}

const BandsContext = createContext<BandsApi | null>(null);
let order = 0;

export function BandsProvider({ children }: { children: ReactNode }) {
  const [entries, setEntries] = useState<Entry[]>([]);
  const [slots, setSlots] = useState<ReadonlyMap<string, HTMLElement>>(new Map());
  const add = useCallback((id: string, rank: number) => setEntries((list) => {
    const at = list.find((e) => e.id === id);
    if (at?.rank === rank) return list;
    return [...list.filter((e) => e.id !== id), { id, rank, at: at?.at ?? order++ }];
  }), []);
  const remove = useCallback((id: string) => setEntries((list) => list.filter((e) => e.id !== id)), []);
  const setSlot = useCallback((id: string, el: HTMLElement | null) => setSlots((map) => {
    if ((map.get(id) ?? null) === el) return map;
    const next = new Map(map);
    if (el) next.set(id, el); else next.delete(id);
    return next;
  }), []);
  const value = useMemo(() => ({ add, remove, slots, setSlot, entries }), [add, remove, slots, setSlot, entries]);
  return <BandsContext.Provider value={value}>{children}</BandsContext.Provider>;
}

/** Where the bands show: the first by rank (then by arrival), the rest behind “{n}개 더”. */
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
  const sorted = [...api.entries].sort((a, b) => a.rank - b.rank || a.at - b.at);
  const bands = sorted.filter((e) => e.rank < BAND_RANK.quiet);
  const quiet = sorted.filter((e) => e.rank >= BAND_RANK.quiet);
  const more = bands.length - 1;
  if (open && more <= 0) setOpen(false); // folded again for the next time there are several
  const shown = (e: Entry, i: number) => (e.rank >= BAND_RANK.quiet ? bands.length === 0 && i === bands.length : i === 0 || (open && more > 0));
  if (!sorted.length) return null;
  return (
    <div className="bands">
      <div id={listId} className="bands-list">
        {[...bands, ...quiet].map((e, i) => (
          <div key={e.id} ref={refFor(e.id)} className="band-slot" hidden={!shown(e, i)} />
        ))}
      </div>
      {more > 0 ? (
        <Button size="sm" variant="text" className="bands-more" aria-expanded={open} aria-controls={listId} onClick={() => setOpen((v) => !v)}>
          {open ? t('web.bands.less') : t('web.bands.more', { n: more })}
        </Button>
      ) : null}
    </div>
  );
}

/**
 * One band in the stack ([rank]: BAND_RANK). Outside a stack (a component shown on its own, tests of a single band) it
 * renders in place.
 */
export function Band({ rank, children }: { rank: number; children: ReactNode }) {
  const api = useContext(BandsContext);
  const id = useId();
  const add = api?.add;
  const remove = api?.remove;
  useLayoutEffect(() => {
    if (!add || !remove) return;
    add(id, rank);
    return () => remove(id);
  }, [add, remove, id, rank]);
  if (!api) return <>{children}</>;
  const slot = api.slots.get(id);
  return slot ? createPortal(children, slot) : null;
}
