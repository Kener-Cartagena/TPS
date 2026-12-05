import { Card, DataList, SimpleGrid, Title } from '@mantine/core'
import { ROLE_LABELS } from '@/shared/auth/permissions'
import { formatDateTime } from '@/shared/format/format'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { Loading } from '@/shared/ui/Loading'
import { PageHeader } from '@/shared/ui/PageHeader'
import { StatusBadge } from '@/shared/ui/StatusBadge'
import { useMe } from '../api'
import { ChangePasswordForm } from '../components/ChangePasswordForm'

export function ProfilePage() {
  const me = useMe()
  return (
    <>
      <PageHeader title="My profile" />
      <SimpleGrid cols={{ base: 1, md: 2 }}>
        <Card withBorder>
          {me.isPending && <Loading />}
          {me.isError && <ErrorAlert error={me.error} />}
          {me.data && (
            <DataList>
              <DataList.Item>
                <DataList.ItemLabel>Name</DataList.ItemLabel>
                <DataList.ItemValue>{me.data.fullName}</DataList.ItemValue>
              </DataList.Item>
              <DataList.Item>
                <DataList.ItemLabel>Username</DataList.ItemLabel>
                <DataList.ItemValue>{me.data.username}</DataList.ItemValue>
              </DataList.Item>
              <DataList.Item>
                <DataList.ItemLabel>Role</DataList.ItemLabel>
                <DataList.ItemValue>{me.data.role && ROLE_LABELS[me.data.role]}</DataList.ItemValue>
              </DataList.Item>
              <DataList.Item>
                <DataList.ItemLabel>Status</DataList.ItemLabel>
                <DataList.ItemValue>
                  <StatusBadge status={me.data.status} />
                </DataList.ItemValue>
              </DataList.Item>
              <DataList.Item>
                <DataList.ItemLabel>Member since</DataList.ItemLabel>
                <DataList.ItemValue>{formatDateTime(me.data.createdAt)}</DataList.ItemValue>
              </DataList.Item>
            </DataList>
          )}
        </Card>
        <Card withBorder>
          <Title order={4} mb="md">
            Change password
          </Title>
          <ChangePasswordForm />
        </Card>
      </SimpleGrid>
    </>
  )
}
