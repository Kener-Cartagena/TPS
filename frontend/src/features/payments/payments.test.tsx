import { screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { ACCOUNT, PAYMENT } from '@/test/fixtures'
import { bankHandlers } from '@/test/handlers'
import { findHeading, renderApp } from '@/test/render'
import { choose, label } from '@/test/select'
import { problem, server, url } from '@/test/server'

async function fillPayment(user: ReturnType<typeof renderApp>['user'], beneficiary: string) {
  await findHeading('New payment')
  await choose(user, 'Pay from', /100000000017/)
  await user.type(screen.getByLabelText(label('Beneficiary')), 'Water Company')
  await user.type(screen.getByLabelText(label("Beneficiary's account number")), beneficiary)
  await user.type(screen.getByLabelText(label('Amount')), '150.00')
}

describe('a payment', () => {
  it('is sent to the provider and followed on its page', async () => {
    let call: { key: string | null; body: unknown } | undefined
    server.use(
      http.post(url('/api/v1/payments'), async ({ request }) => {
        call = { key: request.headers.get('Idempotency-Key'), body: await request.json() }
        return HttpResponse.json(PAYMENT, { status: 202 })
      }),
      ...bankHandlers,
    )
    const { user, router } = renderApp('/payments/new', { role: 'OPERATOR' })

    expect(await screen.findByText(/The provider is simulated/)).toBeInTheDocument()
    await fillPayment(user, 'hn00bank00009002')
    await user.click(screen.getByRole('button', { name: 'Pay' }))

    expect(await findHeading(/Payment to Water Company/)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/payments/${PAYMENT.id}`)
    expect(call?.key).toMatch(/^[0-9a-f-]{36}$/)
    expect(call?.body).toEqual({
      sourceAccountId: ACCOUNT.id,
      amount: '150.00',
      currency: 'HNL',
      beneficiary: { name: 'Water Company', accountNumber: 'HN00BANK00009002' },
    })
  })

  it('shows a decline, with the payment that recorded it', async () => {
    server.use(
      http.post(url('/api/v1/payments'), () =>
        problem(422, 'PAYMENT_DECLINED', { transactionId: PAYMENT.id, providerCode: 'CLOSED' }),
      ),
      ...bankHandlers,
    )
    const { user } = renderApp('/payments/new', { role: 'OPERATOR' })

    await fillPayment(user, 'HN00BANK00009001')
    await user.click(screen.getByRole('button', { name: 'Pay' }))

    expect(
      await screen.findByText('The payment provider declined the payment.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'See the payment' })).toHaveAttribute(
      'href',
      `/payments/${PAYMENT.id}`,
    )
  })

  it('checks the beneficiary before sending', async () => {
    server.use(...bankHandlers)
    const { user } = renderApp('/payments/new', { role: 'OPERATOR' })

    await fillPayment(user, 'not valid!')
    await user.click(screen.getByRole('button', { name: 'Pay' }))

    expect(await screen.findByText(/4 to 34 letters or digits/)).toBeInTheDocument()
  })

  it('shows that it waits for the provider, and every call made', async () => {
    server.use(...bankHandlers)
    renderApp(`/payments/${PAYMENT.id}`, { role: 'AUDITOR' })

    expect(await screen.findByText('Waiting for the provider')).toBeInTheDocument()
    expect(await screen.findByText('12 ms')).toBeInTheDocument()
    expect(screen.getByText('HN00BANK00009002')).toBeInTheDocument()
  })

  it('says when the retries ran out and the money stays on hold', async () => {
    server.use(
      http.get(url(`/api/v1/payments/${PAYMENT.id}`), () =>
        HttpResponse.json({ ...PAYMENT, retriesExhausted: true, nextAttemptAt: undefined }),
      ),
      ...bankHandlers,
    )
    renderApp(`/payments/${PAYMENT.id}`, { role: 'OPERATOR' })

    expect(await screen.findByText('The provider never gave a final answer')).toBeInTheDocument()
  })

  it('is listed with its status, and the list filters by status', async () => {
    server.use(...bankHandlers)
    const { user, router } = renderApp('/payments', { role: 'OPERATOR' })

    expect(await screen.findByText('Water Company')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'New payment' })).toBeInTheDocument()
    await choose(user, 'Status', 'Pending')
    expect(router.state.location.search).toBe('?status=PENDING')
  })
})
