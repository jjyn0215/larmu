import { validName } from '../platform/names';

/**
 * The account display name offered on web sign-up (decision 2026-10-23): the Google account's name, made to fit the server rule
 * — control characters dropped, runs of white space made one space, trimmed, cut to 40 code points. Empty when nothing usable
 * is left; the person types one (it is the same in every group, D3).
 */
export function suggestedDisplayName(googleName: string | null | undefined): string {
  if (!googleName) return '';
  const cleaned = googleName.replace(/[\u0000-\u001f\u007f-\u009f]+/g, ' ').replace(/\s+/g, ' ').trim();
  return Array.from(cleaned).slice(0, 40).join('').trim();
}

export const validDisplayName = validName;
