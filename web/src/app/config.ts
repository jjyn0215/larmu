/** API base for the client (`/api/v1` behind Caddy; VITE_API_BASE_URL for a dev server elsewhere). */
export const apiBaseUrl: string = import.meta.env.VITE_API_BASE_URL ?? '/api/v1';
