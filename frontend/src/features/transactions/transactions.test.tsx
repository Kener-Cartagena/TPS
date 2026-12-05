import { screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { PAYMENT, TRANSFER } from '@/test/fixtures'
import { bankHandlers } from '@/test/handlers'
import { findHeading, renderApp } from '@/test/render'
import { choose, label } from '@/test/select'
import { page, problem, server, url } from '@/test/server'

const REVERSAL = {
  ...TRANSFER,
  id: '30000000-0000-4000-8000-000000000099',
  type: 'REVERSAL',
  reversedTransactionId: TRANSFER.id,
}

describe('the transactions list', () => {
  it('filters by account, type and status', async () => {
    const queries: string[] = []
    server.use(
      http.get(url('/api/v1/transactions'), ({ request }) => {
        queries.push(new URL(request.url).search)
        return HttpResponse.json(page([TRANSFER]))
      }),
      ...bankHandlers,
    )
    const { user } = renderApp(`/transactions?accountId=${TRANSFER.sourceAccountId}`, {
      role: 'AUDITOR',
    })

    expect(await screen.findByText('HNL 250.00')).toBeInTheDocument()
    await choose(user, 'Type', 'Transfer')
    await choose(user, 'Status', 'Completed')
    await screen.findByRole('button', { name: 'Clear filters' })

    const last = new URLSearchParams(queries.at(-1))
    expect(last.get('accountId')).toBe(TRANSFER.sourceAccountId)
    expect(last.get('type')).toBe('TRANSFER')
    expect(last.get('status')).toBe('COMPLETED')

    await user.click(screen.getByRole('button', { name: 'Clear filters' }))
    await screen.findByText('HNL 250.00')
    expect(queries.at(-1)).toBe('?page=0&size=20')
  })
})

describe('a transaction', () => {
  it('shows its details and status history', async () => {
    server.use(...bankHandlers)
    renderApp(`/transactions/${TRANSFER.id}`, { role: 'AUDITOR' })

    expect(await findHeading(/Transfer/)).toBeInTheDocument()
    expect(screen.getByText('Rent')).toBeInTheDocument()
    expect(await screen.findByText('Created')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Reverse' })).not.toBeInTheDocument()
  })

  it('is reversed by an operator with a reason, leading to the reversal', async () => {
    let call: { key: string | null; body: unknown } | undefined
    server.use(
      http.post(url('/api/v1/transactions/:transactionId/reversals'), async ({ request }) => {
        call = { key: request.headers.get('Idempotency-Key'), body: await request.json() }
        return HttpResponse.json(REVERSAL, { status: 201 })
      }),
      ...bankHandlers,
    )
    const { user, router } = renderApp(`/transactions/${TRANSFER.id}`, { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Reverse' }))
    await user.type(screen.getByLabelText(label('Reason')), 'Sent to the wrong account')
    await user.click(screen.getByRole('button', { name: 'Reverse transaction' }))

    await screen.findByText('Transaction reversed')
    expect(router.state.location.pathname).toBe(`/transactions/${REVERSAL.id}`)
    expect(call?.key).toMatch(/^[0-9a-f-]{36}$/)
    expect(call?.body).toEqual({ reason: 'Sent to the wrong account' })
  })

  it('shows why it could not be reversed', async () => {
    server.use(
      http.post(url('/api/v1/transactions/:transactionId/reversals'), () =>
        problem(422, 'TRANSACTION_ALREADY_REVERSED'),
      ),
      ...bankHandlers,
    )
    const { user } = renderApp(`/transactions/${TRANSFER.id}`, { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Reverse' }))
    await user.type(screen.getByLabelText(label('Reason')), 'Again')
    await user.click(screen.getByRole('button', { name: 'Reverse transaction' }))

    expect(
      await screen.findByText('The transaction has already been reversed.'),
    ).toBeInTheDocument()
  })

  it('links a reversal to what it reverses, and a payment to its provider calls', async () => {
    server.use(
      http.get(url(`/api/v1/transactions/${REVERSAL.id}`), () => HttpResponse.json(REVERSAL)),
      http.get(url(`/api/v1/transactions/${PAYMENT.id}`), () =>
        HttpResponse.json({
          ...TRANSFER,
          id: PAYMENT.id,
          type: 'PAYMENT',
          status: 'REJECTED',
          rejectionCode: 'PAYMENT_DECLINED',
          rejectionDetail: 'Declined.',
        }),
      ),
      ...bankHandlers,
    )
    const { router } = renderApp(`/transactions/${REVERSAL.id}`, { role: 'OPERATOR' })

    expect(await findHeading(/Reversal/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: TRANSFER.id })).toHaveAttribute(
      'href',
      `/transactions/${TRANSFER.id}`,
    )
    expect(screen.queryByRole('button', { name: 'Reverse' })).not.toBeInTheDocument()

    await router.navigate(`/transactions/${PAYMENT.id}`)
    expect(await screen.findByText('PAYMENT_DECLINED')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /See the payment/ })).toHaveAttribute(
      'href',
      `/payments/${PAYMENT.id}`,
    )
  })
})
