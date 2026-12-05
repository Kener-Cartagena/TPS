import createClient, { type Middleware } from 'openapi-fetch'
import { loadSession } from '@/shared/auth/session'
import { API_BASE_URL } from './config'
import type { paths } from './generated/openapi'
import { ApiError } from './problem'

const unauthorizedListeners = new Set<() => void>()

/**
 * Called when the API refuses the session's token (401): it expired or is no longer valid.
 * Returns the function that stops listening.
 */
export function onUnauthorized(listener: () => void): () => void {
  unauthorizedListeners.add(listener)
  return () => unauthorizedListeners.delete(listener)
}

/**
 * Every request carries the token of the stored session, read when it is sent: so even the
 * very first requests of a reloaded page have it (they start before any effect has run).
 */
const bearerToken: Middleware = {
  onRequest({ request }) {
    const token = loadSession()?.token
    if (token) {
      request.headers.set('Authorization', `Bearer ${token}`)
    }
    return request
  },
  onResponse({ request, response }) {
    if (response.status === 401 && request.headers.has('Authorization')) {
      unauthorizedListeners.forEach((listener) => listener())
    }
    return response
  },
}

/**
 * The typed API client. Paths, parameters and bodies are checked by TypeScript against
 * src/shared/api/generated/openapi.ts, generated from the API contract (docs/api/openapi.json).
 */
export const api = createClient<paths>({
  baseUrl: API_BASE_URL,
  // Looked up on every call (not captured once), so test doubles of fetch apply.
  fetch: (request) => globalThis.fetch(request),
})
api.use(bearerToken)

interface ClientResult<T> {
  data?: T
  error?: unknown
  response: Response
}

/** The body of a successful answer; an {@link ApiError} for anything else. */
export async function unwrap<T>(call: Promise<ClientResult<T>>): Promise<T> {
  return (await unwrapResponse(call)).data
}

/** Like {@link unwrap}, with the response too (for its headers). */
export async function unwrapResponse<T>(
  call: Promise<ClientResult<T>>,
): Promise<{ data: T; response: Response }> {
  let result: ClientResult<T>
  try {
    result = await call
  } catch (cause) {
    throw ApiError.network(cause)
  }
  if (!result.response.ok) {
    throw ApiError.fromResponse(result.response, result.error)
  }
  return { data: result.data as T, response: result.response }
}

/** Whether the server answered a retried money operation with its first result. */
export function wasReplayed(response: Response): boolean {
  return response.headers.get('Idempotent-Replayed') === 'true'
}
