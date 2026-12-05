import {
  Anchor,
  Button,
  Card,
  DataList,
  Group,
  Modal,
  SimpleGrid,
  Stack,
  Text,
  Timeline,
  Title,
} from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { IconArrowBackUp } from '@tabler/icons-react'
import type { ReactNode } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import type { TransactionView } from '@/shared/api/types'
import { useAuth } from '@/shared/auth/auth-context'
import { formatDateTime, humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { IdLink } from '@/shared/ui/IdLink'
import { Loading } from '@/shared/ui/Loading'
import { Money } from '@/shared/ui/Money'
import { notifySuccess } from '@/shared/ui/notify'
import { PageHeader } from '@/shared/ui/PageHeader'
import { StatusBadge } from '@/shared/ui/StatusBadge'
import { useReversals, useStatusHistory, useTransaction } from '../api'
import { ReverseForm } from '../components/ReverseForm'
import { isReversible } from '../reversibility'
import { TransactionsTable } from '../components/TransactionsTable'

export function TransactionDetailPage() {
  const { transactionId = '' } = useParams()
  const { can } = useAuth()
  const navigate = useNavigate()
  const [reversing, reverseModal] = useDisclosure(false)
  const transaction = useTransaction(transactionId)

  if (transaction.isPending) {
    return <Loading />
  }
  if (transaction.isError) {
    return <ErrorAlert error={transaction.error} title="Transaction not found" />
  }
  const data = transaction.data
  return (
    <>
      <PageHeader
        title={
          <Group gap="sm">
            <span>{humanize(data.type)}</span>
            <StatusBadge status={data.status} />
          </Group>
        }
        description={
          <>
            <Money amount={data.amount} currency={data.currency} fw={600} /> ·{' '}
            {formatDateTime(data.createdAt)}
          </>
        }
        actions={
          can('REVERSAL_EXECUTE') &&
          isReversible(data) && (
            <Button
              color="violet"
              leftSection={<IconArrowBackUp size={16} />}
              onClick={reverseModal.open}
            >
              Reverse
            </Button>
          )
        }
      />
      <SimpleGrid cols={{ base: 1, md: 2 }} mb="md">
        <Card withBorder>
          <Details transaction={data} />
        </Card>
        <Card withBorder>
          <Title order={4} mb="md">
            Status history
          </Title>
          <StatusHistory transactionId={transactionId} />
        </Card>
      </SimpleGrid>
      <Reversals transactionId={transactionId} />
      <Modal opened={reversing} onClose={reverseModal.close} title="Reverse the transaction">
        <ReverseForm
          transaction={data}
          onDone={(reversal) => {
            reverseModal.close()
            notifySuccess('Transaction reversed')
            void navigate(`/transactions/${reversal.id}`)
          }}
        />
      </Modal>
    </>
  )
}

function Details({ transaction }: { transaction: TransactionView }) {
  const rows: [string, ReactNode][] = [
    [
      'Transaction id',
      <Text key="id" ff="monospace" size="xs">
        {transaction.id}
      </Text>,
    ],
    ['From', account(transaction.sourceAccountId)],
    ['To', account(transaction.destinationAccountId)],
    ['Description', transaction.description ?? '—'],
    ['Processed', formatDateTime(transaction.processedAt)],
    ['Created by', <IdLink key="by" id={transaction.createdBy} />],
  ]
  if (transaction.type === 'PAYMENT') {
    rows.push([
      'Payment',
      <Anchor key="payment" component={Link} to={`/payments/${transaction.id}`} size="sm">
        See the payment and its calls to the provider
      </Anchor>,
    ])
  }
  if (transaction.reversedTransactionId) {
    rows.push([
      'Reverses',
      <IdLink
        key="reverses"
        id={transaction.reversedTransactionId}
        to={`/transactions/${transaction.reversedTransactionId}`}
      />,
    ])
  }
  if (transaction.rejectionCode) {
    rows.push([
      'Rejected because',
      <Stack key="rejection" gap={0}>
        <Text size="sm" ff="monospace">
          {transaction.rejectionCode}
        </Text>
        <Text size="sm" c="dimmed">
          {transaction.rejectionDetail}
        </Text>
      </Stack>,
    ])
  }
  return (
    <DataList>
      {rows.map(([label, value]) => (
        <DataList.Item key={label}>
          <DataList.ItemLabel>{label}</DataList.ItemLabel>
          <DataList.ItemValue>{value}</DataList.ItemValue>
        </DataList.Item>
      ))}
    </DataList>
  )
}

function account(id: string | undefined) {
  return id ? <IdLink id={id} to={`/accounts/${id}`} /> : 'Cash / outside TPS'
}

function StatusHistory({ transactionId }: { transactionId: string }) {
  const history = useStatusHistory(transactionId)
  if (history.isPending) {
    return <Loading />
  }
  if (history.isError) {
    return <ErrorAlert error={history.error} />
  }
  return (
    <Timeline active={history.data.length - 1} bulletSize={14} lineWidth={2}>
      {history.data.map((change) => (
        <Timeline.Item
          key={`${change.changedAt}-${change.toStatus}`}
          title={humanize(change.toStatus)}
        >
          <Text size="xs" c="dimmed">
            {formatDateTime(change.changedAt)}
          </Text>
          {change.reason && <Text size="sm">{change.reason}</Text>}
        </Timeline.Item>
      ))}
    </Timeline>
  )
}

function Reversals({ transactionId }: { transactionId: string }) {
  const reversals = useReversals(transactionId)
  if (!reversals.data || reversals.data.length === 0) {
    return null
  }
  return (
    <Card withBorder>
      <Title order={4} mb="md">
        Reversals
      </Title>
      <TransactionsTable transactions={reversals.data} />
    </Card>
  )
}
