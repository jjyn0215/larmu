/**
 * The closing half of a layer's motion (web polish 2026-12-03: dialogs, the peek, the drawer and menus opened with 180ms and
 * vanished in one frame). React removes a closed layer at once — whether its parent unmounts it or it closes itself — so
 * focus, inertness and the page are back immediately; a static, inert copy of its last frame stays in its place with
 * `data-state="closing"` until the exit animations the CSS gives that state end, then goes. Nothing to play (a DOM without
 * animations: tests) and the copy is never added.
 *
 * Call it with the layer's element while it is still in the document (a layout effect's clean-up or a ref's detach) and,
 * when its own parent goes away with it (a portal host), where the copy may live instead. The copy is taken at once (typed
 * values, scroll positions) and placed after the commit, only if the layer really left the document: React's development
 * double run of effects and refs (StrictMode) detaches and attaches again without removing anything.
 */
export function leaveGhost(el: Element | null, into?: Node | null): void {
  if (!(el instanceof HTMLElement) || !el.isConnected || typeof el.getAnimations !== 'function') return;
  const parent = into ?? el.parentNode;
  if (!parent) return;
  const before = parent === el.parentNode ? el.nextSibling : null;
  const ghost = el.cloneNode(true) as HTMLElement;
  // What the clone does not carry: typed values, chosen options and switches, scroll positions.
  const fields = 'input, select, textarea';
  const from = el.querySelectorAll<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>(fields);
  const to = ghost.querySelectorAll<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>(fields);
  from.forEach((f, i) => {
    const g = to[i];
    if (!g) return;
    g.value = f.value;
    if (f instanceof HTMLInputElement && g instanceof HTMLInputElement) g.checked = f.checked;
  });
  const copies = [ghost, ...ghost.querySelectorAll<HTMLElement>('*')];
  const scrolled = [el, ...el.querySelectorAll<HTMLElement>('*')]
    .map((s, i) => [i, s.scrollTop, s.scrollLeft] as const).filter(([, top, left]) => top || left);
  for (const node of [ghost, ...ghost.querySelectorAll<HTMLElement>('[id]')]) node.removeAttribute('id');
  ghost.setAttribute('aria-hidden', 'true');
  ghost.inert = true;
  ghost.dataset.state = 'closing';
  ghost.classList.add('exit-ghost');

  queueMicrotask(() => {
    if (el.isConnected || !parent.isConnected) return;
    parent.insertBefore(ghost, before?.parentNode === parent ? before : null);
    for (const [i, top, left] of scrolled) { copies[i].scrollTop = top; copies[i].scrollLeft = left; }
    // Only animations that end (a spinner inside would keep it forever).
    const ends = ghost.getAnimations({ subtree: true })
      .map((a) => Number(a.effect?.getComputedTiming().endTime ?? 0))
      .filter((t) => Number.isFinite(t) && t > 0);
    if (!ends.length) { ghost.remove(); return; }
    setTimeout(() => ghost.remove(), Math.max(...ends) + 32);
  });
}
