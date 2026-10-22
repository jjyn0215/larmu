import { useEffect, useState } from 'react';

/**
 * Keeps a closing layer mounted for its exit animation (dialog close 150ms, README 모션 스펙). Timer-based, so it does not
 * depend on animationend (which never fires under reduced motion with no animation, or in a DOM without layout).
 */
export function usePresence(open: boolean, exitMs: number): { mounted: boolean; closing: boolean } {
  const [mounted, setMounted] = useState(open);
  useEffect(() => {
    if (open) {
      setMounted(true);
      return;
    }
    const timer = setTimeout(() => setMounted(false), exitMs);
    return () => clearTimeout(timer);
  }, [open, exitMs]);
  return { mounted: open || mounted, closing: !open && mounted };
}
