import { Anchor, Text, Tooltip } from '@mantine/core'
import { Link } from 'react-router'
import { shortId } from '@/shared/format/format'

/** The start of an id, linked to its page; the whole id on hover. */
export function IdLink({ id, to }: { id: string | undefined; to?: string }) {
  if (!id) {
    return <Text span>—</Text>
  }
  const label = (
    <Text span ff="monospace" size="sm" inherit>
      {shortId(id)}
    </Text>
  )
  return (
    <Tooltip label={id} openDelay={400}>
      {to ? (
        <Anchor component={Link} to={to} aria-label={id}>
          {label}
        </Anchor>
      ) : (
        <span aria-label={id}>{label}</span>
      )}
    </Tooltip>
  )
}
