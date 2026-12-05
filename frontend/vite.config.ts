/// <reference types="vitest/config" />
import { readFileSync } from 'node:fs'
import { fileURLToPath, URL } from 'node:url'
import react from '@vitejs/plugin-react'
import { defineConfig, type Plugin } from 'vite'

const { version } = JSON.parse(
  readFileSync(new URL('./package.json', import.meta.url), 'utf8'),
) as {
  version: string
}

// The API the dev server forwards /api and /actuator to, so the browser sees one origin
// and no CORS is involved while developing (npm run dev).
const backend = process.env.TPS_BACKEND_URL ?? 'http://localhost:8080'

/**
 * The built page's Content Security Policy, as a meta tag: it allows the API's origin,
 * known only when the dashboard is built (VITE_API_BASE_URL), and so works on any host
 * (Vercel, vite preview). Not in development, where Vite injects its own scripts.
 */
function contentSecurityPolicy(): Plugin {
  let apiOrigin = ''
  return {
    name: 'tps-content-security-policy',
    apply: 'build',
    configResolved(config) {
      const base = config.env.VITE_API_BASE_URL as string | undefined
      apiOrigin = base ? new URL(base).origin : ''
    },
    transformIndexHtml() {
      const policy = [
        "default-src 'self'",
        "script-src 'self'",
        // Mantine sets styles at run time.
        "style-src 'self' 'unsafe-inline'",
        "img-src 'self' data:",
        `connect-src 'self'${apiOrigin ? ` ${apiOrigin}` : ''}`,
        "object-src 'none'",
        "base-uri 'self'",
        "form-action 'self'",
      ].join('; ')
      return [
        {
          tag: 'meta',
          attrs: { 'http-equiv': 'Content-Security-Policy', content: policy },
          injectTo: 'head-prepend',
        },
      ]
    },
  }
}

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), contentSecurityPolicy()],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  define: {
    __APP_VERSION__: JSON.stringify(version),
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy: { '/api': backend, '/actuator': backend },
  },
  preview: {
    port: 4173,
    strictPort: true,
  },
  build: {
    // The repository is public: source maps make errors in the browser readable.
    sourcemap: true,
    rolldownOptions: {
      output: {
        // Libraries change less often than the dashboard: in files of their own, browsers
        // keep them cached across releases.
        codeSplitting: {
          groups: [
            { name: 'mantine', test: /node_modules[\\/]@mantine[\\/]/, priority: 2 },
            { name: 'vendor', test: /node_modules[\\/]/, priority: 1 },
          ],
        },
      },
    },
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
    restoreMocks: true,
    // A test walks through whole pages, as a person would.
    testTimeout: 15_000,
    coverage: {
      provider: 'v8',
      include: ['src/**/*.{ts,tsx}'],
      exclude: [
        'src/shared/api/generated/**',
        'src/test/**',
        'src/main.tsx',
        'src/**/*.test.{ts,tsx}',
      ],
      reporter: ['text-summary', 'html', 'json-summary'],
      thresholds: { lines: 80 },
    },
  },
})
