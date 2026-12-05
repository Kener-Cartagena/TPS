import { describe, expect, it } from 'vitest'
import { tokenFor, tokenResponse } from '@/test/fixtures'
import {
  clearSession,
  decodeClaims,
  loadSession,
  saveSession,
  SESSION_STORAGE_KEY,
  sessionFromToken,
} from './session'

describe('sessionFromToken', () => {
  it('opens a session with who signed in and until when', () => {
    const response = tokenResponse('AUDITOR')
    const session = sessionFromToken(response)

    expect(session).toMatchObject({
      username: 'auditor.demo',
      role: 'AUDITOR',
      token: response.accessToken,
      expiresAt: Date.parse(response.expiresAt),
    })
  })

  it('refuses tokens that are not shaped like the ones TPS issues', () => {
    expect(sessionFromToken({})).toBeNull()
    expect(sessionFromToken({ accessToken: 'not-a-jwt' })).toBeNull()
    expect(sessionFromToken({ accessToken: 'a.bm90IGpzb24.c' })).toBeNull()
    const unknownRole = tokenFor('OPERATOR').replace(
      tokenFor('OPERATOR').split('.')[1] ?? '',
      btoa(JSON.stringify({ sub: 'x', username: 'x', role: 'ROOT', exp: 1 })),
    )
    expect(sessionFromToken({ accessToken: unknownRole })).toBeNull()
  })

  it('reads the expiry from the token when the answer does not say it', () => {
    const token = tokenFor('OPERATOR', 60)
    const exp = decodeClaims(token)?.exp as number
    expect(sessionFromToken({ accessToken: token })?.expiresAt).toBe(exp * 1000)
  })
})

describe('the stored session', () => {
  it('survives a reload until it expires', () => {
    const session = sessionFromToken(tokenResponse('OPERATOR'))!
    saveSession(session)

    expect(loadSession()).toEqual(session)
    expect(loadSession(sessionStorage, session.expiresAt + 1)).toBeNull()
    expect(sessionStorage.getItem(SESSION_STORAGE_KEY)).toBeNull()
  })

  it('is dropped when damaged', () => {
    sessionStorage.setItem(SESSION_STORAGE_KEY, '{not json')
    expect(loadSession()).toBeNull()
    sessionStorage.setItem(SESSION_STORAGE_KEY, JSON.stringify({ token: 'x', role: 'ROOT' }))
    expect(loadSession()).toBeNull()
  })

  it('is gone after signing out', () => {
    saveSession(sessionFromToken(tokenResponse('OPERATOR'))!)
    clearSession()
    expect(loadSession()).toBeNull()
  })
})
