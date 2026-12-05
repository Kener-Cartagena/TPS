import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { ACCOUNT, HOLDER } from '@/test/fixtures'
import { bankHandlers } from '@/test/handlers'
import { findHeading, renderApp } from '@/test/render'
import { label } from '@/test/select'
import { page, problem, server, url } from '@/test/server'

describe('account holders', () => {
  it('are listed and found by document', async () => {
    const searches: (string | null)[] = []
    server.use(
      http.get(url('/api/v1/account-holders'), ({ request }) => {
        searches.push(new URL(request.url).searchParams.get('documentNumber'))
        return HttpResponse.json(page([HOLDER]))
      }),
      ...bankHandlers,
    )
    const { user } = renderApp('/holders', { role: 'AUDITOR' })

    expect(await screen.findByRole('link', { name: 'Ana López' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Register holder' })).not.toBeInTheDocument()

    await user.type(screen.getByLabelText('Find by document number'), '0801-1990-12345')
    await user.click(screen.getByRole('button', { name: 'Search' }))
    await screen.findByRole('button', { name: 'Show all' })
    expect(searches).toContain('0801-1990-12345')
  })

  it('are registered by an operator, who lands on the new holder', async () => {
    let sent: unknown
    server.use(
      http.post(url('/api/v1/account-holders'), async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(HOLDER, { status: 201 })
      }),
      ...bankHandlers,
    )
    const { user, router } = renderApp('/holders', { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Register holder' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(dialog.getByLabelText(label('Full name')), 'Ana López')
    await user.type(dialog.getByLabelText(label('Document number')), '0801-1990-12345')
    await user.click(dialog.getByRole('button', { name: 'Register holder' }))

    expect(await findHeading('Ana López')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/holders/${HOLDER.id}`)
    expect(sent).toEqual({
      fullName: 'Ana López',
      holderType: 'PERSON',
      documentType: 'DNI',
      documentNumber: '0801-1990-12345',
    })
  })

  it('shows why a holder was not registered', async () => {
    server.use(
      http.post(url('/api/v1/account-holders'), () =>
        problem(409, 'ACCOUNT_HOLDER_ALREADY_EXISTS'),
      ),
      ...bankHandlers,
    )
    const { user } = renderApp('/holders', { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Register holder' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(dialog.getByLabelText(label('Full name')), 'Ana López')
    await user.type(dialog.getByLabelText(label('Document number')), '0801199012345')
    await user.click(dialog.getByRole('button', { name: 'Register holder' }))

    expect(await screen.findByText(/already registered/)).toBeInTheDocument()
  })
})

describe('accounts', () => {
  it('are opened from their holder, in the chosen currency', async () => {
    let sent: unknown
    server.use(
      http.post(url('/api/v1/accounts'), async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(ACCOUNT, { status: 201 })
      }),
      ...bankHandlers,
    )
    const { user, router } = renderApp(`/holders/${HOLDER.id}`, { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Open account' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.click(dialog.getByRole('radio', { name: 'Checking' }))
    await user.click(dialog.getByRole('radio', { name: 'USD' }))
    await user.click(dialog.getByRole('button', { name: 'Open account' }))

    expect(await findHeading(/Account 100000000017/)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/accounts/${ACCOUNT.id}`)
    expect(sent).toEqual({ holderId: HOLDER.id, type: 'CHECKING', currency: 'USD' })
  })

  it('are listed by status', async () => {
    const statuses: (string | null)[] = []
    server.use(
      http.get(url('/api/v1/accounts'), ({ request }) => {
        statuses.push(new URL(request.url).searchParams.get('status'))
        return HttpResponse.json(page([ACCOUNT]))
      }),
      ...bankHandlers,
    )
    const { user } = renderApp('/accounts', { role: 'AUDITOR' })

    expect(await screen.findByRole('link', { name: '100000000017' })).toBeInTheDocument()
    await user.click(screen.getByRole('radio', { name: 'Suspended' }))
    await screen.findByRole('link', { name: '100000000017' })
    expect(statuses).toEqual([null, 'SUSPENDED'])
  })

  it('show their balance, movements and status history', async () => {
    server.use(...bankHandlers)
    const { user } = renderApp(`/accounts/${ACCOUNT.id}`, { role: 'AUDITOR' })

    expect(await findHeading(/Account 100000000017/)).toBeInTheDocument()
    // The page's text is compared with its spaces normalized (Intl uses a no-break space).
    expect(await screen.findByText('HNL 1,350.00')).toBeInTheDocument()
    expect(await screen.findByText('Salary')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Change status' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: 'Status history' }))
    expect(await screen.findByText('Account opened')).toBeInTheDocument()
  })

  it('change status with a reason', async () => {
    let sent: unknown
    server.use(
      http.put(url('/api/v1/accounts/:accountId/status'), async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json({ ...ACCOUNT, status: 'SUSPENDED' })
      }),
      ...bankHandlers,
    )
    const { user } = renderApp(`/accounts/${ACCOUNT.id}`, { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Change status' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(dialog.getByLabelText(label('Reason')), 'Fraud check')
    await user.click(dialog.getByRole('button', { name: 'Change status' }))

    expect(await screen.findByText('The account is now suspended.')).toBeInTheDocument()
    expect(sent).toEqual({ status: 'SUSPENDED', reason: 'Fraud check' })
  })
})
