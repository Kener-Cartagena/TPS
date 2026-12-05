import { Navigate, Outlet, useLocation } from 'react-router'
import { useAuth } from '@/shared/auth/auth-context'
import type { Permission } from '@/shared/auth/permissions'
import { ForbiddenPage } from './pages/ForbiddenPage'

/** Pages behind it need a session; without one, the login page, and back here after it. */
export function RequireAuth() {
  const { session } = useAuth()
  const location = useLocation()
  if (!session) {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  }
  return <Outlet />
}

/**
 * Pages behind it need one of the permissions. The API refuses the requests anyway; this
 * only spares the user a page that could not work.
 */
export function RequirePermission({ anyOf }: { anyOf: Permission[] }) {
  const { can } = useAuth()
  return anyOf.some(can) ? <Outlet /> : <ForbiddenPage />
}
