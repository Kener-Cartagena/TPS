import {
  ActionIcon,
  AppShell,
  Badge,
  Burger,
  Button,
  Group,
  NavLink,
  ScrollArea,
  Stack,
  Text,
  Tooltip,
  useComputedColorScheme,
  useMantineColorScheme,
} from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { IconLogout, IconMoon, IconSun } from '@tabler/icons-react'
import { NavLink as RouterNavLink, Outlet } from 'react-router'
import { APP_VERSION } from '@/shared/api/config'
import { useBackendVersion } from '@/shared/api/health'
import { useAuth, useSession } from '@/shared/auth/auth-context'
import { ROLE_LABELS } from '@/shared/auth/permissions'
import { NAVIGATION } from './navigation'
import { SessionBanner } from './SessionBanner'

export function AppLayout() {
  const [opened, { toggle, close }] = useDisclosure()
  const { can, logout } = useAuth()
  const session = useSession()

  return (
    <AppShell
      header={{ height: 56 }}
      navbar={{ width: 240, breakpoint: 'sm', collapsed: { mobile: !opened } }}
      padding="md"
    >
      <AppShell.Header>
        <Group h="100%" px="md" justify="space-between">
          <Group gap="sm">
            <Burger opened={opened} onClick={toggle} hiddenFrom="sm" size="sm" aria-label="Menu" />
            <Text fw={700} size="lg">
              TPS
            </Text>
            <Text c="dimmed" size="sm" visibleFrom="xs">
              Dashboard
            </Text>
          </Group>
          <Group gap="sm">
            <ColorSchemeToggle />
            <Stack gap={0} align="flex-end" visibleFrom="xs">
              <Text size="sm" fw={500}>
                {session.username}
              </Text>
              <Badge size="xs" variant="light">
                {ROLE_LABELS[session.role]}
              </Badge>
            </Stack>
            <Button
              variant="subtle"
              size="compact-sm"
              leftSection={<IconLogout size={16} />}
              onClick={() => logout()}
            >
              Sign out
            </Button>
          </Group>
        </Group>
      </AppShell.Header>
      <AppShell.Navbar p="sm">
        <AppShell.Section grow component={ScrollArea}>
          <nav aria-label="Main">
            {NAVIGATION.filter((item) => !item.anyOf || item.anyOf.some(can)).map((item) => (
              <NavLink
                key={item.to}
                component={RouterNavLink}
                to={item.to}
                end={item.to === '/'}
                label={item.label}
                leftSection={<item.icon size={18} stroke={1.6} />}
                onClick={close}
              />
            ))}
          </nav>
        </AppShell.Section>
        <AppShell.Section>
          <Versions />
        </AppShell.Section>
      </AppShell.Navbar>
      <AppShell.Main>
        <SessionBanner />
        <Outlet />
      </AppShell.Main>
    </AppShell>
  )
}

function ColorSchemeToggle() {
  const { setColorScheme } = useMantineColorScheme()
  const computed = useComputedColorScheme('light')
  const next = computed === 'dark' ? 'light' : 'dark'
  return (
    <Tooltip label={`Switch to ${next} mode`}>
      <ActionIcon
        variant="default"
        aria-label={`Switch to ${next} mode`}
        onClick={() => setColorScheme(next)}
      >
        {computed === 'dark' ? <IconSun size={16} /> : <IconMoon size={16} />}
      </ActionIcon>
    </Tooltip>
  )
}

function Versions() {
  const backend = useBackendVersion()
  return (
    <Text size="xs" c="dimmed" px="xs">
      Dashboard {APP_VERSION}
      {backend.data && ` · API ${backend.data}`}
    </Text>
  )
}
