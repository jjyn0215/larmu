import effective from '../../../docs/legal/effective.json';

/*
 * Policy versions recorded when an account is made on the web (`POST /account/enroll`, user decision 2026-10-23). The server
 * stores them as given (1–32 of [A-Za-z0-9._+-]). Each is the effective date of the published document, read from
 * docs/legal/effective.json (`terms`, `privacy`): the day before a release writes a new version's date there, and these follow
 * (user decision 2026-12-09: one place). Accounts made before keep the version they agreed to (`draft-2026-10`, `2026-12-04`…)
 * and are not asked again (user decisions 2026-12-03, 2026-12-09). The Android and PC apps send the same values
 * (shared `PolicyVersions`, `PolicyVersionsTest` checks them against this file). No age check since PRD rev 9 (user decision
 * 2026-11-29): who may use the service is in the terms, so no age policy version is sent.
 */
export const TERMS_VERSION: string = effective.terms;
export const PRIVACY_VERSION: string = effective.privacy;
