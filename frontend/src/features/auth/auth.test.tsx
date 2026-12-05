import { screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { tokenResponse } from '@/test/fixtures'
import { bankHandlers } from '@/test/handlers'
import { findHeading, renderApp } from '@/test/render'
import { problem, server, url } from '@/test/server'

describe('signing in', () => {
  it('opens a session and goes back to the page the visitor asked for', async () => {
    let sent: unknown
    server.use(
      http.post(url('/api/v1/auth/tokens'), async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(tokenResponse('OPERATOR'))
      }),
      ...bankHandlers,
    )
    const { user, router } = renderApp('/payments')

    await user.type(await screen.findByLabelText('Username'), 'operator.demo')
    await user.type(screen.getByLabelText('Password'), 'operator-demo-password')
    await user.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await findHeading('Payments')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/payments')
    expect(sent).toEqual({ username: 'operator.demo', password: 'operator-demo-password' })
    expect(sessionStorage.getItem('tps.session')).toContain('operator.demo')
  })

  it('says so when the credentials are wrong', async () => {
    server.use(http.post(url('/api/v1/auth/tokens'), () => problem(401, 'INVALID_CREDENTIALS')))
    const { user } = renderApp('/login')

    await user.type(await screen.findByLabelText('Username'), 'operator.demo')
    await user.type(screen.getByLabelText('Password'), 'wrong')
    await user.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByText(/Wrong username or password/)).toBeInTheDocument()
    expect(sessionStorage.length).toBe(0)
  })

  it('asks for both fields before calling the API', async () => {
    const { user } = renderApp('/login')
    await user.click(await screen.findByRole('button', { name: 'Sign in' }))
    expect(await screen.findAllByText('Required')).toHaveLength(2)
  })

  it('fills in a demo user', async () => {
    const { user } = renderApp('/login')
    await user.click(await screen.findByRole('button', { name: 'auditor.demo' }))
    expect(screen.getByLabelText('Username')).toHaveValue('auditor.demo')
    expect(screen.getByLabelText('Password')).toHaveValue('auditor-demo-password')
  })
})

describe('the profile', () => {
  it('shows who is signed in and changes the password', async () => {
    let sent: unknown
    server.use(
      http.put(url('/api/v1/users/me/password'), async ({ request }) => {
        sent = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      ...bankHandlers,
    )
    const { user } = renderApp('/profile', { role: 'OPERATOR' })

    expect(await screen.findByText('Demo Operator')).toBeInTheDocument()
    await user.type(screen.getByLabelText('Current password'), 'operator-demo-password')
    await user.type(screen.getByLabelText(/^New password/), 'a-brand-new-password')
    await user.type(screen.getByLabelText('Repeat the new password'), 'a-brand-new-password')
    await user.click(screen.getByRole('button', { name: 'Change password' }))

    expect(await screen.findByText('Password changed')).toBeInTheDocument()
    expect(sent).toEqual({
      currentPassword: 'operator-demo-password',
      newPassword: 'a-brand-new-password',
    })
  })

  it('checks the new password before sending it', async () => {
    server.use(...bankHandlers)
    const { user } = renderApp('/profile', { role: 'OPERATOR' })

    await user.type(await screen.findByLabelText('Current password'), 'x')
    await user.type(screen.getByLabelText(/^New password/), 'short')
    await user.type(screen.getByLabelText('Repeat the new password'), 'other')
    await user.click(screen.getByRole('button', { name: 'Change password' }))

    expect(await screen.findByText('At least 12 characters')).toBeInTheDocument()
    expect(screen.getByText('The passwords do not match')).toBeInTheDocument()
  })

  it('shows the error of a wrong current password', async () => {
    server.use(
      http.put(url('/api/v1/users/me/password'), () => problem(400, 'CURRENT_PASSWORD_INCORRECT')),
      ...bankHandlers,
    )
    const { user } = renderApp('/profile', { role: 'OPERATOR' })

    await user.type(await screen.findByLabelText('Current password'), 'not-my-password')
    await user.type(screen.getByLabelText(/^New password/), 'a-brand-new-password')
    await user.type(screen.getByLabelText('Repeat the new password'), 'a-brand-new-password')
    await user.click(screen.getByRole('button', { name: 'Change password' }))

    expect(await screen.findByText('The current password is not correct.')).toBeInTheDocument()
  })
})
