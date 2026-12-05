import {
  Badge,
  Button,
  Card,
  DataList,
  Group,
  Modal,
  SimpleGrid,
  Table,
  Tabs,
  Text,
} from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { IconArrowsExchange, IconEdit } from '@tabler/icons-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import type { AccountView } from '@/shared/api/types'
import { useAuth } from '@/shared/auth/auth-context'
import { formatDateTime, humanize } from '@/shared/format/format'
import { EmptyRow } from '@/shared/ui/EmptyRow'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { IdLink } from '@/shared/ui/IdLink'
import { ListPagination } from '@/shared/ui/ListPagination'
import { Loading } from '@/shared/ui/Loading'
import { Money } from '@/shared/ui/Money'
import { notifySuccess } from '@/shared/ui/notify'
import { PageHeader } from '@/shared/ui/PageHeader'
import { StatusBadge } from '@/shared/ui/StatusBadge'
import { useAccount, useAccountBalance, useAccountEntries, useAccountStatusHistory } from '../api'
import { ChangeStatusForm } from '../components/ChangeStatusForm'
import { canChangeStatus } from '../status'

export function AccountDetailPage() {
  const { accountId = '' } = useParams()
  const { can } = useAuth()
  const [changing, changeModal] = useDisclosure(false)
  const account = useAccount(accountId)

  if (account.isPending) {
    return <Loading />
  }
  if (account.isError) {
    return <ErrorAlert error={account.error} title="Account not found" />
  }
  return (
    <>
      <PageHeader
        title={
          <Group gap="sm">
            <span>Account {account.data.accountNumber}</span>
            <StatusBadge status={account.data.status} />
          </Group>
        }
        description={`${humanize(account.data.type)} account in ${account.data.currency}`}
        actions={
          <>
            <Button
              component={Link}
              to={`/transactions?accountId=${accountId}`}
              variant="default"
              leftSection={<IconArrowsExchange size={16} />}
            >
              Transactions
            </Button>
            {can('ACCOUNT_MANAGE') && canChangeStatus(account.data) && (
              <Button leftSection={<IconEdit size={16} />} onClick={changeModal.open}>
                Change status
              </Button>
            )}
          </>
        }
      />
      <SimpleGrid cols={{ base: 1, md: 2 }} mb="md">
        <BalanceCard accountId={accountId} />
        <Card withBorder>
          <DataList>
            <DataList.Item>
              <DataList.ItemLabel>Holder</DataList.ItemLabel>
              <DataList.ItemValue>
                <IdLink id={account.data.holderId} to={`/holders/${account.data.holderId}`} />
              </DataList.ItemValue>
            </DataList.Item>
            <DataList.Item>
              <DataList.ItemLabel>Opened</DataList.ItemLabel>
              <DataList.ItemValue>{formatDateTime(account.data.openedAt)}</DataList.ItemValue>
            </DataList.Item>
            {account.data.closedAt && (
              <DataList.Item>
                <DataList.ItemLabel>Closed</DataList.ItemLabel>
                <DataList.ItemValue>{formatDateTime(account.data.closedAt)}</DataList.ItemValue>
              </DataList.Item>
            )}
            <DataList.Item>
              <DataList.ItemLabel>Account id</DataList.ItemLabel>
              <DataList.ItemValue>
                <Text ff="monospace" size="xs">
                  {account.data.id}
                </Text>
              </DataList.ItemValue>
            </DataList.Item>
          </DataList>
        </Card>
      </SimpleGrid>
      <Card withBorder>
        <Tabs defaultValue="movements" keepMounted={false}>
          <Tabs.List mb="md">
            <Tabs.Tab value="movements">Movements</Tabs.Tab>
            <Tabs.Tab value="status">Status history</Tabs.Tab>
          </Tabs.List>
          <Tabs.Panel value="movements">
            <Movements account={account.data} />
          </Tabs.Panel>
          <Tabs.Panel value="status">
            <StatusHistory accountId={accountId} />
          </Tabs.Panel>
        </Tabs>
      </Card>
      <Modal opened={changing} onClose={changeModal.close} title="Change the account's status">
        <ChangeStatusForm
          account={account.data}
          onDone={(changed) => {
            changeModal.close()
            notifySuccess(
              'Status changed',
              `The account is now ${humanize(changed.status).toLowerCase()}.`,
            )
          }}
        />
      </Modal>
    </>
  )
}

