import { Button, Center, Stack } from '@mantine/core'
import { useRouteError } from 'react-router'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'

/** A page that failed while rendering: said plainly, with a way out. */
export function RouteErrorPage() {
  const error = useRouteError()
  return (
    <Center mih="60vh" p="md">
      <Stack maw={480}>
        <ErrorAlert error={error} title="This page failed" />
        <Button onClick={() => window.location.assign('/')} variant="light">
          Reload the dashboard
        </Button>
      </Stack>
    </Center>
  )
}
