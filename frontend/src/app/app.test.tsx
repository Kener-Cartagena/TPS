import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { saveSession } from '@/shared/auth/session'
import { sessionFor } from '@/test/fixtures'
import { bankHandlers } from '@/test/handlers'
import { findHeading, renderApp } from '@/test/render'
import { server, url } from '@/test/server'

function navigation() {
  return within(screen.getByRole('navigation', { name: 'Main' }))
}

describe('the dashboard', () => {
  it('sends a visitor without a session to the login page', async () => {
    const { router } = renderApp('/transactions')
    expect(await findHeading('TPS Dashboard')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
  })

  it('shows an operator every section and the latest activity', async () => {
    server.use(...bankHandlers)
    renderApp('/', { role: 'OPERATOR' })

    expect(await findHeading('Hello, operator.demo')).toBeInTheDocument()
    for (const section of [
      'Home',
      'Holders',
      'Accounts',
      'Operations',
      'Transactions',
      'Payments',
    ]) {
      expect(navigation().getByRole('link', { name: section })).toBeInTheDocument()
    }
    expect(await screen.findByText('Water Company')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'New operation' })).toBeInTheDocument()
    expect(await screen.findByText(/API 1\.0\.0/)).toBeInTheDocument()
  })

  it('shows an auditor what it may read, and nothing that moves money', async () => {
    server.use(...bankHandlers)
    const { router } = renderApp('/', { role: 'AUDITOR' })

    expect(await findHeading('Hello, auditor.demo')).toBeInTheDocument()
    expect(navigation().queryByRole('link', { name: 'Operations' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'New operation' })).not.toBeInTheDocument()

    await router.navigate('/operations')
    expect(await screen.findByText('Not available for your role')).toBeInTheDocument()
  })

  it('tells an administrator that administration is done through the API', async () => {
    renderApp('/', { role: 'SYSTEM_ADMIN' })

    expect(await findHeading('Administration is done through the API')).toBeInTheDocument()
    expect(navigation().queryByRole('link', { name: 'Accounts' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Open the API documentation' })).toHaveAttribute(
      'href',
      url('/swagger-ui.html'),
    )
  })

  it('ends the session when the API refuses the token, and says why', async () => {
    // The first handler that matches answers: the refusal goes before the bank's list.
    server.use(
      http.get(url('/api/v1/transactions'), () =>
        HttpResponse.json({ code: 'AUTHENTICATION_REQUIRED' }, { status: 401 }),
      ),
      ...bankHandlers,
    )
    const { router } = renderApp('/transactions', { role: 'OPERATOR' })

    expect(await screen.findByText(/Your session has expired/)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
    expect(sessionStorage.length).toBe(0)
  })

  it('warns before the session ends', async () => {
    server.use(...bankHandlers)
    saveSession(sessionFor('OPERATOR', 90))
    renderApp('/profile')

    expect(await screen.findByText(/Your session ends in 1:(29|30)/)).toBeInTheDocument()
  })

  it('signs out', async () => {
    server.use(...bankHandlers)
    const { user, router } = renderApp('/profile', { role: 'OPERATOR' })

    await user.click(await screen.findByRole('button', { name: 'Sign out' }))
    expect(await findHeading('TPS Dashboard')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/login')
    expect(screen.queryByText(/session has expired/)).not.toBeInTheDocument()
  })

  it('has a page for addresses that do not exist', async () => {
    renderApp('/nowhere', { role: 'OPERATOR' })
    expect(await screen.findByText('Page not found')).toBeInTheDocument()
  })
})
