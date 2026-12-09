import { createContext, useContext, useEffect } from 'react';

/**
 * What the v4 frame (v4/Shell.tsx) offers the screen inside it: the inspector's place — the third column from 1024 px, where a
 * screen puts its inspector or editor (a portal) — and “새 일정”, which a screen that can open a new alarm itself (the schedules
 * screen: its editor, its history entry) takes over; elsewhere it goes to the schedules with a new one open.
 */
export interface V4Frame {
  inspector: HTMLElement | null;
  setNewAlarm(run: (() => void) | null): void;
}

export const V4FrameContext = createContext<V4Frame>({ inspector: null, setNewAlarm: () => {} });

export const useV4Frame = () => useContext(V4FrameContext);

/** While mounted, “새 일정” (the sidebar's button, N and Alt+N) runs [run]. */
export function useNewAlarm(run: () => void) {
  const { setNewAlarm } = useV4Frame();
  useEffect(() => {
    setNewAlarm(run);
    return () => setNewAlarm(null);
  }, [run, setNewAlarm]);
}
