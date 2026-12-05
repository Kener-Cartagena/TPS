import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { API_BASE_URL } from '@/shared/api/config'

/** An address of the API, as the dashboard calls it. */
export const url = (path: string) => `${API_BASE_URL}${path}`

/** The API's problem details (RFC 9457) for an error answer. */
export function problem(
  status: number,
  code: string,
  extra: Record<string, unknown> = {},
  headers: Record<string, string> = {},
) {
  return HttpResponse.json(
    { status, code, detail: `${code} detail`, requestId: 'req-1', ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json', ...headers } },
  )
}

/** A page of a list, in the API's format. */
export function page<T>(items: T[], number = 0, totalElements = items.length) {
  return {
    content: items,
    page: { size: 20, number, totalElements, totalPages: Math.ceil(totalElements / 20) },
  }
}

export const server = setupServer(
  http.get(url('/actuator/health/readiness'), () => HttpResponse.json({ status: 'UP' })),
  http.get(url('/actuator/info'), () => HttpResponse.json({ build: { version: '1.0.0' } })),
)
