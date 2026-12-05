import { zodResolver } from '@hookform/resolvers/zod'
import { Button, PasswordInput, Stack } from '@mantine/core'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { ErrorAlert } from '@/shared/ui/ErrorAlert'
import { applyFieldErrors } from '@/shared/ui/forms'
import { notifySuccess } from '@/shared/ui/notify'
import { useChangePassword } from '../api'

const schema = z
  .object({
    currentPassword: z.string().min(1, 'Required'),
    newPassword: z.string().min(12, 'At least 12 characters').max(64, 'At most 64 characters'),
    confirmation: z.string(),
  })
  .refine((values) => values.newPassword === values.confirmation, {
    path: ['confirmation'],
    message: 'The passwords do not match',
  })

type Values = z.infer<typeof schema>

export function ChangePasswordForm() {
  const change = useChangePassword()
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { currentPassword: '', newPassword: '', confirmation: '' },
  })

  const submit = form.handleSubmit(async ({ currentPassword, newPassword }) => {
    try {
      await change.mutateAsync({ currentPassword, newPassword })
      form.reset()
      notifySuccess('Password changed')
    } catch (error) {
      applyFieldErrors(error, form.setError, ['currentPassword', 'newPassword'])
    }
  })

  return (
    <form onSubmit={submit} noValidate>
      <Stack maw={400}>
        <PasswordInput
          label="Current password"
          autoComplete="current-password"
          {...form.register('currentPassword')}
          error={form.formState.errors.currentPassword?.message}
        />
        <PasswordInput
          label="New password"
          description="12 to 64 characters"
          autoComplete="new-password"
          {...form.register('newPassword')}
          error={form.formState.errors.newPassword?.message}
        />
        <PasswordInput
          label="Repeat the new password"
          autoComplete="new-password"
          {...form.register('confirmation')}
          error={form.formState.errors.confirmation?.message}
        />
        {change.isError && <ErrorAlert error={change.error} title="Password not changed" />}
        <Button type="submit" loading={form.formState.isSubmitting}>
          Change password
        </Button>
      </Stack>
    </form>
  )
}
