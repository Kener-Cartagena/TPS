import { screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { ACCOUNT, OTHER_ACCOUNT, TRANSFER } from '@/test/fixtures'
import { bankHandlers } from '@/test/handlers'
import { findHeading, renderApp } from '@/test/render'
import { choose, label } from '@/test/select'
import { page, problem, server, url } from '@/test/server'

interface Call {
  key: string | null
  body: unknown
}

/** Answers the transfers endpoint with each answer in turn, recording what was sent. */
function transfers(...answers: (() => Response)[]) {
  const calls: Call[] = []
  server.use(
    http.post(url('/api/v1/transfers'), async ({ request }) => {
      calls.push({ key: request.headers.get('Idempotency-Key'), body: await request.json() })
      return (answers[calls.length - 1] ?? answers[answers.length - 1]!)()
    }),
    ...bankHandlers,
  )
  return calls
}

async function fillTransfer(user: ReturnType<typeof renderApp>['user'], amount = '250.00') {
  await findHeading('Operations')
  await choose(user, 'From', /100000000017/)
  await choose(user, 'To', /100000000025/)
  await user.clear(screen.getByLabelText(label('Amount')))
  await user.type(screen.getByLabelText(label('Amount')), amount)
  await user.type(screen.getByLabelText('Description'), 'Rent')
}

describe('a transfer', () => {
  it('moves the money once, with an idempotency key, and links to the transaction', async () => {
    const calls = transfers(() => HttpResponse.json(TRANSFER, { status: 201 }))
    const { user } = renderApp('/operations', { role: 'OPERATOR' })

    await fillTransfer(user)
    await user.click(screen.getByRole('button', { name: 'Transfer' }))

    expect(await screen.findByText('Done')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'See the transaction' })).toHaveAttribute(
      'href',
      `/transactions/${TRANSFER.id}`,
    )
    expect(calls).toHaveLength(1)
    expect(calls[0]?.key).toMatch(/^[0-9a-f-]{36}$/)
    expect(calls[0]?.body).toEqual({
      sourceAccountId: ACCOUNT.id,
      destinationAccountId: OTHER_ACCOUNT.id,
      amount: '250.00',
      currency: 'HNL',
      description: 'Rent',
    })
  })

  it('retries with the same key after a lost answer, so the money never moves twice', async () => {
    const calls = transfers(
      () => HttpResponse.error(),
      () =>
        HttpResponse.json(TRANSFER, { status: 201, headers: { 'Idempotent-Replayed': 'true' } }),
    )
    const { user } = renderApp('/operations', { role: 'OPERATOR' })

    await fillTransfer(user)
    await user.click(screen.getByRole('button', { name: 'Transfer' }))
    expect(await screen.findByText(/could not be reached/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Transfer' }))
    expect(await screen.findByText(/This was a retry/)).toBeInTheDocument()
    expect(calls).toHaveLength(2)
    expect(calls[1]?.key).toBe(calls[0]?.key)
  })

  it('shows a rejection with the transaction that recorded it, and starts over with a new key', async () => {
    const calls = transfers(() =>
      problem(422, 'INSUFFICIENT_FUNDS', { transactionId: 'rejected-transaction' }),
    )
    const { user } = renderApp('/operations', { role: 'OPERATOR' })

    await fillTransfer(user, '999999.00')
    await user.click(screen.getByRole('button', { name: 'Transfer' }))

    expect(await screen.findByText('Rejected')).toBeInTheDocument()
    expect(screen.getByText(/not have enough available funds/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'See the rejected transaction' })).toHaveAttribute(
      'href',
      '/transactions/rejected-transaction',
    )

    await user.click(screen.getByRole('button', { name: 'Transfer' }))
    await screen.findByText('Rejected')
    expect(calls).toHaveLength(2)
    expect(calls[1]?.key).not.toBe(calls[0]?.key)
  })

  it('checks the form before sending anything', async () => {
    const calls = transfers(() => HttpResponse.json(TRANSFER, { status: 201 }))
    const { user } = renderApp('/operations', { role: 'OPERATOR' })

    await findHeading('Operations')
    await user.type(screen.getByLabelText(label('Amount')), '12.345')
    await user.click(screen.getByRole('button', { name: 'Transfer' }))

    expect(await screen.findByText(/at most 2 decimals/)).toBeInTheDocument()
    expect(screen.getByText('Choose the account to take the money from')).toBeInTheDocument()
    expect(calls).toHaveLength(0)
  })

  it('places the API validation errors on their fields', async () => {
    transfers(() =>
      problem(400, 'VALIDATION_FAILED', { errors: [{ field: 'amount', message: 'is too large' }] }),
    )
    const { user } = renderApp('/operations', { role: 'OPERATOR' })

    await fillTransfer(user)
    await user.click(screen.getByRole('button', { name: 'Transfer' }))

    expect(await screen.findByText('is too large')).toBeInTheDocument()
  })
})

describe('cash operations', () => {
  it.each([
    ['deposit', 'Deposit', '/api/v1/deposits'],
    ['withdrawal', 'Withdraw', '/api/v1/withdrawals'],
  ] as const)('a %s is sent to its endpoint', async (tab, button, path) => {
    let sent: unknown
    server.use(
      http.post(url(path), async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(
          { ...TRANSFER, type: tab === 'deposit' ? 'DEPOSIT' : 'WITHDRAWAL' },
          { status: 201 },
        )
      }),
      ...bankHandlers,
    )
    const { user } = renderApp(`/operations?tab=${tab}`, { role: 'OPERATOR' })

    await findHeading('Operations')
    await choose(user, 'Account', /100000000017/)
    await user.type(screen.getByLabelText(label('Amount')), '100')
    await user.click(screen.getByRole('button', { name: button }))

    expect(await screen.findByText('Done')).toBeInTheDocument()
    expect(sent).toEqual({ accountId: ACCOUNT.id, amount: '100', currency: 'HNL' })
  })

  it('reaches an account beyond the first page by its whole number', async () => {
    const far = {
      ...ACCOUNT,
      id: '20000000-0000-4000-8000-000000000999',
      accountNumber: '100000009991',
    }
    let sent: unknown
    server.use(
      http.get(url('/api/v1/accounts'), ({ request }) => {
        const number = new URL(request.url).searchParams.get('accountNumber')
        return HttpResponse.json(page(number === far.accountNumber ? [far] : [ACCOUNT]))
      }),
      http.post(url('/api/v1/deposits'), async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json({ ...TRANSFER, type: 'DEPOSIT' }, { status: 201 })
      }),
      ...bankHandlers,
    )
    const { user } = renderApp('/operations?tab=deposit', { role: 'OPERATOR' })

    await findHeading('Operations')
    const account = screen.getByRole('combobox', { name: label('Account') })
    await user.type(account, far.accountNumber)
    await user.click(await screen.findByRole('option', { name: /100000009991/ }))
    expect(account).toHaveValue('100000009991 · Savings · HNL')

    await user.type(screen.getByLabelText(label('Amount')), '100')
    await user.click(screen.getByRole('button', { name: 'Deposit' }))
    expect(await screen.findByText('Done')).toBeInTheDocument()
    expect(sent).toEqual({ accountId: far.id, amount: '100', currency: 'HNL' })
  })
})
