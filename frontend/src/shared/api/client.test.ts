import { http, HttpResponse } from 'msw'
import { describe, expect, it, vi } from 'vitest'
import { saveSession } from '@/shared/auth/session'
import { sessionFor } from '@/test/fixtures'
import { server, url } from '@/test/server'
import { api, onUnauthorized, unwrap, unwrapResponse, wasReplayed } from './client'
import { ApiError } from './problem'

describe('the API client', () => {
  it('sends the session token with every request', async () => {
    let authorization: string | null = null
    server.use(
      http.get(url('/api/v1/users/me'), ({ request }) => {
        authorization = request.headers.get('Authorization')
        return HttpResponse.json({ username: 'operator.demo' })
      }),
    )
    const session = sessionFor('OPERATOR')
    saveSession(session)

    await expect(unwrap(api.GET('/api/v1/users/me'))).resolves.toEqual({
      username: 'operator.demo',
    })
    expect(authorization).toBe(`Bearer ${session.token}`)
  })

  it('ends the session when the API refuses its token', async () => {
    server.use(
      http.get(url('/api/v1/users/me'), () =>
        HttpResponse.json({ code: 'AUTHENTICATION_REQUIRED' }, { status: 401 }),
      ),
    )
    const listener = vi.fn<() => void>()
    const stop = onUnauthorized(listener)
    saveSession(sessionFor('OPERATOR'))

    await expect(unwrap(api.GET('/api/v1/users/me'))).rejects.toMatchObject({
      status: 401,
      code: 'AUTHENTICATION_REQUIRED',
    })
    expect(listener).toHaveBeenCalledOnce()
    stop()
  })

  it('does not end a session for a failed login, which carries no token', async () => {
    server.use(
      http.post(url('/api/v1/auth/tokens'), () =>
        HttpResponse.json({ code: 'INVALID_CREDENTIALS' }, { status: 401 }),
      ),
    )
    const listener = vi.fn<() => void>()
    const stop = onUnauthorized(listener)

    await expect(
      unwrap(api.POST('/api/v1/auth/tokens', { body: { username: 'a', password: 'b' } })),
    ).rejects.toBeInstanceOf(ApiError)
    expect(listener).not.toHaveBeenCalled()
    stop()
  })

  it('turns a request that got no answer into a network error', async () => {
    server.use(http.get(url('/api/v1/users/me'), () => HttpResponse.error()))

    await expect(unwrap(api.GET('/api/v1/users/me'))).rejects.toMatchObject({
      status: 0,
      code: 'NETWORK_ERROR',
    })
  })

  it('tells a replayed answer apart', async () => {
    server.use(
      http.get(url('/api/v1/users/me'), () =>
        HttpResponse.json({}, { headers: { 'Idempotent-Replayed': 'true' } }),
      ),
    )
    const { response } = await unwrapResponse(api.GET('/api/v1/users/me'))
    expect(wasReplayed(response)).toBe(true)
  })
})
