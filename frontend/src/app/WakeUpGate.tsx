import { Center, Loader, Paper, Stack, Text, Title } from '@mantine/core'
import { useEffect, useState, type ReactNode } from 'react'
import { useBackendReadiness } from '@/shared/api/health'

/** After this long without an answer, the server is most likely starting up. */
const SLOW_MS = 4000

/**
 * Nothing works until the API answers. The public demo sleeps when nobody uses it and takes
 * a minute or two to start: this says so, and lets the user in as soon as it is ready.
 */
export function WakeUpGate({ children }: { children: ReactNode }) {
  const readiness = useBackendReadiness()
  const [slow, setSlow] = useState(false)

  useEffect(() => {
    const timer = setTimeout(() => setSlow(true), SLOW_MS)
    return () => clearTimeout(timer)
  }, [])

  if (readiness.isSuccess) {
    return children
  }
  return (
    <Center mih="100vh" p="md">
      <Paper withBorder p="xl" radius="md" maw={440}>
        <Stack align="center" ta="center">
          <Loader />
          <Title order={3}>{slow ? 'Waking up the server' : 'Connecting'}</Title>
          {slow && (
            <Text size="sm" c="dimmed">
              The demo&apos;s server sleeps after 15 minutes without visitors and takes a minute or
              two to start. This page continues by itself when it is ready.
            </Text>
          )}
        </Stack>
      </Paper>
    </Center>
  )
}
