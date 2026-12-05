import { Anchor, Table } from '@mantine/core'
import { Link } from 'react-router'
import type { AccountView } from '@/shared/api/types'
import { formatDateTime, humanize } from '@/shared/format/format'
import { EmptyRow } from '@/shared/ui/EmptyRow'
import { IdLink } from '@/shared/ui/IdLink'
import { StatusBadge } from '@/shared/ui/StatusBadge'

export function AccountsTable({
  accounts,
  showHolder = true,
}: {
  accounts: AccountView[]
  showHolder?: boolean
}) {
  const columns = showHolder ? 6 : 5
  return (
    <Table.ScrollContainer minWidth={640}>
      <Table striped highlightOnHover>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Account number</Table.Th>
            <Table.Th>Type</Table.Th>
            <Table.Th>Currency</Table.Th>
            <Table.Th>Status</Table.Th>
            {showHolder && <Table.Th>Holder</Table.Th>}
            <Table.Th>Opened</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {accounts.length === 0 && <EmptyRow columns={columns}>No accounts</EmptyRow>}
          {accounts.map((account) => (
            <Table.Tr key={account.id}>
              <Table.Td>
                <Anchor component={Link} to={`/accounts/${account.id}`} ff="monospace" size="sm">
                  {account.accountNumber}
                </Anchor>
              </Table.Td>
              <Table.Td>{humanize(account.type)}</Table.Td>
              <Table.Td>{account.currency}</Table.Td>
              <Table.Td>
                <StatusBadge status={account.status} />
              </Table.Td>
              {showHolder && (
                <Table.Td>
                  <IdLink id={account.holderId} to={`/holders/${account.holderId}`} />
                </Table.Td>
              )}
              <Table.Td>{formatDateTime(account.openedAt)}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  )
}
