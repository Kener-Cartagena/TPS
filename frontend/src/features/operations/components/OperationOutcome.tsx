import { Alert, Anchor, Stack, Text } from '@mantine/core'
import { IconCircleCheck } from '@tabler/icons-react'
import { Link } from 'react-router'
import { ApiError } from '@/shared/api/problem'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { Money } from '@/shared/ui/Money'
import type { OperationResult } from '../api'

/** How the last attempt of an operation ended. */
export function OperationOutcome({
  result,
  error,
}: {
  result: OperationResult | undefined
  error: unknown
}) {
  if (result) {
    const { transaction, replayed } = result
    return (
      <Alert color="teal" variant="light" icon={<IconCircleCheck size={18} />} title="Done">
        <Stack gap={4}>
          <Text size="sm">
            <Money amount={transaction.amount} currency={transaction.currency} /> —{' '}
            {transaction.status?.toLowerCase()}.{' '}
            <Anchor component={Link} to={`/transactions/${transaction.id}`} size="sm">
              See the transaction
            </Anchor>
          </Text>
          {replayed && (
            <Text size="xs" c="dimmed">
              This was a retry: the server returned the first result and moved nothing again.
            </Text>
          )}
        </Stack>
      </Alert>
    )
  }
  if (error) {
    const rejectedId = error instanceof ApiError ? error.transactionId : undefined
    return (
      <Stack gap="xs">
        <ErrorAlert error={error} title={rejectedId ? 'Rejected' : 'Not done'} />
        {rejectedId && (
          <Text size="sm">
            The rejection was recorded.{' '}
            <Anchor component={Link} to={`/transactions/${rejectedId}`} size="sm">
              See the rejected transaction
            </Anchor>
          </Text>
        )}
      </Stack>
    )
  }
  return null
}
