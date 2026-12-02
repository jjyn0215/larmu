// Types for languages.mjs as the web imports it (web/src/i18n/languages.ts).
export interface LanguageEntry {
  id: string;
  native: string;
  status: 'draft' | 'shipped';
  plural: string[];
  android: string;
  compose: string[];
  site: string;
  og: string;
  font: 'pretendard' | 'system';
  month: 'long' | 'short';
  allowStale?: true;
}
export const LANGUAGES: string;
export const HANT_REGIONS: readonly string[];
export const HANS_REGIONS: readonly string[];
export function serializeLanguages(list: LanguageEntry[]): string;
export function validateLanguages(list: unknown): string[];
export function splitTag(tag: string | null | undefined): { language: string; script: string; region: string };
export function resolveLanguage(tag: string | null | undefined, available: readonly string[]): string | null;
export function pickLanguage(preferred: readonly string[] | undefined, available: readonly string[]): string;
export function platformTag(id: string, systemRegion: string | null | undefined): string;
export function resourceQualifiers(tag: string | null | undefined, available: readonly string[]): { language: string; region: string };
export function followSystem(systemTag: string | null | undefined, available: readonly string[]): string | null;
