import { Card, Tabs } from '@mantine/core'
import { IconArrowDownLeft, IconArrowUpRight, IconArrowsExchange } from '@tabler/icons-react'
import { useSearchParams } from 'react-router'
import { useAuth } from '@/shared/auth/auth-context'
import { PageHeader } from '@/shared/ui/PageHeader'
import { CashOperationForm } from '../components/CashOperationForm'
import { TransferForm } from '../components/TransferForm'

const TABS = ['transfer', 'deposit', 'withdrawal'] as const

export function OperationsPage() {
  const { can } = useAuth()
  const [params, setParams] = useSearchParams()
  const tab = TABS.find((value) => value === params.get('tab')) ?? 'transfer'

  return (
    <>
      <PageHeader
        title="Operations"
        description="Move money. Each operation is sent once: a retry after a lost answer never moves the money twice."
      />
      <Card withBorder>
        <Tabs
          value={tab}
          onChange={(value) => value && setParams({ tab: value })}
          keepMounted={false}
        >
          <Tabs.List mb="lg">
            {can('TRANSFER_EXECUTE') && (
              <Tabs.Tab value="transfer" leftSection={<IconArrowsExchange size={16} />}>
                Transfer
              </Tabs.Tab>
            )}
            {can('DEPOSIT_EXECUTE') && (
              <Tabs.Tab value="deposit" leftSection={<IconArrowDownLeft size={16} />}>
                Deposit
              </Tabs.Tab>
            )}
            {can('WITHDRAWAL_EXECUTE') && (
              <Tabs.Tab value="withdrawal" leftSection={<IconArrowUpRight size={16} />}>
                Withdrawal
              </Tabs.Tab>
            )}
          </Tabs.List>
          <Tabs.Panel value="transfer">
            <TransferForm />
          </Tabs.Panel>
          <Tabs.Panel value="deposit">
            <CashOperationForm kind="DEPOSIT" />
          </Tabs.Panel>
          <Tabs.Panel value="withdrawal">
            <CashOperationForm kind="WITHDRAWAL" />
          </Tabs.Panel>
        </Tabs>
      </Card>
    </>
  )
}
