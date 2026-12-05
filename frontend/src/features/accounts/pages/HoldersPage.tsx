import { Anchor, Button, Card, Group, Modal, Table, TextInput } from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { IconPlus, IconSearch } from '@tabler/icons-react'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { useAuth } from '@/shared/auth/auth-context'
import { formatDateTime, humanize } from '@/shared/format/format'
import { EmptyRow } from '@/shared/ui/EmptyRow'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { ListPagination } from '@/shared/ui/ListPagination'
import { Loading } from '@/shared/ui/Loading'
import { notifySuccess } from '@/shared/ui/notify'
import { PageHeader } from '@/shared/ui/PageHeader'
import { useListParams } from '@/shared/ui/useListParams'
import { useHolders } from '../api'
import { RegisterHolderForm } from '../components/RegisterHolderForm'

export function HoldersPage() {
  const { can } = useAuth()
  const navigate = useNavigate()
  const [registering, registerModal] = useDisclosure(false)
  const { page, filters, setPage, setFilter } = useListParams(['document'])
  const [document, setDocument] = useState(filters.document ?? '')
  const holders = useHolders({ page, documentNumber: filters.document })

  return (
    <>
      <PageHeader
        title="Account holders"
        description="The people and businesses that own accounts."
        actions={
          can('ACCOUNT_MANAGE') && (
            <Button leftSection={<IconPlus size={16} />} onClick={registerModal.open}>
              Register holder
            </Button>
          )
        }
      />
      <Card withBorder>
        <form
          onSubmit={(event) => {
            event.preventDefault()
            setFilter('document', document.trim())
          }}
        >
          <Group mb="md" align="flex-end">
            <TextInput
              label="Find by document number"
              placeholder="0801-1990-12345"
              value={document}
              onChange={(event) => setDocument(event.currentTarget.value)}
              w={280}
            />
            <Button type="submit" variant="light" leftSection={<IconSearch size={16} />}>
              Search
            </Button>
            {filters.document && (
              <Button
                variant="subtle"
                onClick={() => {
                  setDocument('')
                  setFilter('document', undefined)
                }}
              >
                Show all
              </Button>
            )}
          </Group>
        </form>
        {holders.isPending && <Loading />}
        {holders.isError && <ErrorAlert error={holders.error} onRetry={() => holders.refetch()} />}
        {holders.data && (
          <>
            <Table.ScrollContainer minWidth={600}>
              <Table striped highlightOnHover>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Name</Table.Th>
                    <Table.Th>Type</Table.Th>
                    <Table.Th>Document</Table.Th>
                    <Table.Th>Registered</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {holders.data.items.length === 0 && (
                    <EmptyRow columns={4}>No account holders</EmptyRow>
                  )}
                  {holders.data.items.map((holder) => (
                    <Table.Tr key={holder.id}>
                      <Table.Td>
                        <Anchor component={Link} to={`/holders/${holder.id}`}>
                          {holder.fullName}
                        </Anchor>
                      </Table.Td>
                      <Table.Td>{humanize(holder.holderType)}</Table.Td>
                      <Table.Td>
                        {holder.documentType} {holder.documentNumber}
                      </Table.Td>
                      <Table.Td>{formatDateTime(holder.createdAt)}</Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
            <ListPagination page={holders.data} onChange={setPage} />
          </>
        )}
      </Card>
      <Modal opened={registering} onClose={registerModal.close} title="Register an account holder">
        <RegisterHolderForm
          onDone={(holder) => {
            registerModal.close()
            notifySuccess('Holder registered', holder.fullName)
            void navigate(`/holders/${holder.id}`)
          }}
        />
      </Modal>
    </>
  )
}
