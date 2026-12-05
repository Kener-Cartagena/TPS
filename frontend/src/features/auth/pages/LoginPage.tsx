import { zodResolver } from '@hookform/resolvers/zod'
import {
  Alert,
  Button,
  Center,
  Divider,
  Paper,
  PasswordInput,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Navigate, useLocation } from 'react-router'
import { z } from 'zod'
import { useAuth } from '@/shared/auth/auth-context'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { DemoUsers } from '../components/DemoUsers'

const schema = z.object({
  username: z.string().trim().min(1, 'Required').max(50),
  password: z.string().min(1, 'Required').max(128),
})

type Values = z.infer<typeof schema>

export function LoginPage() {
  const { session, endReason, login } = useAuth()
  const location = useLocation()
  const [loginError, setLoginError] = useState<unknown>()
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { username: '', password: '' },
  })

  if (session) {
    const from = (location.state as { from?: string } | null)?.from
    return <Navigate to={from ?? '/'} replace />
  }

  const submit = form.handleSubmit(async ({ username, password }) => {
    setLoginError(undefined)
    try {
      await login(username, password)
    } catch (error) {
      setLoginError(error)
    }
  })

  return (
    <Center mih="100vh" p="md">
      <Paper withBorder shadow="sm" p="xl" radius="md" w={400}>
        <form onSubmit={submit} noValidate>
          <Stack>
            <div>
              <Title order={2}>TPS Dashboard</Title>
              <Text size="sm" c="dimmed">
                Transaction Processing System — back office
              </Text>
            </div>
            {endReason === 'expired' && (
              <Alert color="yellow" variant="light">
                Your session has expired. Sign in again to continue.
              </Alert>
            )}
            <TextInput
              label="Username"
              autoComplete="username"
              {...form.register('username')}
              error={form.formState.errors.username?.message}
            />
            <PasswordInput
              label="Password"
              autoComplete="current-password"
              {...form.register('password')}
              error={form.formState.errors.password?.message}
            />
            {loginError !== undefined && <ErrorAlert error={loginError} title="Not signed in" />}
            <Button type="submit" loading={form.formState.isSubmitting}>
              Sign in
            </Button>
            <Divider />
            <DemoUsers
              onPick={({ username, password }) => {
                form.setValue('username', username)
                form.setValue('password', password)
                form.clearErrors()
                setLoginError(undefined)
              }}
            />
          </Stack>
        </form>
      </Paper>
    </Center>
  )
}
