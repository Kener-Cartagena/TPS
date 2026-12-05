import { Alert, Button, Group, Text } from '@mantine/core'
import { useSession, useAuth } from '@/shared/auth/auth-context'
import { useTimeLeft } from '@/shared/auth/useTimeLeft'
import { formatCountdown } from '@/shared/format/format'

/** When to warn that the session ends (it cannot be extended: there are no refresh tokens). */
export const WARN_BEFORE_MS = 2 * 60 * 1000

export function SessionBanner() {
  const { logout } = useAuth()
  const session = useSession()
  const left = useTimeLeft(session.expiresAt)
  if (left > WARN_BEFORE_MS) {
    return null
  }
  return (
    <Alert color="yellow" variant="light" mb="md">
      <Group justify="space-between">
        <Text size="sm">
          Your session ends in {formatCountdown(left)}. Finish what you are doing, then sign in
          again.
        </Text>
        <Button size="xs" variant="light" color="yellow" onClick={() => logout('expired')}>
          Sign in again now
        </Button>
      </Group>
    </Alert>
  )
}
