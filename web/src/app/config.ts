/**
 * API base for the client: `/api/v1` (same origin behind Caddy, which keeps the prefix). `VITE_API_BASE_URL` points a
 * development server elsewhere and is ignored in production builds, so a local `.env.local` can never ship.
 */
export const apiBaseUrl: string = (import.meta.env.DEV ? import.meta.env.VITE_API_BASE_URL : undefined) ?? '/api/v1';
