import { MantineProvider } from '@mantine/core'
import { Notifications } from '@mantine/notifications'
import { QueryClientProvider, type QueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { AuthProvider } from '@/shared/auth/AuthProvider'
import { createQueryClient } from './queryClient'
import { theme } from './theme'

export function AppProviders({
  children,
  queryClient,
  testing = false,
}: {
  children: ReactNode
  queryClient?: QueryClient
  /** In tests: no transitions or portals (Mantine's test environment). */
  testing?: boolean
}) {
  const [client] = useState(() => queryClient ?? createQueryClient())
  return (
    <MantineProvider theme={theme} defaultColorScheme="auto" env={testing ? 'test' : 'default'}>
      <Notifications position="top-right" />
      <QueryClientProvider client={client}>
        <AuthProvider>{children}</AuthProvider>
      </QueryClientProvider>
    </MantineProvider>
  )
}
