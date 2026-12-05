import { Anchor, Button, Card, Group, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import { IconArrowsExchange, IconCash, IconPlus } from '@tabler/icons-react'
import { Link } from 'react-router'
import { PaymentsTable, usePayments } from '@/features/payments'
import { TransactionsTable, useTransactions } from '@/features/transactions'
import { SWAGGER_UI_URL } from '@/shared/api/config'
import { useAuth, useSession } from '@/shared/auth/auth-context'
import { ROLE_LABELS } from '@/shared/auth/permissions'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { Loading } from '@/shared/ui/Loading'
import { PageHeader } from '@/shared/ui/PageHeader'

export function HomePage() {
  const { can } = useAuth()
  const session = useSession()
  return (
    <>
      <PageHeader
        title={`Hello, ${session.username}`}
        description={`Signed in as ${ROLE_LABELS[session.role].toLowerCase()}.`}
        actions={
          can('TRANSFER_EXECUTE') && (
            <>
              <Button
                component={Link}
                to="/operations"
                leftSection={<IconArrowsExchange size={16} />}
              >
                New operation
              </Button>
              {can('PAYMENT_EXECUTE') && (
                <Button
                  component={Link}
                  to="/payments/new"
                  variant="light"
                  leftSection={<IconPlus size={16} />}
                >
                  New payment
                </Button>
              )}
            </>
          )
        }
      />
      {can('TRANSACTION_READ') ? <Overview /> : <AdministratorNotice />}
    </>
  )
}

function Overview() {
  const transactions = useTransactions({ page: 0, size: 5 })
  const pending = usePayments({ page: 0, size: 5, status: 'PENDING' })
  return (
    <Stack>
      <Card withBorder>
        <Group justify="space-between" mb="sm">
          <Title order={4}>Latest transactions</Title>
          <Anchor component={Link} to="/transactions" size="sm">
            All transactions
          </Anchor>
        </Group>
        {transactions.isPending && <Loading />}
        {transactions.isError && <ErrorAlert error={transactions.error} />}
        {transactions.data && <TransactionsTable transactions={transactions.data.items} />}
      </Card>
      <Card withBorder>
        <Group justify="space-between" mb="sm">
          <Group gap="xs">
            <IconCash size={20} />
            <Title order={4}>Payments waiting for the provider</Title>
          </Group>
          <Anchor component={Link} to="/payments?status=PENDING" size="sm">
            All pending payments
          </Anchor>
        </Group>
        {pending.isPending && <Loading />}
        {pending.isError && <ErrorAlert error={pending.error} />}
        {pending.data && <PaymentsTable payments={pending.data.items} />}
      </Card>
    </Stack>
  )
}

function AdministratorNotice() {
  return (
    <SimpleGrid cols={{ base: 1, md: 2 }}>
      <Card withBorder>
        <Title order={4} mb="xs">
          Administration is done through the API
        </Title>
        <Text size="sm" mb="md">
          Administrators manage users and their access; they do not see or move money (segregation
          of duties). This version of the dashboard has no user administration yet: use the API.
        </Text>
        <Button
          component="a"
          href={SWAGGER_UI_URL}
          target="_blank"
          rel="noreferrer"
          variant="light"
        >
          Open the API documentation
        </Button>
      </Card>
    </SimpleGrid>
  )
}
