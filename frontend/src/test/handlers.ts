import { http, HttpResponse } from 'msw'
import { ACCOUNT, BALANCE, HOLDER, OTHER_ACCOUNT, PAYMENT, TRANSFER, USD_ACCOUNT } from './fixtures'
import { page, url } from './server'

/** A small, consistent bank behind the API: what most pages need to show something. */
export const bankHandlers = [
  http.get(url('/api/v1/users/me'), () =>
    HttpResponse.json({
      id: '00000000-0000-4000-8000-000000000001',
      username: 'operator.demo',
      fullName: 'Demo Operator',
      role: 'OPERATOR',
      status: 'ACTIVE',
      createdAt: '2026-12-01T09:00:00Z',
    }),
  ),
  http.get(url('/api/v1/account-holders'), () => HttpResponse.json(page([HOLDER]))),
  http.get(url('/api/v1/account-holders/:holderId'), () => HttpResponse.json(HOLDER)),
  http.get(url('/api/v1/accounts'), () =>
    HttpResponse.json(page([ACCOUNT, OTHER_ACCOUNT, USD_ACCOUNT])),
  ),
  http.get(url('/api/v1/accounts/:accountId'), () => HttpResponse.json(ACCOUNT)),
  http.get(url('/api/v1/accounts/:accountId/balance'), () => HttpResponse.json(BALANCE)),
  http.get(url('/api/v1/accounts/:accountId/entries'), () =>
    HttpResponse.json(
      page([
        {
          entryId: 'e1',
          direction: 'CREDIT',
          amount: '1500.00',
          balanceAfter: '1500.00',
          currency: 'HNL',
          description: 'Salary',
          reference: 'DEPOSIT 30000000',
          postedAt: '2026-12-02T10:00:00Z',
        },
      ]),
    ),
  ),
  http.get(url('/api/v1/accounts/:accountId/status-history'), () =>
    HttpResponse.json(
      page([{ toStatus: 'ACTIVE', reason: 'Account opened', changedAt: '2026-12-01T10:05:00Z' }]),
    ),
  ),
  http.get(url('/api/v1/transactions'), () => HttpResponse.json(page([TRANSFER]))),
  http.get(url('/api/v1/transactions/:transactionId'), () => HttpResponse.json(TRANSFER)),
  http.get(url('/api/v1/transactions/:transactionId/status-history'), () =>
    HttpResponse.json([
      { toStatus: 'CREATED', changedAt: '2026-12-04T11:00:00Z' },
      { fromStatus: 'CREATED', toStatus: 'COMPLETED', changedAt: '2026-12-04T11:00:00Z' },
    ]),
  ),
  http.get(url('/api/v1/transactions/:transactionId/reversals'), () => HttpResponse.json([])),
  http.get(url('/api/v1/payments'), () => HttpResponse.json(page([PAYMENT]))),
  http.get(url('/api/v1/payments/:paymentId'), () => HttpResponse.json(PAYMENT)),
  http.get(url('/api/v1/payments/:paymentId/attempts'), () =>
    HttpResponse.json([
      {
        attemptNumber: 1,
        outcome: 'PENDING',
        httpStatus: 200,
        code: 'PENDING',
        durationMs: 12,
        startedAt: '2026-12-04T11:00:00Z',
      },
    ]),
  ),
]
