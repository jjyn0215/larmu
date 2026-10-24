/**
 * The invite token of `/invite#<token>`, in this page's memory only (review H1 of W7·W8): the first render of the invite page
 * takes it out of the address bar. Kept here — not in the lazily loaded page — so that ending the session (W13: sign-out,
 * account switch) can forget it without loading that page.
 */
let heldToken: string | null = null;

export function holdInviteToken(token: string | null): void { heldToken = token; }
export function heldInviteToken(): string | null { return heldToken; }
export function forgetInviteToken(): void { heldToken = null; }
