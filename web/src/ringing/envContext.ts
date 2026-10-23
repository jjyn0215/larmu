import { createContext } from 'react';
import type { RingingEnv } from './env';

/** Where a test or the development mock passes its own ringing platform (kept apart so the app shell does not load env.ts). */
export const RingingEnvContext = createContext<RingingEnv | null>(null);
