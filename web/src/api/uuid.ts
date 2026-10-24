/**
 * A random UUID, version 4 (RFC 9562), from `crypto.getRandomValues` — which browsers offer on any origin, while
 * `crypto.randomUUID` exists only in a secure context (HTTPS, localhost). The deployment is plain HTTP inside Tailscale until
 * `https://larmu.app` (I4), so idempotency keys and action IDs come from here. [random] fills the 16 bytes (tests).
 */
export function randomUuid(random: (bytes: Uint8Array) => Uint8Array = (bytes) => crypto.getRandomValues(bytes)): string {
  const b = random(new Uint8Array(16));
  b[6] = (b[6] & 0x0f) | 0x40; // version 4
  b[8] = (b[8] & 0x3f) | 0x80; // variant 10
  const hex = Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
