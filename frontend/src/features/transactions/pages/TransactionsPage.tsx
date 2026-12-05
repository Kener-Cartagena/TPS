import { Button, Card, Group, Select } from '@mantine/core'
import { AccountSelect } from '@/features/accounts'
import { TRANSACTION_STATUSES, TRANSACTION_TYPES } from '@/shared/api/types'
import { humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { ListPagination } from '@/shared/ui/ListPagination'
import { Loading } from '@/shared/ui/Loading'
import { PageHeader } from '@/shared/ui/PageHeader'
import { useListParams } from '@/shared/ui/useListParams'
import { useTransactions } from '../api'
import { TransactionsTable } from '../components/TransactionsTable'

const FILTERS = ['accountId', 'type', 'status'] as const

export function TransactionsPage() {
  const { page, filters, setPage, setFilter, clearFilters } = useListParams(FILTERS)
  const type = TRANSACTION_TYPES.find((value) => value === filters.type)
  const status = TRANSACTION_STATUSES.find((value) => value === filters.status)
  const transactions = useTransactions({ page, accountId: filters.accountId, type, status })
  const filtered = Boolean(filters.accountId || type || status)

  return (
    <>
      <PageHeader title="Transactions" description="Every money movement, newest first." />
      <Card withBorder>
        <Group mb="md" align="flex-end" wrap="wrap">
          <AccountSelect
            label="Account"
            placeholder="Any account"
            clearable
            value={filters.accountId ?? null}
            onChange={(account) => setFilter('accountId', account?.id)}
          />
          <Select
            label="Type"
            placeholder="Any type"
            clearable
            data={TRANSACTION_TYPES.map((value) => ({ value, label: humanize(value) }))}
            value={type ?? null}
            onChange={(value) => setFilter('type', value)}
          />
          <Select
            label="Status"
            placeholder="Any status"
            clearable
            data={TRANSACTION_STATUSES.map((value) => ({
              value,
              label: humanize(value),
            }))}
            value={status ?? null}
            onChange={(value) => setFilter('status', value)}
          />
          {filtered && (
            <Button variant="subtle" onClick={clearFilters}>
              Clear filters
            </Button>
          )}
        </Group>
        {transactions.isPending && <Loading />}
        {transactions.isError && (
          <ErrorAlert error={transactions.error} onRetry={() => transactions.refetch()} />
        )}
        {transactions.data && (
          <>
            <TransactionsTable transactions={transactions.data.items} />
            <ListPagination page={transactions.data} onChange={setPage} />
          </>
        )}
      </Card>
    </>
  )
}
