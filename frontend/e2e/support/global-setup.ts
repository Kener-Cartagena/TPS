import { request } from '@playwright/test'
import { ADMIN, API_URL, AUDITOR, type Credentials, OPERATOR } from './env.ts'

const READY_TIMEOUT_MS = 180_000

/**
 * Before any test: waits until the backend is ready, then has the administrator create
 * the demo operator and auditor (as scripts/demo.sh does; existing ones are kept).
 */
export default async function globalSetup() {
  const api = await request.newContext({ baseURL: API_URL })
  try {
    await waitUntilReady(api)

    const login = await api.post('/api/v1/auth/tokens', { data: ADMIN })
    if (!login.ok()) {
      throw new Error(`The administrator could not sign in: HTTP ${login.status()}`)
    }
    const { accessToken } = (await login.json()) as { accessToken: string }

    for (const [user, role] of [
      [OPERATOR, 'OPERATOR'],
      [AUDITOR, 'AUDITOR'],
    ] as [Credentials, string][]) {
      const created = await api.post('/api/v1/users', {
        headers: { Authorization: `Bearer ${accessToken}` },
        data: { ...user, fullName: `Demo ${role.toLowerCase()}`, role },
      })
      if (created.status() !== 201 && created.status() !== 409) {
        throw new Error(`User ${user.username} not created: HTTP ${created.status()}`)
      }
    }
  } finally {
    await api.dispose()
  }
}

async function waitUntilReady(api: Awaited<ReturnType<typeof request.newContext>>) {
  const deadline = Date.now() + READY_TIMEOUT_MS
  for (;;) {
    const ready = await api.get('/actuator/health/readiness').catch(() => undefined)
    if (ready?.ok()) {
      return
    }
    if (Date.now() > deadline) {
      throw new Error(`The backend at ${API_URL} was not ready in time`)
    }
    await new Promise((resolve) => setTimeout(resolve, 2000))
  }
}
