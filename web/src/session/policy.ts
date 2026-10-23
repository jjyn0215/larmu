/*
 * Policy versions recorded when an account is made on the web (`POST /account/enroll`, user decision 2026-10-23). The server
 * stores them as given (1–32 of [A-Za-z0-9._+-]). The age rule is the 16+ self-confirmation of PRD rev 4/6 (2026-10); the terms
 * and privacy documents are drafts until the user publishes them before launch (D7), hence `draft-`. The Android app must send
 * the same values (A6); a published document gets a new version, and asking again for consent is a later decision.
 */
export const AGE_POLICY_VERSION = '2026-10';
export const TERMS_VERSION = 'draft-2026-10';
export const PRIVACY_VERSION = 'draft-2026-10';
