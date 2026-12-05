import { Alert, Anchor, Card, DataList, Group, Loader, Table, Text, Title } from '@mantine/core'
import { IconClockHour4 } from '@tabler/icons-react'
import { Link, useParams } from 'react-router'
import type { PaymentView } from '@/shared/api/types'
import { formatDateTime } from '@/shared/format/format'
import { EmptyRow } from '@/shared/ui/EmptyRow'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { IdLink } from '@/shared/ui/IdLink'
import { Loading } from '@/shared/ui/Loading'
import { Money } from '@/shared/ui/Money'
import { PageHeader } from '@/shared/ui/PageHeader'
import { StatusBadge } from '@/shared/ui/StatusBadge'
import { isAwaitingProvider, useAttempts, usePayment } from '../api'

export function PaymentDetailPage() {
  const { paymentId = '' } = useParams()
  const payment = usePayment(paymentId)

  if (payment.isPending) {
    return <Loading />
  }
  if (payment.isError) {
    return <ErrorAlert error={payment.error} title="Payment not found" />
  }
  const data = payment.data
  const awaiting = isAwaitingProvider(data)
  return (
    <>
      <PageHeader
        title={
          <Group gap="sm">
            <span>Payment to {data.beneficiary?.name}</span>
            <StatusBadge status={data.status} />
          </Group>
        }
        description={
          <>
            <Money amount={data.amount} currency={data.currency} fw={600} /> ·{' '}
            {formatDateTime(data.createdAt)}
          </>
        }
      />
      {awaiting && <AwaitingProvider payment={data} />}
      <Card withBorder mb="md">
        <DataList>
          <DataList.Item>
            <DataList.ItemLabel>Beneficiary account</DataList.ItemLabel>
            <DataList.ItemValue>
              <Text ff="monospace" size="sm">
                {data.beneficiary?.accountNumber}
              </Text>
            </DataList.ItemValue>
          </DataList.Item>
          <DataList.Item>
            <DataList.ItemLabel>Paid from</DataList.ItemLabel>
            <DataList.ItemValue>
              <IdLink id={data.sourceAccountId} to={`/accounts/${data.sourceAccountId}`} />
            </DataList.ItemValue>
          </DataList.Item>
          <DataList.Item>
            <DataList.ItemLabel>Description</DataList.ItemLabel>
            <DataList.ItemValue>{data.description ?? '—'}</DataList.ItemValue>
          </DataList.Item>
          <DataList.Item>
            <DataList.ItemLabel>Provider</DataList.ItemLabel>
            <DataList.ItemValue>
              {data.provider}
              {data.providerReference && (
                <Text span ff="monospace" size="xs" c="dimmed">
                  {' '}
                  ref {data.providerReference}
                </Text>
              )}
            </DataList.ItemValue>
          </DataList.Item>
          {data.providerCode && (
            <DataList.Item>
              <DataList.ItemLabel>Provider&apos;s answer</DataList.ItemLabel>
              <DataList.ItemValue>
                <Text ff="monospace" size="sm">
                  {data.providerCode}
                </Text>
              </DataList.ItemValue>
            </DataList.Item>
          )}
          {data.rejectionCode && (
            <DataList.Item>
              <DataList.ItemLabel>Outcome</DataList.ItemLabel>
              <DataList.ItemValue>
                <Text size="sm" ff="monospace">
                  {data.rejectionCode}
                </Text>
                <Text size="sm" c="dimmed">
                  {data.rejectionDetail}
                </Text>
              </DataList.ItemValue>
            </DataList.Item>
          )}
          <DataList.Item>
            <DataList.ItemLabel>Processed</DataList.ItemLabel>
            <DataList.ItemValue>{formatDateTime(data.processedAt)}</DataList.ItemValue>
          </DataList.Item>
          <DataList.Item>
            <DataList.ItemLabel>Transaction</DataList.ItemLabel>
            <DataList.ItemValue>
              <Anchor component={Link} to={`/transactions/${data.id}`} size="sm">
                See the transaction and its status history
              </Anchor>
            </DataList.ItemValue>
          </DataList.Item>
        </DataList>
      </Card>
      <Card withBorder>
        <Title order={4} mb="md">
          Calls to the provider
        </Title>
        <Attempts paymentId={paymentId} awaiting={awaiting} />
      </Card>
    </>
  )
}

function AwaitingProvider({ payment }: { payment: PaymentView }) {
  if (payment.retriesExhausted) {
    return (
      <Alert color="orange" variant="light" mb="md" title="The provider never gave a final answer">
        The retries ran out and the money stays on hold. Reconciliation with the provider&apos;s
        statement settles it.
      </Alert>
    )
  }
  return (
    <Alert
      color="yellow"
      variant="light"
      mb="md"
      icon={<IconClockHour4 size={18} />}
      title="Waiting for the provider"
    >
      <Group gap="xs">
        <Loader size="xs" />
        <Text size="sm">
          The money is on hold. TPS asks the provider again
          {payment.nextAttemptAt ? ` at ${formatDateTime(payment.nextAttemptAt)}` : ''}; this page
          refreshes by itself.
        </Text>
      </Group>
    </Alert>
  )
}

function Attempts({ paymentId, awaiting }: { paymentId: string; awaiting: boolean }) {
  const attempts = useAttempts(paymentId, awaiting)
  if (attempts.isPending) {
    return <Loading />
  }
  if (attempts.isError) {
    return <ErrorAlert error={attempts.error} />
  }
  return (
    <Table.ScrollContainer minWidth={640}>
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>#</Table.Th>
            <Table.Th>Started</Table.Th>
            <Table.Th>Outcome</Table.Th>
            <Table.Th>HTTP</Table.Th>
            <Table.Th>Detail</Table.Th>
            <Table.Th ta="right">Duration</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {attempts.data.length === 0 && <EmptyRow columns={6}>No calls yet</EmptyRow>}
          {attempts.data.map((attempt) => (
            <Table.Tr key={attempt.attemptNumber}>
              <Table.Td>{attempt.attemptNumber}</Table.Td>
              <Table.Td>{formatDateTime(attempt.startedAt)}</Table.Td>
              <Table.Td>
                <StatusBadge status={attempt.outcome} />
              </Table.Td>
              <Table.Td>{attempt.httpStatus ?? '—'}</Table.Td>
              <Table.Td>
                <Text size="sm">{attempt.code}</Text>
                {attempt.detail && (
                  <Text size="xs" c="dimmed">
                    {attempt.detail}
                  </Text>
                )}
              </Table.Td>
              <Table.Td ta="right">{attempt.durationMs ?? '—'} ms</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  )
}
