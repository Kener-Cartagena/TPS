import { Button, Group, Stack, Text } from '@mantine/core'

/** The public demo's users (README.md, docs/demo.md): published on purpose. */
const DEMO_USERS = [
  { username: 'operator.demo', password: 'operator-demo-password', can: 'moves money' },
  { username: 'auditor.demo', password: 'auditor-demo-password', can: 'reads only' },
] as const

export function DemoUsers({
  onPick,
}: {
  onPick: (credentials: { username: string; password: string }) => void
}) {
  return (
    <Stack gap={6}>
      <Text size="xs" c="dimmed">
        Demo users
      </Text>
      <Group gap="xs">
        {DEMO_USERS.map((user) => (
          <Button
            key={user.username}
            size="compact-sm"
            variant="light"
            onClick={() => onPick(user)}
            title={`Fill in ${user.username} (${user.can})`}
          >
            {user.username}
          </Button>
        ))}
      </Group>
    </Stack>
  )
}
