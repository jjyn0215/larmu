/** DOM matchers for the ds tests (the repo has no jest-dom): attribute, text, class, still in the document. */
import { expect } from 'vitest';

interface DomMatchers<R = unknown> {
  toHaveAttribute(name: string, value?: string): R;
  toHaveTextContent(text: string | RegExp): R;
  toHaveClass(name: string): R;
  toBeInTheDocument(): R;
}
declare module 'vitest' {
  // eslint-disable-next-line @typescript-eslint/no-explicit-any, @typescript-eslint/no-empty-object-type
  interface Assertion<T = any> extends DomMatchers<T> {}
}

const el = (x: unknown) => (x instanceof Element ? x : null);
expect.extend({
  toHaveAttribute(x: unknown, name: string, value?: string) {
    const got = el(x)?.getAttribute(name) ?? null;
    const pass = value === undefined ? got !== null : got === value;
    return { pass, message: () => `expected [${name}${value === undefined ? '' : `="${value}"`}], got ${got === null ? 'none' : `"${got}"`}` };
  },
  toHaveTextContent(x: unknown, text: string | RegExp) {
    const got = el(x)?.textContent ?? '';
    const pass = typeof text === 'string' ? got.includes(text) : text.test(got);
    return { pass, message: () => `expected text ${String(text)}, got "${got}"` };
  },
  toHaveClass(x: unknown, name: string) {
    const pass = !!el(x)?.classList.contains(name);
    return { pass, message: () => `expected class ${name} on ${el(x)?.className ?? 'nothing'}` };
  },
  toBeInTheDocument(x: unknown) {
    const pass = !!el(x)?.isConnected;
    return { pass, message: () => 'expected an element in the document' };
  },
});
