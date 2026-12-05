import { Table, Text } from '@mantine/core'
import type { TransactionView } from '@/shared/api/types'
import { formatDateTime, humanize } from '@/shared/format/format'
import { EmptyRow } from '@/shared/ui/EmptyRow'
import { IdLink } from '@/shared/ui/IdLink'
import { Money } from '@/shared/ui/Money'
import { StatusBadge } from '@/shared/ui/StatusBadge'

export function TransactionsTable({ transactions }: { transactions: TransactionView[] }) {
  return (
    <Table.ScrollContainer minWidth={760}>
      <Table striped highlightOnHover>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Transaction</Table.Th>
            <Table.Th>Created</Table.Th>
            <Table.Th>Type</Table.Th>
            <Table.Th ta="right">Amount</Table.Th>
            <Table.Th>Status</Table.Th>
            <Table.Th>From</Table.Th>
            <Table.Th>To</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {transactions.length === 0 && <EmptyRow columns={7}>No transactions</EmptyRow>}
          {transactions.map((transaction) => (
            <Table.Tr key={transaction.id}>
              <Table.Td>
                <IdLink id={transaction.id} to={`/transactions/${transaction.id}`} />
              </Table.Td>
              <Table.Td>{formatDateTime(transaction.createdAt)}</Table.Td>
              <Table.Td>{humanize(transaction.type)}</Table.Td>
              <Table.Td ta="right">
                <Money amount={transaction.amount} currency={transaction.currency} />
              </Table.Td>
              <Table.Td>
                <StatusBadge status={transaction.status} />
              </Table.Td>
              <Table.Td>
                <AccountCell id={transaction.sourceAccountId} />
              </Table.Td>
              <Table.Td>
                <AccountCell id={transaction.destinationAccountId} />
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  )
}

function AccountCell({ id }: { id: string | undefined }) {
  return id ? (
    <IdLink id={id} to={`/accounts/${id}`} />
  ) : (
    <Text span c="dimmed" size="sm">
      Cash / outside
    </Text>
  )
}
