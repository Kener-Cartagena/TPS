import { Card, Group, SegmentedControl, Text } from '@mantine/core'
import type { AccountStatus } from '@/shared/api/types'
import { ACCOUNT_STATUSES } from '@/shared/api/types'
import { humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { ListPagination } from '@/shared/ui/ListPagination'
import { Loading } from '@/shared/ui/Loading'
import { PageHeader } from '@/shared/ui/PageHeader'
import { useListParams } from '@/shared/ui/useListParams'
import { useAccounts } from '../api'
import { AccountsTable } from '../components/AccountsTable'

const ALL = 'ALL'

export function AccountsPage() {
  const { page, filters, setPage, setFilter } = useListParams(['status'])
  const status = ACCOUNT_STATUSES.find((value) => value === filters.status)
  const accounts = useAccounts({ page, status })

  return (
    <>
      <PageHeader
        title="Accounts"
        description="Customer accounts, sorted by number. Accounts are opened from their holder's page."
      />
      <Card withBorder>
        <Group mb="md" gap="sm">
          <Text size="sm" fw={500}>
            Status
          </Text>
          <SegmentedControl
            size="xs"
            value={status ?? ALL}
            onChange={(value) => setFilter('status', value === ALL ? undefined : value)}
            data={[
              { value: ALL, label: 'All' },
              ...ACCOUNT_STATUSES.map((value: AccountStatus) => ({
                value,
                label: humanize(value),
              })),
            ]}
          />
        </Group>
        {accounts.isPending && <Loading />}
        {accounts.isError && (
          <ErrorAlert error={accounts.error} onRetry={() => accounts.refetch()} />
        )}
        {accounts.data && (
          <>
            <AccountsTable accounts={accounts.data.items} />
            <ListPagination page={accounts.data} onChange={setPage} />
          </>
        )}
      </Card>
    </>
  )
}
