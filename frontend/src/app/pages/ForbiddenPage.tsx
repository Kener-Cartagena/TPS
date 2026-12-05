import { Button, EmptyState } from '@mantine/core'
import { IconLock } from '@tabler/icons-react'
import { Link } from 'react-router'

export function ForbiddenPage() {
  return (
    <EmptyState
      mt="xl"
      icon={<IconLock size={28} />}
      withIndicatorBackground
      title="Not available for your role"
      description="Each role sees only what it may do. Ask an administrator if you need more access."
    >
      <EmptyState.Actions>
        <Button component={Link} to="/" variant="light">
          Go home
        </Button>
      </EmptyState.Actions>
    </EmptyState>
  )
}
