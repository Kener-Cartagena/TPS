import { Group, Pagination, Text } from '@mantine/core'
import type { Page } from '@/shared/api/types'

/** Pages of a list. The API counts pages from 0; people count from 1. */
export function ListPagination({
  page,
  onChange,
}: {
  page: Page<unknown>
  onChange: (page: number) => void
}) {
  if (page.totalElements === 0) {
    return null
  }
  return (
    <Group justify="space-between" mt="md">
      <Text size="sm" c="dimmed">
        {page.totalElements} in total
      </Text>
      {page.totalPages > 1 && (
        <Pagination
          total={page.totalPages}
          value={page.number + 1}
          onChange={(value) => onChange(value - 1)}
          size="sm"
        />
      )}
    </Group>
  )
}
