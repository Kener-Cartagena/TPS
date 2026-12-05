import { Button, EmptyState } from '@mantine/core'
import { IconMapOff } from '@tabler/icons-react'
import { Link } from 'react-router'

export function NotFoundPage() {
  return (
    <EmptyState
      mt="xl"
      icon={<IconMapOff size={28} />}
      withIndicatorBackground
      title="Page not found"
      description="The address does not match any page of the dashboard."
    >
      <EmptyState.Actions>
        <Button component={Link} to="/" variant="light">
          Go home
        </Button>
      </EmptyState.Actions>
    </EmptyState>
  )
}
