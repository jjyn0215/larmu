/** Server rule for names (device `displayName` G3, account display name): trimmed, 1–40 code points, no control characters. */
export function validName(name: string): string | null {
  const trimmed = name.trim();
  const length = Array.from(trimmed).length;
  return length >= 1 && length <= 40 && !/[\u0000-\u001f\u007f-\u009f]/.test(trimmed) ? trimmed : null;
}

/**
 * Server rule for device names (G3, stricter since S1-d3): the same, and also no format characters (Cf: bidi controls such as
 * U+202E, zero-width U+200B/U+200D), line or paragraph separators (Zl/Zp) or unpaired surrogates — nothing that could reorder,
 * hide or break the name where others read it. `PATCH /devices` answers 400 otherwise; the web sign-in's name is dropped.
 */
export function validDeviceNameText(name: string): string | null {
  const ok = validName(name);
  return ok !== null && !/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}]/u.test(ok) ? ok : null;
}
