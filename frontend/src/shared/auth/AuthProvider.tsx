import { useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api, onUnauthorized, unwrap } from '@/shared/api/client'
import { ApiError } from '@/shared/api/problem'
import { AuthContext, type Auth, type SessionEnd } from './auth-context'
import { hasPermission, type Permission } from './permissions'
import { clearSession, loadSession, saveSession, sessionFromToken, type Session } from './session'

/**
 * Signs users in and out (ADR 0014). There are no refresh tokens: when the access token
 * expires (30 minutes) or the API refuses it, the session ends and the user signs in again.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [session, setSession] = useState<Session | null>(() => loadSession())
  const [endReason, setEndReason] = useState<SessionEnd | null>(null)
  // Whether a session is open right now, also between renders (a burst of 401 answers ends
  // it once). Kept in step wherever the session changes.
  const sessionRef = useRef(session)

  const logout = useCallback(
    (reason: SessionEnd = 'signed-out') => {
      if (!sessionRef.current) {
        return
      }
      sessionRef.current = null
      clearSession()
      setSession(null)
      setEndReason(reason)
      // Nothing one user saw stays in memory for the next one.
      queryClient.clear()
    },
    [queryClient],
  )

  useEffect(() => onUnauthorized(() => logout('expired')), [logout])

  useEffect(() => {
    if (!session) {
      return undefined
    }
    const timer = setTimeout(() => logout('expired'), Math.max(0, session.expiresAt - Date.now()))
    return () => clearTimeout(timer)
  }, [session, logout])

  const login = useCallback(async (username: string, password: string) => {
    const response = await unwrap(api.POST('/api/v1/auth/tokens', { body: { username, password } }))
    const opened = sessionFromToken(response)
    if (!opened) {
      throw new ApiError({
        status: 200,
        code: 'INVALID_TOKEN',
        detail: 'The server sent an unexpected token.',
      })
    }
    saveSession(opened)
    sessionRef.current = opened
    setSession(opened)
    setEndReason(null)
  }, [])

  const auth = useMemo<Auth>(
    () => ({
      session,
      endReason,
      login,
      logout,
      can: (permission: Permission) => hasPermission(session?.role, permission),
    }),
    [session, endReason, login, logout],
  )

  return <AuthContext value={auth}>{children}</AuthContext>
}
