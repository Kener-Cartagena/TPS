import { Button, Card, DataList, Modal, Stack, Title } from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { IconPlus } from '@tabler/icons-react'
import { useNavigate, useParams } from 'react-router'
import { useAuth } from '@/shared/auth/auth-context'
import { formatDateTime, humanize } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { ListPagination } from '@/shared/ui/ListPagination'
import { Loading } from '@/shared/ui/Loading'
import { notifySuccess } from '@/shared/ui/notify'
import { PageHeader } from '@/shared/ui/PageHeader'
import { useListParams } from '@/shared/ui/useListParams'
import { useAccounts, useHolder } from '../api'
import { AccountsTable } from '../components/AccountsTable'
import { OpenAccountForm } from '../components/OpenAccountForm'

export function HolderDetailPage() {
  const { holderId = '' } = useParams()
  const { can } = useAuth()
  const navigate = useNavigate()
  const [opening, openModal] = useDisclosure(false)
  const { page, setPage } = useListParams([])
  const holder = useHolder(holderId)
  const accounts = useAccounts({ page, holderId })

  if (holder.isPending) {
    return <Loading />
  }
  if (holder.isError) {
    return <ErrorAlert error={holder.error} title="Holder not found" />
  }
  return (
    <>
      <PageHeader
        title={holder.data.fullName}
        description="Account holder"
        actions={
          can('ACCOUNT_MANAGE') && (
            <Button leftSection={<IconPlus size={16} />} onClick={openModal.open}>
              Open account
            </Button>
          )
        }
      />
      <Stack>
        <Card withBorder>
          <DataList>
            <DataList.Item>
              <DataList.ItemLabel>Type</DataList.ItemLabel>
              <DataList.ItemValue>{humanize(holder.data.holderType)}</DataList.ItemValue>
            </DataList.Item>
            <DataList.Item>
              <DataList.ItemLabel>Document</DataList.ItemLabel>
              <DataList.ItemValue>
                {holder.data.documentType} {holder.data.documentNumber}
              </DataList.ItemValue>
            </DataList.Item>
            <DataList.Item>
              <DataList.ItemLabel>Registered</DataList.ItemLabel>
              <DataList.ItemValue>{formatDateTime(holder.data.createdAt)}</DataList.ItemValue>
            </DataList.Item>
          </DataList>
        </Card>
        <Card withBorder>
          <Title order={4} mb="sm">
            Accounts
          </Title>
          {accounts.isPending && <Loading />}
          {accounts.isError && <ErrorAlert error={accounts.error} />}
          {accounts.data && (
            <>
              <AccountsTable accounts={accounts.data.items} showHolder={false} />
              <ListPagination page={accounts.data} onChange={setPage} />
            </>
          )}
        </Card>
      </Stack>
      <Modal
        opened={opening}
        onClose={openModal.close}
        title={`Open an account for ${holder.data.fullName}`}
      >
        <OpenAccountForm
          holderId={holderId}
          onDone={(account) => {
            openModal.close()
            notifySuccess('Account opened', account.accountNumber)
            void navigate(`/accounts/${account.id}`)
          }}
        />
      </Modal>
    </>
  )
}
