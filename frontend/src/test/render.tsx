import { QueryClient } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { AppProviders } from '@/app/AppProviders'
import { routes } from '@/app/routes'
import type { Role } from '@/shared/api/types'
import { saveSession } from '@/shared/auth/session'
import { sessionFor } from './fixtures'

/**
 * The whole dashboard at an address, signed in with a role (or not), against the API
 * handlers of the test. Pages are found the way a person finds them: by text and role.
 */
export function renderApp(path: string, { role }: { role?: Role } = {}) {
  if (role) {
    saveSession(sessionFor(role))
  }
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  const user = userEvent.setup()
  render(
    <AppProviders queryClient={queryClient} testing>
      <RouterProvider router={router} />
    </AppProviders>,
  )
  return { router, user, queryClient }
}

/** Waits for a page to be shown, by its title. */
export function findHeading(name: string | RegExp) {
  return screen.findByRole('heading', { name })
}
