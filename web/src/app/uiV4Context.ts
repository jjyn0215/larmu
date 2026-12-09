import { createContext, useContext } from 'react';

/** Whether this page shows web v4 (decided once per page: app/config.ts uiV4, or given by a test or the dev mock). */
export const UiV4Context = createContext(false);

/** Web v4 on for this page (the ringing runtime, outside the frame, picks its screens by it). */
export const useUiV4 = () => useContext(UiV4Context);
