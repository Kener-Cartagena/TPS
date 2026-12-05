import type { Role, TokenResponse } from '@/shared/api/types'

/**
 * The signed-in user, from the access token (ADR 0014).
 *
 * The token is kept in sessionStorage: it survives a reload of the page and is gone when
 * the tab closes. It is never verified here (the API does that on every request); its
 * claims only say who is signed in and what the dashboard should show.
 */
export interface Session {
  token: string
  userId: string
  username: string
  role: Role
  /** When the token stops working, in epoch milliseconds. */
  expiresAt: number
}

export const SESSION_STORAGE_KEY = 'tps.session'

const ROLES: readonly Role[] = ['SYSTEM_ADMIN', 'OPERATOR', 'AUDITOR']

/** The session a login answer opens; null if the token is not one TPS issues. */
export function sessionFromToken(response: TokenResponse): Session | null {
  const claims = response.accessToken ? decodeClaims(response.accessToken) : null
  if (!response.accessToken || !claims) {
    return null
  }
  const { sub, username, role, exp } = claims
  if (
    typeof sub !== 'string' ||
    typeof username !== 'string' ||
    typeof exp !== 'number' ||
    !ROLES.includes(role as Role)
  ) {
    return null
  }
  const expiresAt = response.expiresAt ? Date.parse(response.expiresAt) : exp * 1000
  return { token: response.accessToken, userId: sub, username, role: role as Role, expiresAt }
}

/** The claims of a JWT, unverified. */
export function decodeClaims(token: string): Record<string, unknown> | null {
  const payload = token.split('.')[1]
  if (!payload) {
    return null
  }
  try {
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/')
    const json = new TextDecoder().decode(
      Uint8Array.from(atob(base64), (character) => character.charCodeAt(0)),
    )
    const claims: unknown = JSON.parse(json)
    return typeof claims === 'object' && claims !== null
      ? (claims as Record<string, unknown>)
      : null
  } catch {
    return null
  }
}

export function saveSession(session: Session, storage: Storage = sessionStorage): void {
  storage.setItem(SESSION_STORAGE_KEY, JSON.stringify(session))
}

export function clearSession(storage: Storage = sessionStorage): void {
  storage.removeItem(SESSION_STORAGE_KEY)
}

/** The stored session, unless it is missing, damaged or expired. */
export function loadSession(storage: Storage = sessionStorage, now = Date.now()): Session | null {
  const stored = storage.getItem(SESSION_STORAGE_KEY)
  if (!stored) {
    return null
  }
  try {
    const session = JSON.parse(stored) as Partial<Session>
    if (
      typeof session.token === 'string' &&
      typeof session.userId === 'string' &&
      typeof session.username === 'string' &&
      typeof session.expiresAt === 'number' &&
      ROLES.includes(session.role as Role) &&
      session.expiresAt > now
    ) {
      return session as Session
    }
  } catch {
    // Damaged: treated as no session.
  }
  clearSession(storage)
  return null
}
