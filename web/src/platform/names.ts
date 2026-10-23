/** Server rule for names (device `displayName` G3, account display name): trimmed, 1–40 code points, no control characters. */
export function validName(name: string): string | null {
  const trimmed = name.trim();
  const length = Array.from(trimmed).length;
  return length >= 1 && length <= 40 && !/[\u0000-\u001f\u007f-\u009f]/.test(trimmed) ? trimmed : null;
}
