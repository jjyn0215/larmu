/*
 * Policy versions recorded when an account is made on the web (`POST /account/enroll`, user decision 2026-10-23). The server
 * stores them as given (1–32 of [A-Za-z0-9._+-]). The value is the effective date of the published terms and privacy policy
 * (docs/legal/effective.json, user decision 2026-12-03: the 0.2.3 release day); accounts made before keep the version they agreed
 * to (`draft-2026-10`) and are not asked again (same decision). The Android app must send the same values (A6). No age check
 * since PRD rev 9 (user decision 2026-11-29): who may use the service is in the terms, so no age policy version is sent.
 */
export const TERMS_VERSION = '2026-12-04';
export const PRIVACY_VERSION = '2026-12-04';
