/*
 * The decisions of a light/dark switch for the landing's 3D stage (stage.ts), apart from three.js so they can be tested. Each
 * request gets a generation number and only the last one decides what the phones show (review 2026-12-09: two requests for the
 * same scheme while it loaded both applied its set, and the second freed the set the first had just put on the screens).
 *
 * - The scheme shown already: its screens on again at once (they were off for a switch that is no longer wanted).
 * - Another scheme: the screens off at once, its set fetched; when it arrives and the request is still the last one, shown.
 * - A set that arrives for a request that is not the last: left to the last one if that one wants the same scheme, else
 *   dropped (freed). A failure of the last request ends the stage (`fail`); a failure of an earlier one is nobody's concern.
 */
export type SchemeSwitchDeps<S, T> = {
  /** The scheme's set (the same promise for requests made while it loads). */
  fetch: (scheme: S) => Promise<T>;
  /** Puts [set] on the screens for [scheme] (and frees the set it replaces). */
  show: (scheme: S, set: T) => void;
  /** Screens off (between two schemes) or on again with what they had. */
  blank: (off: boolean) => void;
  /** A set nobody wants any more. */
  drop: (scheme: S, set: T) => void;
  /** The last request's set could not load. */
  fail: () => void;
  stopped: () => boolean;
};

export function schemeSwitch<S, T>(start: S, deps: SchemeSwitchDeps<S, T>): (next: S) => void {
  let scheme = start;
  let off = false;
  let wanted = start;
  let last = 0;
  return (next: S) => {
    if (deps.stopped()) return;
    const request = ++last;
    wanted = next;
    if (next === scheme) {
      if (off) { off = false; deps.blank(false); }
      return;
    }
    if (!off) { off = true; deps.blank(true); }
    deps.fetch(next).then((set) => {
      if (deps.stopped()) return;
      if (request !== last) {
        if (wanted !== next) deps.drop(next, set);
        return;
      }
      if (scheme === next) return;
      scheme = next;
      off = false;
      deps.show(next, set);
    }, () => {
      if (deps.stopped() || request !== last) return;
      deps.fail();
    });
  };
}
