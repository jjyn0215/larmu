/** Keyboard focus helpers shared by the dialog, the narrow-screen peek sheet and menus (README 접근성: 포커스). */
import type { KeyboardEvent as ReactKeyboardEvent } from 'react';

const FOCUSABLE = [
  'a[href]', 'area[href]', 'button:not([disabled])', 'input:not([disabled]):not([type="hidden"])', 'select:not([disabled])',
  'textarea:not([disabled])', 'iframe', 'audio[controls]', 'video[controls]', '[contenteditable]:not([contenteditable="false"])', '[tabindex]',
].join(',');

/** Elements reachable with Tab inside `root`, in DOM order (tabindex="-1", hidden and inert subtrees excluded). */
export function tabbables(root: HTMLElement): HTMLElement[] {
  return Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE)).filter((el) => {
    if (el.tabIndex < 0 || el.closest('[inert]') || el.closest('[hidden]')) return false;
    // Drops display:none / visibility:hidden; DOMs without layout (tests) have no checkVisibility and keep everything.
    return typeof el.checkVisibility === 'function' ? el.checkVisibility({ visibilityProperty: true }) : true;
  });
}

export function focusElement(el: HTMLElement | null | undefined): boolean {
  if (!el || !el.isConnected) return false;
  el.focus({ preventScroll: false });
  return el.ownerDocument.activeElement === el;
}

/**
 * Tab / Shift+Tab wrap inside `root` (dialog focus containment). Returns true when it moved focus itself. Everything
 * outside is also made inert while a modal is open, so this mainly covers the edge where Tab would leave the page.
 */
export function trapTab(e: KeyboardEvent | ReactKeyboardEvent, root: HTMLElement): boolean {
  if (e.key !== 'Tab') return false;
  const items = tabbables(root);
  const active = root.ownerDocument.activeElement as HTMLElement | null;
  if (items.length === 0) {
    e.preventDefault();
    root.focus();
    return true;
  }
  const first = items[0];
  const last = items[items.length - 1];
  const inside = active !== null && root.contains(active);
  if (e.shiftKey && (!inside || active === first || active === root)) {
    e.preventDefault();
    last.focus();
    return true;
  }
  if (!e.shiftKey && (!inside || active === last)) {
    e.preventDefault();
    first.focus();
    return true;
  }
  return false;
}

/**
 * Makes every sibling of `keep` and of each of its ancestors (up to <body>) inert, so only `keep` can take focus or be
 * read. Returns a function that restores what it changed (elements that were inert already stay inert).
 */
export function inertOthers(keep: HTMLElement): () => void {
  const changed: HTMLElement[] = [];
  let node: HTMLElement | null = keep;
  while (node && node.parentElement && node !== node.ownerDocument.body) {
    for (const sibling of Array.from(node.parentElement.children)) {
      if (sibling === node || !(sibling instanceof HTMLElement) || sibling.hasAttribute('inert')) continue;
      if (sibling.tagName === 'SCRIPT' || sibling.tagName === 'STYLE') continue;
      sibling.setAttribute('inert', '');
      changed.push(sibling);
    }
    node = node.parentElement;
  }
  return () => changed.forEach((el) => el.removeAttribute('inert'));
}
