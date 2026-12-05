import { createContext, useContext } from 'react'
import type { Permission } from './permissions'
import type { Session } from './session'

/** Why the last session ended, so the login page can say it. */
export type SessionEnd = 'expired' | 'signed-out'

export interface Auth {
  session: Session | null
  endReason: SessionEnd | null
  login: (username: string, password: string) => Promise<void>
  logout: (reason?: SessionEnd) => void
  can: (permission: Permission) => boolean
}

export const AuthContext = createContext<Auth | null>(null)

export function useAuth(): Auth {
  const auth = useContext(AuthContext)
  if (!auth) {
    throw new Error('useAuth must be used inside <AuthProvider>')
  }
  return auth
}

/** The session of a page that is only reachable signed in. */
export function useSession(): Session {
  const { session } = useAuth()
  if (!session) {
    throw new Error('useSession must be used on a page behind <RequireAuth>')
  }
  return session
}
