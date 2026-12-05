import { Table, Text } from '@mantine/core'
import type { PaymentView } from '@/shared/api/types'
import { formatDateTime } from '@/shared/format/format'
import { EmptyRow } from '@/shared/ui/EmptyRow'
import { IdLink } from '@/shared/ui/IdLink'
import { Money } from '@/shared/ui/Money'
import { StatusBadge } from '@/shared/ui/StatusBadge'

export function PaymentsTable({ payments }: { payments: PaymentView[] }) {
  return (
    <Table.ScrollContainer minWidth={760}>
      <Table striped highlightOnHover>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Payment</Table.Th>
            <Table.Th>Created</Table.Th>
            <Table.Th>Beneficiary</Table.Th>
            <Table.Th ta="right">Amount</Table.Th>
            <Table.Th>Status</Table.Th>
            <Table.Th ta="right">Calls</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {payments.length === 0 && <EmptyRow columns={6}>No payments</EmptyRow>}
          {payments.map((payment) => (
            <Table.Tr key={payment.id}>
              <Table.Td>
                <IdLink id={payment.id} to={`/payments/${payment.id}`} />
              </Table.Td>
              <Table.Td>{formatDateTime(payment.createdAt)}</Table.Td>
              <Table.Td>
                <Text size="sm">{payment.beneficiary?.name}</Text>
                <Text size="xs" c="dimmed" ff="monospace">
                  {payment.beneficiary?.accountNumber}
                </Text>
              </Table.Td>
              <Table.Td ta="right">
                <Money amount={payment.amount} currency={payment.currency} />
              </Table.Td>
              <Table.Td>
                <StatusBadge status={payment.status} />
                {payment.retriesExhausted && (
                  <Text size="xs" c="orange">
                    Retries exhausted
                  </Text>
                )}
              </Table.Td>
              <Table.Td ta="right">{payment.attempts ?? 0}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Table.ScrollContainer>
  )
}
