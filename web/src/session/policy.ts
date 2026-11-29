/*
 * Policy versions recorded when an account is made on the web (`POST /account/enroll`, user decision 2026-10-23). The server
 * stores them as given (1–32 of [A-Za-z0-9._+-]). The terms and privacy documents are drafts until the user publishes them before
 * launch (D7), hence `draft-`. The Android app must send the same values (A6); a published document gets a new version, and asking
 * again for consent is a later decision. No age check since PRD rev 9 (user decision 2026-11-29): who may use the service is in
 * the terms, so no age policy version is sent.
 */
export const TERMS_VERSION = 'draft-2026-10';
export const PRIVACY_VERSION = 'draft-2026-10';
