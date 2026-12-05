import { useQuery } from '@tanstack/react-query'
import { API_BASE_URL } from './config'

/** How often to ask a sleeping server whether it is up. */
export const WAKE_UP_POLL_MS = 3000

/**
 * Whether the API can serve requests (readiness: started and connected to its database).
 *
 * The public demo sleeps after 15 minutes without requests, and takes a minute or two to
 * start again (docs/deployment.md#free-plan-behaviour). Until it answers, this keeps
 * asking, so the dashboard can say so instead of failing.
 */
export function useBackendReadiness() {
  return useQuery({
    queryKey: ['backend', 'readiness'],
    queryFn: async ({ signal }) => {
      const response = await fetch(`${API_BASE_URL}/actuator/health/readiness`, { signal })
      if (!response.ok) {
        throw new Error(`Readiness answered ${response.status}`)
      }
      return true
    },
    retry: true,
    retryDelay: WAKE_UP_POLL_MS,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
  })
}

/** The version of the API (actuator info), shown next to the dashboard's own. */
export function useBackendVersion() {
  return useQuery({
    queryKey: ['backend', 'info'],
    queryFn: async ({ signal }) => {
      const response = await fetch(`${API_BASE_URL}/actuator/info`, { signal })
      if (!response.ok) {
        throw new Error(`Info answered ${response.status}`)
      }
      const info = (await response.json()) as { build?: { version?: string } }
      return info.build?.version ?? null
    },
    staleTime: Infinity,
    retry: false,
  })
}
