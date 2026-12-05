import { Button, Card, Group, Select } from '@mantine/core'
import { IconPlus } from '@tabler/icons-react'
import { Link } from 'react-router'
import { TRANSACTION_STATUSES } from '@/shared/api/types'
import { useAuth } from '@/shared/auth/auth-context'
import { humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { ListPagination } from '@/shared/ui/ListPagination'
import { Loading } from '@/shared/ui/Loading'
import { PageHeader } from '@/shared/ui/PageHeader'
import { useListParams } from '@/shared/ui/useListParams'
import { usePayments } from '../api'
import { PaymentsTable } from '../components/PaymentsTable'

/** The statuses a payment can have (it is never reversed). */
const STATUSES = TRANSACTION_STATUSES.filter((status) => status !== 'REVERSED')

export function PaymentsPage() {
  const { can } = useAuth()
  const { page, filters, setPage, setFilter } = useListParams(['status'])
  const status = STATUSES.find((value) => value === filters.status)
  const payments = usePayments({ page, status })

  return (
    <>
      <PageHeader
        title="Payments"
        description="Payments to beneficiaries outside TPS, and what the provider answered."
        actions={
          can('PAYMENT_EXECUTE') && (
            <Button component={Link} to="/payments/new" leftSection={<IconPlus size={16} />}>
              New payment
            </Button>
          )
        }
      />
      <Card withBorder>
        <Group mb="md">
          <Select
            label="Status"
            placeholder="Any status"
            clearable
            data={STATUSES.map((value) => ({ value, label: humanize(value) }))}
            value={status ?? null}
            onChange={(value) => setFilter('status', value)}
          />
        </Group>
        {payments.isPending && <Loading />}
        {payments.isError && (
          <ErrorAlert error={payments.error} onRetry={() => payments.refetch()} />
        )}
        {payments.data && (
          <>
            <PaymentsTable payments={payments.data.items} />
            <ListPagination page={payments.data} onChange={setPage} />
          </>
        )}
      </Card>
    </>
  )
}
