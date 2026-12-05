import { Badge, type MantineColor } from '@mantine/core'
import { humanize } from '@/shared/format/format'

/** Colors of every status the API has: accounts, transactions, payments and their attempts. */
const COLORS: Record<string, MantineColor> = {
  ACTIVE: 'teal',
  SUSPENDED: 'yellow',
  CLOSED: 'gray',
  CREATED: 'gray',
  PENDING: 'yellow',
  PROCESSING: 'blue',
  COMPLETED: 'teal',
  FAILED: 'red',
  REJECTED: 'red',
  REVERSED: 'violet',
  APPROVED: 'teal',
  DECLINED: 'red',
  UNKNOWN: 'orange',
}

export function StatusBadge({ status }: { status: string | undefined }) {
  return (
    <Badge color={(status && COLORS[status]) || 'gray'} variant="light" radius="sm">
      {humanize(status)}
    </Badge>
  )
}
