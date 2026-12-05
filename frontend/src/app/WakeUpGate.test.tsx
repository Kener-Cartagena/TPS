import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server, url } from '@/test/server'
import { WakeUpGate } from './WakeUpGate'
import { MantineProvider } from '@mantine/core'

function renderGate() {
  const queryClient = new QueryClient()
  render(
    <MantineProvider env="test">
      <QueryClientProvider client={queryClient}>
        <WakeUpGate>
          <p>The dashboard</p>
        </WakeUpGate>
      </QueryClientProvider>
    </MantineProvider>,
  )
}

afterEach(() => vi.useRealTimers())

describe('the wake-up gate', () => {
  it('lets the user in as soon as the API is ready', async () => {
    renderGate()
    expect(await screen.findByText('The dashboard')).toBeInTheDocument()
  })

  it('explains a sleeping server, and continues by itself once it is up', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let ready = false
    server.use(
      http.get(url('/actuator/health/readiness'), () =>
        ready ? HttpResponse.json({ status: 'UP' }) : new HttpResponse(null, { status: 503 }),
      ),
    )
    renderGate()

    expect(await screen.findByText('Connecting')).toBeInTheDocument()
    await act(() => vi.advanceTimersByTimeAsync(4000))
    expect(screen.getByText('Waking up the server')).toBeInTheDocument()
    expect(screen.queryByText('The dashboard')).not.toBeInTheDocument()

    ready = true
    await act(() => vi.advanceTimersByTimeAsync(3000))
    expect(await screen.findByText('The dashboard')).toBeInTheDocument()
  })
})
