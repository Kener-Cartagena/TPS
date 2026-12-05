/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** The API's origin, e.g. https://tps-demo.onrender.com. Unset: the page's own origin. */
  readonly VITE_API_BASE_URL?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}

/** The dashboard's version, from package.json (vite.config.ts). */
declare const __APP_VERSION__: string