function BalanceCard({ accountId }: { accountId: string }) {
  const balance = useAccountBalance(accountId)
  return (
    <Card withBorder>
      {balance.isPending && <Loading label="Loading balance" />}
      {balance.isError && <ErrorAlert error={balance.error} />}
      {balance.data && (
        <SimpleGrid cols={2}>
          <div>
            <Text size="sm" c="dimmed">
              Balance
            </Text>
            <Text size="xl" fw={700}>
              <Money amount={balance.data.ledgerBalance} currency={balance.data.currency} />
            </Text>
          </div>
          <div>
            <Text size="sm" c="dimmed">
              Available
            </Text>
            <Text size="xl" fw={700} c="teal">
              <Money amount={balance.data.availableBalance} currency={balance.data.currency} />
            </Text>
            <Text size="xs" c="dimmed">
              Balance minus money on hold for pending payments
            </Text>
          </div>
        </SimpleGrid>
      )}
    </Card>
  )
}

function Movements({ account }: { account: AccountView }) {
  const [page, setPage] = useState(0)
  const entries = useAccountEntries(account.id ?? '', page)
  if (entries.isPending) {
    return <Loading />
  }
  if (entries.isError) {
    return <ErrorAlert error={entries.error} />
  }
  return (
    <>
      <Table.ScrollContainer minWidth={640}>
        <Table striped>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Posted</Table.Th>
              <Table.Th>Description</Table.Th>
              <Table.Th ta="right">Amount</Table.Th>
              <Table.Th ta="right">Balance after</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {entries.data.items.length === 0 && <EmptyRow columns={4}>No movements yet</EmptyRow>}
            {entries.data.items.map((entry) => (
              <Table.Tr key={entry.entryId}>
                <Table.Td>{formatDateTime(entry.postedAt)}</Table.Td>
                <Table.Td>
                  <Text size="sm">{entry.description}</Text>
                  {entry.reference && (
                    <Text size="xs" c="dimmed" ff="monospace">
                      {entry.reference}
                    </Text>
                  )}
                </Table.Td>
                <Table.Td ta="right">
                  <Group gap={6} justify="flex-end" wrap="nowrap">
                    <Badge
                      size="xs"
                      variant="light"
                      color={entry.direction === 'CREDIT' ? 'teal' : 'orange'}
                    >
                      {entry.direction === 'CREDIT' ? 'In' : 'Out'}
                    </Badge>
                    <Money amount={entry.amount} currency={entry.currency} />
                  </Group>
                </Table.Td>
                <Table.Td ta="right">
                  <Money amount={entry.balanceAfter} currency={entry.currency} />
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
      <ListPagination page={entries.data} onChange={setPage} />
    </>
  )
}

function StatusHistory({ accountId }: { accountId: string }) {
  const history = useAccountStatusHistory(accountId)
  if (history.isPending) {
    return <Loading />
  }
  if (history.isError) {
    return <ErrorAlert error={history.error} />
  }
  return (
    <Table.ScrollContainer minWidth={560}>
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>When</Table.Th>
            <Table.Th>Change</Table.Th>
            <Table.Th>Reason</Table.Th>
            <Table.Th>By</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {history.data.length === 0 && <EmptyRow columns={4}>Never changed</EmptyRow>}
          {history.data.map((change) => (
            <Table.Tr key={`${change.changedAt}-${change.toStatus}`}>
              <Table.Td>{formatDateTime(change.changedAt)}</Table.Td>
              <Table.Td>
                <Group gap={4} wrap="nowrap">
                  {change.fromStatus ? <StatusBadge status={change.fromStatus} /> : 'Opened'}
                  <Text span c="dimmed">
                    →
                  </Text>
                  <StatusBadge status={change.toStatus} />
                </Group>
              </Table.Td>
              <Table.Td>{change.reason}</Table.Td>
              <Table.Td>
                <IdLink id={change.changedBy} />
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  )
}
