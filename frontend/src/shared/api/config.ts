/**
 * Where the API lives. In production the dashboard and the API are on different origins
 * (Vercel and Render), so the build sets VITE_API_BASE_URL. Unset, the page's own origin
 * is used: the dev server forwards /api to the backend (vite.config.ts).
 */
export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || window.location.origin).replace(
  /\/+$/,
  '',
)

/** The interactive API documentation of the backend. */
export const SWAGGER_UI_URL = `${API_BASE_URL}/swagger-ui.html`

export const APP_VERSION = __APP_VERSION__
