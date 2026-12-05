import { QueryClient } from '@tanstack/react-query'
import { ApiError } from '@/shared/api/problem'

/** Retries a failed read once, unless the answer was final (4xx). */
function retry(failures: number, error: unknown): boolean {
  if (error instanceof ApiError && error.status >= 400 && error.status < 500) {
    return false
  }
  return failures < 1
}

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: { retry, staleTime: 10_000, refetchOnWindowFocus: true },
      // Money operations are never retried behind the user's back.
      mutations: { retry: false },
    },
  })
}
